package com.music.myusiq.ui.components

import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.music.myusiq.ui.ThemeApplier

/**
 * Bottom sheets are separate windows. When one opens, copy the live Activity
 * theme to its window, tint the sheet and set its dim from the sheet surface.
 * The navigation bar icons follow the sheet surface, and the status bar icons
 * follow the page or player behind the status bar so they stay visible.
 */
open class ThemedBottomSheetDialogFragment : BottomSheetDialogFragment() {
    override fun onStart() {
        super.onStart()
        activity?.let { ThemeApplier.applySheetWindowTheme(it, this) }
    }
}
