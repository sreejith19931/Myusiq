package com.music.myusiq.ui

import android.app.Activity
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import androidx.core.view.WindowCompat
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentActivity
import com.google.android.material.color.DynamicColors
import com.music.myusiq.R
import com.music.myusiq.utils.PlayerButtonColors
import com.music.myusiq.utils.ThemeUtils

/**
 * Applies a theme change to the running screen instead of rebuilding the app.
 *
 * The Activity keeps its fragments, its view model and the player sheet. The
 * new palette goes on the Activity theme, the window and the system bars are
 * repainted, and only the visible page is built again so its widgets take the
 * new colours. An open dialog is left alone.
 *
 * If the page cannot be rebuilt in place, the Activity is rebuilt as before:
 * a wrong screen is worse than a short rebuild.
 */
object ThemeApplier {

    /** Puts [styleKey] on the running Activity and repaints the window. */
    fun applyPaletteNow(activity: Activity, styleKey: String, useCustomFont: Boolean) {
        if (activity.isFinishing || activity.isDestroyed) return
        val manager = ThemeSettingsManager(activity)
        val style = ThemeSettingsManager.normalizeColorStyle(styleKey)
        manager.applyColorStyle(activity, style)
        if (style == "system_colors") {
            runCatching { DynamicColors.applyToActivityIfAvailable(activity) }
        }
        // Apply the typography overlay after Dynamic Colors so the colour
        // overlay cannot drop the custom font.
        manager.applyTypography(activity, useCustomFont)

        val background = ThemeUtils.getThemeColor(activity, android.R.attr.colorBackground)
        activity.window?.setBackgroundDrawable(ColorDrawable(background))
        val barIconsAreDark = PlayerButtonColors.relativeLuminance(background) > 0.5
        activity.window?.let { window ->
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.isAppearanceLightStatusBars = barIconsAreDark
            controller.isAppearanceLightNavigationBars = barIconsAreDark
        }
    }

    /**
     * Builds the visible page again so its widgets resolve the new colours.
     * The scroll position is put back. Dialog fragments are skipped, so an
     * open dialog survives the change.
     */
    /** True when a page was rebuilt in place; false when there was none. */
    fun refreshVisibleScreen(activity: FragmentActivity, recreateOnFailure: Boolean = true): Boolean {
        // Tabs live directly in the activity's FragmentManager. Looking inside
        // navHostFragment's childFragmentManager found nothing, so System
        // theme changes never repainted the visible page.
        val fragmentManager = activity.supportFragmentManager
        val targets = fragmentManager.fragments.filter { fragment ->
            fragment.view != null && fragment !is DialogFragment &&
                fragment !is PlayerFragment && fragment.isVisible
        }
        if (targets.isEmpty()) return false
        var refreshed = false
        for (target in targets) {
            val scrollY = findScroller(target.view)?.second ?: 0
            try {
                fragmentManager.beginTransaction()
                    .detach(target)
                    .attach(target)
                    .commitNowAllowingStateLoss()
                refreshed = true
            } catch (_: Exception) {
                if (recreateOnFailure) activity.recreate()
                return false
            }
            target.view?.post {
                val scroller = findScroller(target.view)?.first ?: return@post
                when (scroller) {
                    is ScrollView -> scroller.scrollTo(0, scrollY)
                    is NestedScrollView -> scroller.scrollTo(0, scrollY)
                }
            }
        }
        return refreshed
    }

    /** The first vertical scroller of a page, with its current position. */
    private fun findScroller(root: View?): Pair<View, Int>? {
        if (root == null) return null
        if (root is ScrollView) return root to root.scrollY
        if (root is NestedScrollView) return root to root.scrollY
        if (root is androidx.recyclerview.widget.RecyclerView) return root to 0
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) {
                val found = findScroller(root.getChildAt(index))
                if (found != null) return found
            }
        }
        return null
    }
}
