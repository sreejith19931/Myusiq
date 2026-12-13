package com.music.myusiq.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rows a user taps most in the cleanup screens were 32 or 40 dp. Material
 * asks for 48 dp, and the app sets that as its own minimum elsewhere.
 */
class TouchTargetTest {

    private val layouts = listOf(
        "app/src/main/res/layout/item_janitor_update_review.xml",
        "app/src/main/res/layout/fragment_metadata_history.xml",
        "app/src/main/res/layout/dialog_edit_tags.xml",
        "app/src/main/res/layout/layout_widget_standard.xml",
    )

    @Test
    fun `no button is smaller than 48dp`() {
        layouts.forEach { path ->
            val text = file(path).readText()
            listOf("32dp", "40dp").forEach { small ->
                assertFalse(
                    "$path still sets a $small tap target",
                    text.contains("android:layout_width=\"$small\"") ||
                        text.contains("android:layout_height=\"$small\""),
                )
            }
            assertTrue("$path has no 48dp target", text.contains("48dp"))
        }
    }

    private fun file(path: String) = if (File(path).exists()) File(path) else File("../$path")
}
