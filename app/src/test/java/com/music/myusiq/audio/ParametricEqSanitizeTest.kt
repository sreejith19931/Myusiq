package com.music.myusiq.audio

import com.music.myusiq.testutil.FakePrefsContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Imported or stored parametric EQ values must fit the slider ranges and steps. */
class ParametricEqSanitizeTest {

    @Test
    fun `sanitizeBand clamps and snaps every control value`() {
        val b = ParametricEqStore.sanitizeBand(
            ParametricEqStore.Band(freqHz = 30000.0, gainDb = 3.26, q = 99.0)
        )
        assertEquals(24000.0, b.freqHz, 0.0001)
        assertEquals(3.5, b.gainDb, 0.0001)
        assertEquals(16.0, b.q, 0.0001)

        val low = ParametricEqStore.sanitizeBand(
            ParametricEqStore.Band(freqHz = 1.0, gainDb = -20.0, q = 0.05)
        )
        assertEquals(10.0, low.freqHz, 0.0001)
        assertEquals(-12.0, low.gainDb, 0.0001)
        assertEquals(0.2, low.q, 0.0001)

        assertEquals(0.0, ParametricEqStore.snapPreamp(Double.NaN), 0.0001)
        assertEquals(-12.0, ParametricEqStore.snapPreamp(-99.0), 0.0001)
        assertEquals(12.0, ParametricEqStore.snapPreamp(99.0), 0.0001)
        assertEquals(-4.5, ParametricEqStore.snapPreamp(-4.3), 0.0001)
        assertEquals(1.4, ParametricEqStore.snapQ(Double.NaN), 0.0001)
        assertEquals(1000.0, ParametricEqStore.sanitizeFrequency(Double.NaN), 0.0001)
        assertEquals(0.0, ParametricEqStore.snapGain(Double.POSITIVE_INFINITY), 0.0001)
    }

    @Test
    fun `snapped values land exactly on the slider grid`() {
        val gains = listOf(-99.0, -12.0, -11.9, -0.2, 0.0, 0.24, 4.7, 11.8, 12.0, 50.0)
        for (g in gains) {
            val snapped = ParametricEqStore.snapGain(g)
            assertTrue("gain $g -> $snapped out of range", snapped in -12.0..12.0)
            assertEquals("gain $g not on 0.5 step", 0.0, ((snapped + 12.0) * 2.0) % 1.0, 0.0001)
        }
        val qs = listOf(0.2, 0.24, 0.3, 1.44, 5.55, 15.99, 16.0)
        for (q in qs) {
            val snapped = ParametricEqStore.snapQ(q)
            assertTrue("q $q -> $snapped out of range", snapped in 0.2..16.0)
            val steps = (snapped - 0.2) * 10.0
            assertEquals("q $q not on 0.1 step", kotlin.math.round(steps).toDouble(), steps, 0.0001)
        }
        val preamps = listOf(-99.0, -4.3, 2.26, 8.74, 99.0)
        for (p in preamps) {
            val snapped = ParametricEqStore.snapPreamp(p)
            assertTrue("preamp $p -> $snapped out of range", snapped in -12.0..12.0)
            assertEquals("preamp $p not on 0.5 step", 0.0, ((snapped + 12.0) * 2.0) % 1.0, 0.0001)
        }
    }

    @Test
    fun `autoEq import sanitizes rows and the preamp`() {
        val csv = """
            Preamp: ignored
            preamp, -4.3
            frequency,gain,q
            100,3.26,1.44
            30000,20,99
            20,-99,99
            1000,NaN,1.4
        """.trimIndent()
        val (bands, preamp) = ParametricEqStore.parseAutoEqCsv(csv)
        assertEquals(-4.5, preamp, 0.0001)
        // 30000 Hz and NaN are skipped; 100 Hz and 20 Hz are kept and snapped.
        assertEquals(2, bands.size)
        assertEquals(100.0, bands[0].freqHz, 0.0001)
        assertEquals(3.5, bands[0].gainDb, 0.0001)
        assertEquals(1.4, bands[0].q, 0.0001)
        assertEquals(20.0, bands[1].freqHz, 0.0001)
        assertEquals(-12.0, bands[1].gainDb, 0.0001)
        assertEquals(16.0, bands[1].q, 0.0001)
    }

    @Test
    fun `stored preamp outside the slider range or NaN loads safely`() {
        val fake = FakePrefsContext()
        val ctx = fake.context
        val store = fake.store("app_prefs")
        for (raw in listOf(99.3, Double.NaN, -77.0)) {
            fake.store("app_prefs").values.clear()
            store.values[ParametricEqStore.KEY_MIGRATED] = true
            store.values[ParametricEqStore.routeKey(0, "enabled")] = true
            store.values[ParametricEqStore.routeKey(0, "preamp_db")] = raw.toRawBits()
            ParametricEqStore.attach(ctx)
            ParametricEqStore.selectRoute(ctx, 0)
            val loaded = ParametricEqStore.preampDb
            assertTrue("raw $raw loaded $loaded", loaded in -12.0..12.0)
            assertEquals(0.0, ((loaded + 12.0) * 2.0) % 1.0, 0.0001)
        }
    }

    @Test
    fun `equalizer controls snapped and refresh after import`() {
        val path = "app/src/main/java/com/music/myusiq/ui/EqualizerFragment.kt"
        val f = if (java.io.File(path).exists()) java.io.File(path) else java.io.File(path.removePrefix("app/"))
        val source = f.readText()
        assertTrue(source.contains("ParametricEqStore.snapGain(band.gainDb)"))
        assertTrue(source.contains("ParametricEqStore.snapQ(band.q)"))
        assertTrue(source.contains("ParametricEqStore.snapPreamp"))
        assertTrue(source.contains("ParametricEqStore.sanitizeFrequency"))
        assertTrue(source.contains("setEnabled(ctx, true)"))
        assertTrue(source.contains("refreshPeqUi()"))
        assertTrue(!source.contains("value = band.gainDb.toFloat()"))
        assertTrue(!source.contains("value = band.q.toFloat()"))
        // The rejected frequency text is replaced with the saved value.
        assertTrue(source.contains("freqInput.setText(formatFrequency(currentBand.freqHz))"))
    }
}
