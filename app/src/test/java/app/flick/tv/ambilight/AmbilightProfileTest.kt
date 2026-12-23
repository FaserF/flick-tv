package app.flick.tv.ambilight

import de.faserf.common.TuningConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AmbilightProfileTest {
    @Test
    fun calmProfileEnforcesGentleIntervalsAndSmoothing() {
        val cfg = TuningConfig(ambilightProfile = "calm", ambilightMinIntervalMs = 2000, ambilightSmoothing = 0.3f)
        val p = AmbilightProfile.resolve(cfg)
        assertEquals("calm", p.id)
        assertTrue(p.segmentIntervalMs >= 5000)
        assertTrue(p.wholeIntervalMs >= 5000)
        assertTrue(p.smoothing >= 0.75f)
        assertTrue(p.deltaE >= 16f)
        assertEquals(2.5, p.transitionSeconds, 0.01)
    }

    @Test
    fun cinemaProfileBalancesSpeedAndWarmth() {
        val p = AmbilightProfile.resolve(TuningConfig(ambilightProfile = "cinema"))
        assertEquals("cinema", p.id)
        assertTrue(p.wholeIntervalMs >= 4000)
        assertTrue(p.smoothing >= 0.70f)
        assertEquals(2.0, p.transitionSeconds, 0.01)
    }

    @Test
    fun dynamicProfileIsFasterAndMoreResponsive() {
        val p = AmbilightProfile.resolve(TuningConfig(ambilightProfile = "dynamic", ambilightMinIntervalMs = 5000))
        assertEquals("dynamic", p.id)
        assertTrue(p.segmentIntervalMs <= 2500)
        assertTrue(p.smoothing <= 0.45f)
        assertEquals(1.0, p.transitionSeconds, 0.01)
    }

    @Test
    fun nextIdCyclesCleanlyThroughAllProfiles() {
        assertEquals("cinema", AmbilightProfile.nextId("calm"))
        assertEquals("dynamic", AmbilightProfile.nextId("cinema"))
        assertEquals("calm", AmbilightProfile.nextId("dynamic"))
        assertEquals("Calm", AmbilightProfile.labelFor("unknown"))
    }
}
