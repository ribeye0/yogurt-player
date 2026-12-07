package cc.onsei.yogurt.playback

import android.media.audiofx.AudioEffect
import android.media.audiofx.Equalizer

/** Called on the player application thread, including effect control callbacks. */
internal class SessionEqualizer(private val report: (EqOutput) -> Unit) {
    private var effect: Equalizer? = null
    private var bands: EqBands? = null
    private var appliedLevels: List<Int>? = null
    private var sessionId = 0
    private var settings = EqSettings()

    fun update(session: Int, desired: EqSettings) {
        if (session != sessionId || !desired.enabled) release()
        sessionId = session
        settings = desired
        if (!desired.enabled || session <= 0) {
            report(EqOutput.Waiting)
            return
        }
        try {
            val eq = effect ?: Equalizer(0, session).also { new ->
                effect = new
                new.setControlStatusListener { owner, hasControl ->
                    if (owner === effect) {
                        appliedLevels = null
                        if (hasControl) update(sessionId, settings) else report(EqOutput.Unavailable)
                    }
                }
                val centers = (0 until new.numberOfBands).map { new.getCenterFreq(it.toShort()) / 1000 }
                val range = new.bandLevelRange
                check(centers.isNotEmpty() && centers.all { it > 0 } && range[0] < range[1])
                bands = EqBands(centers, range[0].toInt(), range[1].toInt())
            }
            if (!eq.hasControl()) {
                report(EqOutput.Unavailable)
                return
            }
            val layout = checkNotNull(bands)
            val levels = layout.hz.map { layout.gain(desired, it) }
            for ((index, level) in levels.withIndex()) {
                if (appliedLevels?.get(index) != level) eq.setBandLevel(index.toShort(), level.toShort())
            }
            if (appliedLevels == null) check(eq.setEnabled(true) == AudioEffect.SUCCESS)
            appliedLevels = levels
            report(EqOutput.Active(layout))
        } catch (_: RuntimeException) {
            release()
            report(EqOutput.Unavailable)
        }
    }

    fun outputChanged() {
        if (!settings.enabled || sessionId <= 0) return
        appliedLevels = null
        update(sessionId, settings)
    }

    fun release() {
        val old = effect
        effect = null
        bands = null
        appliedLevels = null
        if (old != null) {
            try {
                old.setControlStatusListener(null)
                if (old.hasControl()) old.enabled = false
            } catch (_: RuntimeException) {
                // The device may have already invalidated the old session.
            } finally {
                old.release()
            }
        }
    }
}
