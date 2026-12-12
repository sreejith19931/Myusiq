package com.music.myusiq.wear

import com.music.myusiq.shared.WearCapabilities
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The watch finds the phone by a capability name. If the two sides ever drift,
 * the remote silently loses its phone, so both files are read here.
 */
class WearCapabilityTest {

    private fun file(path: String): File {
        val candidates = listOf(File(path), File("../$path"), File("../../$path"))
        return candidates.firstOrNull { it.exists() } ?: File(path)
    }

    @Test
    fun `the phone advertises the capability the watch asks for`() {
        val xml = file("app/src/main/res/values/wear.xml").readText()
        assertTrue("android_wear_capabilities is missing", xml.contains("android_wear_capabilities"))
        assertTrue(
            "the phone does not advertise ${WearCapabilities.PHONE_APP}",
            xml.contains(WearCapabilities.PHONE_APP)
        )
    }

    @Test
    fun `the watch asks for the same name`() {
        val source = file("wear/src/main/java/com/music/myusiq/wear/controller/WearMediaController.kt").readText()
        assertTrue("the watch does not use WearCapabilities.PHONE_APP", source.contains("WearCapabilities.PHONE_APP"))
        assertFalse("a hard coded capability name is left behind", source.contains("\"myusiq_phone_app\""))
        assertEquals("myusiq_phone_app", WearCapabilities.PHONE_APP)
    }

    @Test
    fun `the phone is not installed on the watch`() {
        val watchXml = file("wear/src/main/res/values/wear.xml").readText()
        assertTrue("the watch advertises its own capability", watchXml.contains(WearCapabilities.WEAR_APP))
        assertFalse("the watch must not advertise the phone capability", watchXml.contains(WearCapabilities.PHONE_APP))
    }
}
