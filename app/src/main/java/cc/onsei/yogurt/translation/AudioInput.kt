package cc.onsei.yogurt.translation

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal object SubtitleScratch {
    private var initialized = false

    @Synchronized fun directory(context: Context): File {
        val directory = File(context.cacheDir, "subtitle-inference")
        if (!initialized) {
            directory.listFiles()?.forEach { it.delete() }
            initialized = true
        }
        check(directory.isDirectory || directory.mkdirs())
        return directory
    }

}

/** Decode into a seekable 16 kHz mono scratch file without retaining the whole work in RAM. */
internal suspend fun decodeTrack(context: Context, uri: Uri, pcm: File) {
    val decoded = context.contentResolver.openFileDescriptor(uri, "r")?.use {
        decodeNative("/proc/self/fd/${it.fd}", pcm)
    } ?: false
    if (!decoded) {
        // miniaudio handles WAV, FLAC and MP3. Android supplies codecs for AAC, Opus, etc.
        val wave = File(pcm.parentFile, "offline-translation-input.wav")
        try {
            withAudioTrack(context, uri) { extractor, format -> decodeWithPlatform(extractor, format, wave) }
            check(decodeNative(wave.path, pcm))
        } finally {
            wave.delete()
        }
    }
    check(pcm.length() > 0)
}

private suspend fun decodeNative(path: String, pcm: File, range: Window? = null): Boolean {
    val decoder = NativeAudio.openDecoder(path)
    if (decoder == 0L) return false
    try {
        if (range != null && range.start > 0 && !NativeAudio.seekDecoder(decoder, range.start * 160L)) return false
        var remaining = range?.let { (it.end - it.start) * 320L } ?: Long.MAX_VALUE
        val buffer = ByteArray(16384)
        pcm.outputStream().buffered().use { output ->
            while (remaining > 0) {
                currentCoroutineContext().ensureActive()
                val count = NativeAudio.readPcm(decoder, buffer)
                if (count < 0) return false
                if (count == 0) break
                val size = minOf(count.toLong(), remaining).toInt()
                output.write(buffer, 0, size)
                remaining -= size
            }
        }
        return pcm.length() > 0
    } finally {
        NativeAudio.closeDecoder(decoder)
    }
}

private data class SliceOrigin(val start: Int, val atEnd: Boolean)

private inline fun <T> withAudioTrack(context: Context, uri: Uri, read: (MediaExtractor, MediaFormat) -> T): T {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(context, uri, null)
        val index = (0 until extractor.trackCount).first {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        }
        extractor.selectTrack(index)
        return read(extractor, extractor.getTrackFormat(index))
    } finally {
        extractor.release()
    }
}

private suspend fun decodeWithPlatform(
    extractor: MediaExtractor, format: MediaFormat, wave: File, range: Window? = null,
): SliceOrigin {
    val startUs = (range?.start ?: 0) * 10_000L
    val endUs = range?.end?.times(10_000L) ?: Long.MAX_VALUE
    if (startUs > 0) extractor.seekTo((startUs - 500_000L).coerceAtLeast(0), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
    val codec = MediaCodec.createDecoderByType(checkNotNull(format.getString(MediaFormat.KEY_MIME)))
    try {
        format.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
        codec.configure(format, null, null, 0)
        codec.start()
        RandomAccessFile(wave, "rw").use { output ->
            output.setLength(0)
            output.seek(44)
            var inputEnded = false
            val info = MediaCodec.BufferInfo()
            var firstUs: Long? = null
            var reachedLimit = false
            var channels = 0
            var rate = 0
            while (!reachedLimit) {
                currentCoroutineContext().ensureActive()
                if (!inputEnded) {
                    val id = codec.dequeueInputBuffer(0)
                    if (id >= 0) {
                        val buffer = checkNotNull(codec.getInputBuffer(id))
                        val size = extractor.readSampleData(buffer, 0)
                        inputEnded = size < 0
                        codec.queueInputBuffer(id, 0, size.coerceAtLeast(0),
                            extractor.sampleTime.coerceAtLeast(0), if (inputEnded) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                        if (!inputEnded) extractor.advance()
                    }
                }
                val id = codec.dequeueOutputBuffer(info, 1000)
                if (id == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val actual = codec.outputFormat
                    check(actual.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT) == AudioFormat.ENCODING_PCM_16BIT)
                    val nextChannels = actual.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    val nextRate = actual.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    check(channels == 0 || (channels == nextChannels && rate == nextRate))
                    channels = nextChannels
                    rate = nextRate
                } else if (id >= 0) {
                    if (info.size > 0) {
                        val data = checkNotNull(codec.getOutputBuffer(id))
                        val stride = channels * 2
                        val frames = info.size / stride
                        val pts = info.presentationTimeUs
                        fun frameAt(us: Long): Int {
                            if (us <= pts) return 0
                            if (us == Long.MAX_VALUE) return frames
                            return minOf(frames.toLong(), ((us - pts) * rate + 999999) / 1000000).toInt()
                        }
                        val from = if (range == null) 0 else frameAt(startUs)
                        val until = frameAt(endUs)
                        reachedLimit = until < frames
                        if (firstUs == null && until > from) firstUs = pts + from * 1000000L / rate
                        data.position(info.offset + from * stride)
                        data.limit(info.offset + until * stride)
                        while (data.hasRemaining()) output.channel.write(data)
                    }
                    codec.releaseOutputBuffer(id, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            val bytes = output.length() - 44
            if (bytes == 0L && range != null) return SliceOrigin(range.start, true)
            check(bytes in 1..0xffff_ffdbL && channels > 0 && rate > 0)
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray()).putInt((36 + bytes).toInt()).put("WAVEfmt ".toByteArray())
                .putInt(16).putShort(1).putShort(channels.toShort()).putInt(rate).putInt(rate * channels * 2)
                .putShort((channels * 2).toShort()).putShort(16).put("data".toByteArray()).putInt(bytes.toInt())
            output.seek(0)
            output.write(header.array())
            return SliceOrigin(((firstUs ?: 0L).coerceAtLeast(0) / 10000L).toInt(), !reachedLimit)
        }
    } finally {
        codec.release()
    }
}

internal data class AudioSlice(val start: Int, val samples: ShortArray, val atEnd: Boolean) {
    val end get() = start + (samples.size + 159) / 160

    fun samples(window: Window): ShortArray =
        samples.copyOfRange((window.start - start) * 160, minOf(samples.size, (window.end - start) * 160))
}

/** Use the full-track decoder's sample clock for MP3, including files with rewritten seek headers. */
private suspend fun readMp3Slice(context: Context, uri: Uri, range: Window): AudioSlice? {
    val descriptor = try {
        context.contentResolver.openFileDescriptor(uri, "r")
    } catch (_: java.io.IOException) {
        null
    } ?: return null
    descriptor.use {
        val decoder = NativeAudio.openDecoder("/proc/self/fd/${it.fd}")
        if (decoder == 0L) return null
        try {
            when (NativeAudio.positionMp3Slice(decoder, range.start * 160L)) {
                -1 -> return null
                0 -> return AudioSlice(range.start, ShortArray(0), true)
            }
            val samples = ShortArray((range.end - range.start) * 160)
            val bytes = ByteArray(16384)
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            var written = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = NativeAudio.readPcm(decoder, bytes)
                check(count >= 0)
                if (count == 0) {
                    return AudioSlice(range.start, if (written == samples.size) samples else samples.copyOf(written), true)
                }
                val copied = minOf(count / 2, samples.size - written)
                buffer.position(0)
                buffer.get(samples, written, copied)
                written += copied
                if (copied < count / 2) return AudioSlice(range.start, samples, false)
            }
        } finally {
            NativeAudio.closeDecoder(decoder)
        }
    }
}

/** Prefer the MP3 sample clock. Other containers use the timestamps supplied by Android. */
internal suspend fun readAudioSlice(context: Context, uri: Uri, range: Window): AudioSlice? {
    val wave = File.createTempFile("subtitle-seek-", ".wav", SubtitleScratch.directory(context))
    val pcm = File.createTempFile("subtitle-seek-", ".pcm", SubtitleScratch.directory(context))
    try {
        val platform = try {
            val origin = withAudioTrack(context, uri) { extractor, format ->
                if (format.getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_AUDIO_MPEG) {
                    readMp3Slice(context, uri, range)?.let { return it }
                }
                decodeWithPlatform(extractor, format, wave, range)
            }
            if (wave.length() <= 44 && origin.atEnd) return AudioSlice(range.start, ShortArray(0), true)
            if (decodeNative(wave.path, pcm)) origin else null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        val origin = platform ?: run {
            readMp3Slice(context, uri, range)?.let { return it }
            val ok = context.contentResolver.openFileDescriptor(uri, "r")?.use {
                decodeNative("/proc/self/fd/${it.fd}", pcm, range)
            } ?: false
            if (!ok) return null
            SliceOrigin(range.start, pcm.length() < (range.end - range.start) * 320L)
        }
        RandomAccessFile(pcm, "r").use {
            return AudioSlice(origin.start, it.samples(0, ((it.length() + 319) / 320).toInt()), origin.atEnd)
        }
    } finally {
        wave.delete()
        pcm.delete()
    }
}

internal fun RandomAccessFile.samples(start: Int, end: Int): ShortArray {
    seek(start * 320L)
    val size = minOf((end - start) * 320L, length() - filePointer).toInt()
    val bytes = ByteArray(size)
    readFully(bytes)
    return ShortArray(size / 2).also { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it) }
}

internal suspend fun detectWindows(context: Context, pcm: RandomAccessFile): List<Window> {
    val frames = (pcm.length() + 319) / 320
    require(frames <= Int.MAX_VALUE - 6200L)
    val decisions = ByteArray(frames.toInt())
    val vad = NativeAudio.openVad(context.assets)
    check(vad != 0L)
    try {
        for (start in decisions.indices step 6000) {
            currentCoroutineContext().ensureActive()
            val end = minOf(start + 6000, decisions.size)
            // Supply one second of real audio on both sides of a VAD block boundary.
            val from = maxOf(0, start - 100)
            val chunk = pcm.samples(from, minOf(end + 100, decisions.size))
            if (chunk.size < 400) continue
            val flags = checkNotNull(NativeAudio.speechFrames(vad, chunk))
            val offset = start - from
            val count = minOf(end - start, flags.size - offset)
            if (count > 0) flags.copyInto(decisions, start, offset, offset + count)
        }
    } finally {
        NativeAudio.closeVad(vad)
    }
    return speechWindows(decisions, decisions.size)
}

internal data class SubtitleInput(val window: Window, val pcm: ShortArray)

/** Resolve complete speech around the playhead without walking the audio from time zero. */
internal suspend fun priorityInput(context: Context, uri: Uri, position: Int, known: List<Window>?,
                                   completed: Set<Window>, singleBlock: Boolean = false): SubtitleInput? {
    if (known != null) {
        val pending = includeCompleted(known, completed).filterNot { it in completed }
        val window = nextWindow(pending, position) ?: return null
        val slice = readAudioSlice(context, uri, Window((window.start - 5).coerceAtLeast(0), window.end + 5)) ?: return null
        if (slice.start > window.start || slice.end < window.end) return null
        return SubtitleInput(window, slice.samples(window))
    }

    val vad = NativeAudio.openVad(context.assets)
    check(vad != 0L)
    try {
        var target = position
        var expanded = false
        while (true) {
            currentCoroutineContext().ensureActive()
            // Give the detector context before the playhead and enough audio ahead to supply
            // upcoming cues in the same Whisper pass while the listener keeps playing.
            val from = maxOf(0, target - if (expanded) 2900 else 450)
            val to = target + if (expanded) 3000 else 1800
            val slice = readAudioSlice(context, uri, Window(from, to)) ?: return null
            if (slice.samples.size < 400) return null
            val flags = checkNotNull(NativeAudio.speechFrames(vad, slice.samples))
            val confirmed = firstNearbyWindow(flags, slice.start, target, slice.atEnd)
            if (confirmed != null) {
                val available = includeCompleted(listOf(confirmed), completed).filterNot { it in completed }
                val window = available.firstOrNull { it.end > target }
                if (window != null) return SubtitleInput(window, slice.samples(window))
                if (singleBlock) return null
                target = confirmed.end
                expanded = false
            } else if (singleBlock) {
                return null
            } else if (!expanded && flags.any { it.toInt() != 0 }) {
                expanded = true
            } else {
                // Revisit the trailing context so speech beginning near an edge is not skipped.
                if (slice.atEnd || slice.end <= target + 100) return null
                target = slice.end - 100
                expanded = false
            }
        }
    } finally {
        NativeAudio.closeVad(vad)
    }
}
