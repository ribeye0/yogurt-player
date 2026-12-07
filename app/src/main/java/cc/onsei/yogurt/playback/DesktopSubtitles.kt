package cc.onsei.yogurt.playback

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import cc.onsei.yogurt.data.repository.SubtitleAppearance
import cc.onsei.yogurt.YogurtApplication
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.math.roundToInt

internal suspend fun observeDesktopSubtitles(app: YogurtApplication) {
    app.preferencesRepository.desktopSubtitles.distinctUntilChanged().collectLatest { enabled ->
        if (!enabled) return@collectLatest
        val window = DesktopSubtitleWindow(app)
        val foreground = ProcessLifecycleOwner.get().lifecycle.currentStateFlow
            .map { it.isAtLeast(Lifecycle.State.STARTED) }.distinctUntilChanged()
        val power = app.getSystemService(PowerManager::class.java)
        val keyguard = app.getSystemService(KeyguardManager::class.java)
        try {
            val captions = desktopCaptionUpdates(app.playbackManager.playerState, foreground, screenChanges(app)) {
                power.isInteractive && !keyguard.isKeyguardLocked
            }
            combine(captions, app.preferencesRepository.subtitleAppearance) { text, style -> text to style }
                .collect { (text, style) ->
                    window.applyStyle(style)
                    window.show(text)
                }
        } finally {
            window.show(null)
        }
    }
}

internal fun desktopCaptionUpdates(
    playback: Flow<PlayerState>,
    foreground: Flow<Boolean>,
    screenChanges: Flow<Unit>,
    isUnlocked: () -> Boolean,
): Flow<String?> {
    // USER_PRESENT can arrive before Keyguard finishes dismissing. Recheck even for a long,
    // unchanged cue using the existing playback clock, without starting another timer.
    val updates = playback.map { state ->
        if (state.isPlaying) state.cues.getOrNull(state.activeCueIndex)?.let { it.text to state.positionMs / 1000 }
        else null
    }.distinctUntilChanged()
    return combine(updates, foreground, screenChanges) { update, visible, _ ->
        update?.first?.takeIf { !visible && isUnlocked() }
    }
}

private fun screenChanges(context: Context): Flow<Unit> = callbackFlow {
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { trySend(Unit) }
    }
    val filter = IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
        addAction(Intent.ACTION_SCREEN_ON)
        addAction(Intent.ACTION_USER_PRESENT)
    }
    ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    trySend(Unit)
    awaitClose { context.unregisterReceiver(receiver) }
}

private class DesktopSubtitleWindow(app: Context) {
    private val display = app.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
    private val context = app.createDisplayContext(display).let {
        if (Build.VERSION.SDK_INT >= 30) it.createWindowContext(LayoutParams.TYPE_APPLICATION_OVERLAY, null) else it
    }
    private val windows = context.getSystemService(WindowManager::class.java)
    private fun dp(size: Int) = (size * context.resources.displayMetrics.density).roundToInt()
    private val label = TextView(context).apply {
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setPadding(dp(14), dp(8), dp(14), dp(8))
        background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(Color.BLACK)
        }
    }
    private val params = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
        LayoutParams.TYPE_APPLICATION_OVERLAY, LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE,
        PixelFormat.TRANSLUCENT).apply {
        title = "Yogurt desktop subtitles"
        gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        verticalMargin = 0.09f
        // A non-touchable overlay must stay within the system opacity limit for taps to pass through.
        alpha = if (Build.VERSION.SDK_INT >= 31) minOf(0.8f,
            context.getSystemService(InputManager::class.java).maximumObscuringOpacityForTouch) else 0.8f
    }

    private var style: SubtitleAppearance? = null

    fun applyStyle(value: SubtitleAppearance) {
        if (value == style) return
        style = value
        label.textSize = 18f * value.desktop.scale
        label.background.alpha = ((100 - value.backgroundTransparency) * 255 / 100f).roundToInt()
    }

    private var added = false

    fun show(text: String?) {
        if (text.isNullOrBlank() || !Settings.canDrawOverlays(context)) {
            if (added) {
                windows.removeViewImmediate(label)
                added = false
            }
            return
        }
        val widthLimit = minOf(dp(640), (context.resources.displayMetrics.widthPixels * 0.92f).roundToInt())
        if (label.maxWidth != widthLimit) label.maxWidth = widthLimit
        if (label.text != text) label.text = text
        if (!added) {
            try {
                windows.addView(label, params)
                added = true
            } catch (_: WindowManager.BadTokenException) {
                // The overlay grant may have changed since canDrawOverlays().
            } catch (_: SecurityException) {
                // Some devices report revocation as a SecurityException.
            }
        }
    }
}
