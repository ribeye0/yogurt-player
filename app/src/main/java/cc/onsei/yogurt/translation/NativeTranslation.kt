package cc.onsei.yogurt.translation

import android.content.res.AssetManager
import androidx.annotation.Keep

@Keep
internal object NativeAudio {
    init { System.loadLibrary("yogurt_audio") }
    external fun hasI8mm(): Boolean
    external fun openDecoder(path: String): Long
    external fun seekDecoder(handle: Long, sample: Long): Boolean
    external fun positionMp3Slice(handle: Long, sample: Long): Int
    external fun readPcm(handle: Long, output: ByteArray): Int
    external fun closeDecoder(handle: Long)
    external fun openVad(assets: AssetManager): Long
    external fun speechFrames(handle: Long, pcm: ShortArray): ByteArray?
    external fun closeVad(handle: Long)
}

@Keep
internal object NativeWhisper {
    init {
        System.loadLibrary(if (NativeAudio.hasI8mm()) "yogurt_whisper_i8" else "yogurt_whisper")
    }
    external fun open(path: String, transcribeJapanese: Boolean): Long
    external fun decode(handle: Long, pcm: ShortArray): ByteArray?
    external fun close(handle: Long)
}
