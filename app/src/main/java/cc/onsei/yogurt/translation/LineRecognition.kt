package cc.onsei.yogurt.translation

import android.content.Context
import android.net.Uri
import cc.onsei.yogurt.subtitle.Cue
import cc.onsei.yogurt.subtitle.MAX_CUE_CHARS
import cc.onsei.yogurt.subtitle.cleanCaption
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import kotlin.math.roundToInt

internal sealed interface LineResult {
    data class Candidate(val text: String) : LineResult
    data object Unchanged : LineResult
    data object NoSpeech : LineResult
    data object Busy : LineResult
    data object Failed : LineResult
}

/** Both ranges use 10 ms frames. Padding may use silence, never the next or previous line. */
internal data class LineRange(val target: Window, val input: Window)

internal fun lineRange(cues: List<Cue>, index: Int, paddingMs: Int): LineRange {
    require(paddingMs in 0..1000)
    val cue = cues[index]
    val start = (cue.startSeconds * 100).roundToInt()
    val end = (cue.endSeconds * 100).roundToInt()
    require(start >= 0 && end > start && end <= Int.MAX_VALUE - 200 && end - start <= 2800)
    val remaining = 2800 - (end - start)
    val before = minOf(paddingMs / 10, remaining / 2)
    val after = minOf(paddingMs / 10, remaining - before)
    val previous = cues.getOrNull(index - 1)?.let { (it.endSeconds * 100).roundToInt() } ?: 0
    val next = cues.getOrNull(index + 1)?.let { (it.startSeconds * 100).roundToInt() } ?: Int.MAX_VALUE
    return LineRange(Window(start, end), Window(
        maxOf(start - before, previous.coerceIn(0, start)),
        minOf(end + after, next.coerceAtLeast(end)),
    ))
}

internal fun lineResult(original: String, target: Window, decoded: List<Cue>): LineResult {
    val text = cleanCaption(decoded.filter {
        it.startSeconds < target.end / 100.0 && it.endSeconds > target.start / 100.0
    }.joinToString("") { it.text })
    return when {
        text.isBlank() -> LineResult.NoSpeech
        text.length > MAX_CUE_CHARS -> LineResult.Failed
        text == original -> LineResult.Unchanged
        else -> LineResult.Candidate(text)
    }
}

/** Isolated preview only. Do not mutate the generation checkpoint, timestamps or model selection. */
internal suspend fun recognizeClip(
    context: Context, uri: Uri, task: SubtitleTask, model: File, range: LineRange, original: String,
): LineResult {
    val input = range.input
    val slice = readAudioSlice(context, uri, Window((input.start - 5).coerceAtLeast(0), input.end + 5))
        ?: return LineResult.Failed
    val actual = Window(maxOf(slice.start, input.start), minOf(slice.end, input.end))
    if (actual.start >= range.target.end || actual.end <= range.target.start || actual.end <= actual.start)
        return LineResult.Failed
    val samples = slice.samples(actual)
    // Whisper can skip very short utterances. Add silence rather than adjacent dialogue.
    val pcm = if (samples.size < 16000) samples.copyOf(16000) else samples
    currentCoroutineContext().ensureActive()
    val handle = NativeWhisper.open(model.path, task == SubtitleTask.JAPANESE)
    if (handle == 0L) return LineResult.Failed
    try {
        currentCoroutineContext().ensureActive()
        val decoded = NativeWhisper.decode(handle, pcm) ?: return LineResult.Failed
        currentCoroutineContext().ensureActive()
        return lineResult(original, range.target, translatedCues(actual, decoded))
    } finally {
        NativeWhisper.close(handle)
    }
}
