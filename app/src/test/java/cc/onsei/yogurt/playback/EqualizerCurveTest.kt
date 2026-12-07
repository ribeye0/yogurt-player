package cc.onsei.yogurt.playback

import org.junit.Assert.*
import org.junit.Test

class EqualizerCurveTest {
    @Test fun interpolatesOnOctavesAndLimitsGainsToDeviceRange() {
        val settings = EqSettings(true, EqPreset.CUSTOM, mapOf(400 to -200, 1600 to 400))
        assertEquals(-200, settings.gain(40))
        assertEquals(100, settings.gain(800))
        assertEquals(400, settings.gain(1600))
        assertEquals(200, EqBands(listOf(3200), -200, 200).gain(settings, 3200))
        assertEquals(0, settings.copy(preset = EqPreset.FLAT).gain(800))
        assertEquals(0, settings.copy(custom = emptyMap()).gain(800))
    }

    @Test fun firstCustomEditOnlyChangesTheSelectedBand() {
        val bands = EqBands(listOf(60, 230, 910, 3600, 14000), -1500, 1500)
        for (preset in EqPreset.entries) {
            val original = EqSettings(true, preset)
            val edited = original.adjust(bands, 910, -750)
            assertEquals(EqPreset.CUSTOM, edited.preset)
            assertEquals(-750, edited.gain(910))
            for (hz in bands.hz - 910) assertEquals(original.gain(hz), edited.gain(hz))
        }
    }

    @Test fun voicePresetsAttenuateTheirTargetWithoutBoosting() {
        val rumble = EqSettings(preset = EqPreset.REDUCE_RUMBLE)
        val sibilance = EqSettings(preset = EqPreset.SOFTEN_SIBILANCE)
        assertTrue(rumble.gain(60) < rumble.gain(500))
        assertTrue(sibilance.gain(7000) < sibilance.gain(1000))
        for (hz in 20..20000 step 10) {
            assertTrue(rumble.gain(hz) <= 0)
            assertTrue(sibilance.gain(hz) <= 0)
        }
    }
}
