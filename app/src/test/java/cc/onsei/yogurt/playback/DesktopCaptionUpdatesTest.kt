package cc.onsei.yogurt.playback

import cc.onsei.yogurt.subtitle.Cue
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class DesktopCaptionUpdatesTest {
    @Test fun restoresSameLineWhenTheLastBroadcastPrecedesUnlock() = runBlocking {
        val playback = MutableStateFlow(PlayerState(isPlaying = true,
            cues = listOf(Cue(0.0, 60.0, "same line")), activeCueIndex = 0))
        val broadcasts = MutableSharedFlow<Unit>(replay = 1).apply { tryEmit(Unit) }
        var unlocked = true
        val output = Channel<String?>(Channel.UNLIMITED)
        val collector = launch {
            desktopCaptionUpdates(playback, MutableStateFlow(false), broadcasts) { unlocked }.collect(output::send)
        }
        suspend fun expect(text: String?) = assertEquals(text, withTimeout(3000) { output.receive() })
        try {
            expect("same line")
            unlocked = false
            broadcasts.emit(Unit)
            expect(null)
            broadcasts.emit(Unit) // USER_PRESENT while the keyguard is still dismissing.
            expect(null)
            unlocked = true
            playback.value = playback.value.copy(positionMs = 1000)
            expect("same line")
        } finally {
            collector.cancel()
        }
    }
}
