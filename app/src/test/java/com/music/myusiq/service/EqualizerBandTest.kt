package com.music.myusiq.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The 10-band table and the presets, which is the part of the equaliser that a
 * wrong number silently breaks: a preset with nine gains leaves one band flat,
 * and a band outside the reported range is clamped away on the phone.
 *
 * The log-weighted spread of these ten gains onto the hardware bands needs a
 * real android.media.audiofx.Equalizer, so it is not covered here.
 */
class EqualizerBandTest {

    @Test
    fun `there are ten bands with rising centre frequencies`() {
        assertEquals(10, EqualizerManager.getNumberOfBands().toInt())

        assertEquals(31_000, EqualizerManager.getCenterFrequency(0))
        assertEquals(1_000_000, EqualizerManager.getCenterFrequency(5))
        assertEquals(16_000_000, EqualizerManager.getCenterFrequency(9))
    }

    @Test
    fun `a band outside the table has no frequency and no level`() {
        assertEquals(0, EqualizerManager.getCenterFrequency(10))
        assertEquals(0, EqualizerManager.getCenterFrequency(-1))
        assertEquals(0, EqualizerManager.getBandLevel(10).toInt())
        assertEquals(0, EqualizerManager.getBandLevel(-1).toInt())
    }

    @Test
    fun `the table itself is ten rising frequencies`() {
        assertEquals(10, EqualizerManager.TEN_BAND_FREQUENCIES.size)
        assertEquals(
            EqualizerManager.TEN_BAND_FREQUENCIES.sorted(),
            EqualizerManager.TEN_BAND_FREQUENCIES.toList(),
        )
    }

    @Test
    fun `every preset has ten gains inside the reported range`() {
        val range = EqualizerManager.getBandLevelRange()
        assertEquals(-1500, range[0].toInt())
        assertEquals(1500, range[1].toInt())

        EqualizerManager.presetsMap.forEach { (name, gains) ->
            assertEquals("$name must set all ten bands", 10, gains.size)
            gains.forEach { gain ->
                val value = gain.toInt()
                assertTrue(
                    "$name has a gain of $value, outside ${range[0]}..${range[1]}",
                    value >= range[0] && value <= range[1],
                )
            }
        }
    }

    @Test
    fun `the flat preset is silent on every band`() {
        val flat = EqualizerManager.presetsMap.getValue("Flat")
        assertEquals(10, flat.size)
        assertTrue(flat.all { it.toInt() == 0 })
    }
}
