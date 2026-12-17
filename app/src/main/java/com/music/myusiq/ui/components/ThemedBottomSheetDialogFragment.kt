package com.music.myusiq.ui.components

import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.music.myusiq.ui.ThemeApplier

/**
 * Bottom sheets are separate windows. When one opens, copy the live Activity
 * theme to its window, tint the sheet and set its bar icons and dim from the
 * sheet surface.
 */
open class ThemedBottomSheetDialogFragment : BottomSheetDialogFragment() {
    override fun onStart() {
        super.onStart()
        activity?.let { ThemeApplier.applySheetWindowTheme(it, this) }
    }
}
