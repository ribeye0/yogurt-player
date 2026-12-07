package cc.onsei.yogurt.playback

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import cc.onsei.yogurt.data.repository.dataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.ln
import kotlin.math.roundToInt

internal enum class EqPreset { FLAT, SOFTEN_SIBILANCE, REDUCE_RUMBLE, CUSTOM }

// Frequencies are in Hz and levels in millibels, matching the precision of Android's effect.
internal data class EqSettings(
    val enabled: Boolean = false,
    val preset: EqPreset = EqPreset.FLAT,
    val custom: Map<Int, Int> = emptyMap(),
) {
    val controlPoints: Map<Int, Int> get() = when (preset) {
        EqPreset.FLAT -> emptyMap()
        EqPreset.SOFTEN_SIBILANCE -> sibilance
        EqPreset.REDUCE_RUMBLE -> rumble
        EqPreset.CUSTOM -> custom
    }

    fun gain(hz: Int): Int {
        val curve = controlPoints
        curve[hz]?.let { return it }
        val low = curve.keys.filter { it < hz }.maxOrNull()
        val high = curve.keys.filter { it > hz }.minOrNull()
        if (low == null) return high?.let(curve::getValue) ?: 0
        if (high == null) return curve.getValue(low)
        val fraction = ln(hz.toDouble() / low) / ln(high.toDouble() / low)
        return (curve.getValue(low) + fraction * (curve.getValue(high) - curve.getValue(low))).roundToInt()
    }

    fun adjust(bands: EqBands, hz: Int, mb: Int): EqSettings {
        val curve = if (preset == EqPreset.CUSTOM) custom.toMutableMap() else mutableMapOf()
        for (center in bands.hz) curve[center] = bands.gain(this, center)
        curve[hz] = mb.coerceIn(bands.min, bands.max)
        return copy(preset = EqPreset.CUSTOM, custom = curve)
    }

    companion object {
        private val sibilance = mapOf(1600 to 0, 3600 to -250, 7000 to -400, 14000 to -200, 20000 to 0)
        private val rumble = mapOf(40 to -550, 60 to -500, 120 to -350, 230 to -200, 480 to 0)
    }
}

internal data class EqBands(val hz: List<Int>, val min: Int, val max: Int) {
    fun gain(settings: EqSettings, frequency: Int) = settings.gain(frequency).coerceIn(min, max)
}

internal sealed interface EqOutput {
    data object Waiting : EqOutput
    data object Unavailable : EqOutput
    data class Active(val bands: EqBands) : EqOutput
}

// The UI and playback service share desired settings. Only the service owns an audio effect.
internal class EqualizerControls(context: Context, private val scope: CoroutineScope) {
    private val store = context.dataStore
    private val enabledKey = booleanPreferencesKey("equalizer_enabled")
    private val presetKey = stringPreferencesKey("equalizer_preset")
    private val customKey = stringSetPreferencesKey("equalizer_custom_hz_mb")
    private val current = MutableStateFlow<EqSettings?>(null)
    val settings = current.asStateFlow()
    private val runtime = MutableStateFlow<EqOutput>(EqOutput.Waiting)
    val output = runtime.asStateFlow()
    fun report(output: EqOutput) { runtime.value = output }

    init {
        scope.launch {
            val saved = store.data.first()
            val custom = buildMap {
                for (point in saved[customKey].orEmpty()) {
                    val hz = point.substringBefore(':').toIntOrNull() ?: continue
                    val mb = point.substringAfter(':', "").toShortOrNull() ?: continue
                    if (hz > 0) put(hz, mb.toInt())
                }
            }
            current.value = EqSettings(saved[enabledKey] ?: false,
                EqPreset.entries.find { it.name == saved[presetKey] } ?: EqPreset.FLAT, custom)
        }
    }

    fun setEnabled(enabled: Boolean) {
        current.value = current.value?.copy(enabled = enabled)
        save()
    }

    fun select(preset: EqPreset) {
        current.value = current.value?.copy(preset = preset)
        save()
    }

    fun preview(hz: Int, mb: Int) {
        val bands = (runtime.value as? EqOutput.Active)?.bands ?: return
        val previous = current.value ?: return
        if (!previous.enabled || hz !in bands.hz) return
        current.value = previous.adjust(bands, hz, mb)
    }

    fun resetCustom() {
        current.value = current.value?.copy(preset = EqPreset.FLAT, custom = emptyMap())
        save()
    }

    fun save() {
        val value = current.value ?: return
        scope.launch {
            store.edit {
                it[enabledKey] = value.enabled
                it[presetKey] = value.preset.name
                it[customKey] = value.custom.map { (hz, mb) -> "$hz:$mb" }.toSet()
            }
        }
    }
}
