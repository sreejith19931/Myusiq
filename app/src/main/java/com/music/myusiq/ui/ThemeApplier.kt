package com.music.myusiq.ui

import android.app.Activity
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.ScrollView
import androidx.core.view.WindowCompat
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.color.DynamicColors
import com.google.android.material.shape.MaterialShapeDrawable
import com.music.myusiq.utils.MyusiqPrefs
import com.music.myusiq.utils.SystemBarIcons
import com.music.myusiq.utils.ThemeUtils

/**
 * Applies a theme change to the running screen instead of rebuilding the app.
 *
 * The Activity keeps its fragments, its view model and the player sheet. The
 * new palette goes on the Activity theme, the window and the system bars are
 * repainted, and every page with a view is built again so its widgets take the
 * new colours. Hidden pages in the back stack are built again too, so Back
 * never shows the old theme. The player keeps its view and repaints its own
 * controls, and open dialog fragments are built again with a new dialog context
 * so their windows and labels take the new theme too.
 *
 * If a page cannot be rebuilt in place, the Activity is rebuilt as before:
 * a wrong screen is worse than a short rebuild.
 */
interface ThemeRefreshable {
    /** Re-runs colours that were resolved from the previous theme context. */
    fun refreshTheme()
}

object ThemeApplier {

    /** Puts [styleKey] on the running Activity and repaints the window. */
    fun applyPaletteNow(
        activity: Activity,
        styleKey: String,
        useCustomFont: Boolean,
        systemUiMode: Int? = null,
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        syncNightConfiguration(activity, systemUiMode)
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
        // The visible page surface, not the theme background, owns the bars.
        // The Activity updates them again when the player or a sheet is shown.
        val pageSurface = ThemeUtils.getThemeColor(activity, com.google.android.material.R.attr.colorSurface)
        applySystemBarIcons(activity.window, pageSurface)
    }

    /**
     * Makes the Activity resources configuration carry the night bits of the
     * active mode before a theme style is resolved. In System mode this takes
     * the phone's new uiMode, so a system Light/Dark switch resolves the new
     * day or night resources instead of the stale ones.
     */
    private fun syncNightConfiguration(activity: Activity, systemUiMode: Int?) {
        val resources = activity.resources ?: return
        val mode = MyusiqPrefs.cachedThemeMode(activity)
        val systemMode = systemUiMode
            ?: activity.applicationContext.resources.configuration.uiMode
        val desired = ThemeNightPolicy.nightBits(mode, systemMode)
        val current = resources.configuration
        if (!ThemeNightPolicy.needsUpdate(current.uiMode, desired)) return
        val updated = Configuration(current)
        updated.uiMode = ThemeNightPolicy.withNightBits(current.uiMode, desired)
        runCatching { resources.updateConfiguration(updated, resources.displayMetrics) }
    }

    /** Sets status and navigation bar icons from the surface actually on screen. */
    fun applySystemBarIcons(window: Window?, surfaceColor: Int) {
        applySystemBarIcons(window, surfaceColor, surfaceColor)
    }

    /**
     * Sets the status bar icons from [statusBarSurfaceColor] and the navigation
     * bar icons from [navigationBarSurfaceColor]. An open sheet keeps its own
     * surface behind the navigation bar, but the status bar sits over the page
     * or player behind the sheet, so its icons must match that surface.
     */
    fun applySystemBarIcons(
        window: Window?,
        statusBarSurfaceColor: Int,
        navigationBarSurfaceColor: Int,
    ) {
        if (window == null) return
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = SystemBarIcons.needsDarkIcons(statusBarSurfaceColor)
        controller.isAppearanceLightNavigationBars =
            SystemBarIcons.needsDarkIcons(navigationBarSurfaceColor)
    }

    /**
     * Tints an open bottom sheet window from the live Activity palette, sets
     * its status bar icons from the page/player surface behind the status bar,
     * its navigation bar icons from the sheet surface and a dim that matches
     * that surface.
     *
     * Dialog fragments are built again with a new dialog context that inherits
     * the live Activity theme, so the sheet labels and widgets already resolve
     * the new colours. The old code copied the Activity theme onto the old
     * dialog window, which kept the old white labels on the new light sheet.
     */
    fun applySheetWindowTheme(activity: Activity, fragment: BottomSheetDialogFragment) {
        val dialog = fragment.dialog ?: return
        val window = dialog.window ?: return
        val sheetColor = ThemeUtils.getThemeColor(
            activity, com.google.android.material.R.attr.colorSurfaceContainerLow,
        )
        window.setDimAmount(SystemBarIcons.dimAmountFor(sheetColor))
        val statusSurface = if (activity is MainActivity) {
            activity.barSurfaceColor()
        } else {
            ThemeUtils.getThemeColor(activity, com.google.android.material.R.attr.colorSurface)
        }
        applySystemBarIcons(window, statusSurface, sheetColor)
        val sheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
        if (sheet != null) {
            val background = sheet.background?.mutate()
            if (background is MaterialShapeDrawable) {
                background.fillColor = ColorStateList.valueOf(sheetColor)
            } else {
                sheet.setBackgroundColor(sheetColor)
            }
        }
    }

    /**
     * Builds every page with a view again so its widgets resolve the new
     * colours. Hidden pages in the back stack are included: Settings keeps its
     * hub hidden behind a subpage, and Back must show it in the new theme.
     * The scroll position is put back. The player repaints its own controls,
     * and open dialog fragments are built again.
     *
     * True when a page was rebuilt in place; false when there was none.
     */
    fun refreshVisibleScreen(activity: FragmentActivity, recreateOnFailure: Boolean = true): Boolean {
        // Tabs live directly in the activity's FragmentManager. Looking inside
        // navHostFragment's childFragmentManager found nothing, so System
        // theme changes never repainted the visible page.
        val fragmentManager = activity.supportFragmentManager
        val targets = fragmentManager.fragments.filter { fragment ->
            fragment.view != null && !fragment.isRemoving && !fragment.isDetached &&
                fragment !is DialogFragment && fragment !is PlayerFragment
        }
        var refreshed = false
        var failed = false
        for (target in targets) {
            val snapshot = captureScroll(target.view)
            try {
                rebuildFragmentView(fragmentManager, target)
                refreshed = true
            } catch (_: Exception) {
                failed = true
                continue
            }
            restoreScroll(target, snapshot)
            if (target is ThemeRefreshable) target.refreshTheme()
        }
        // The player keeps its view and playback state; it repaints its own
        // controls and static views from the live theme.
        fragmentManager.fragments.filterIsInstance<PlayerFragment>().forEach { player ->
            if (player.view != null) {
                player.refreshTheme()
                refreshed = true
            }
        }
        // Dialogs and bottom sheets are separate windows, so they are built
        // again too. Their state lives in the fragment, not in the view.
        if (refreshDialogs(fragmentManager)) refreshed = true
        if (failed && recreateOnFailure) {
            activity.recreate()
            return false
        }
        return refreshed
    }

    /**
     * Destroys the fragment view in one transaction and builds it again in a
     * second one. FragmentManager runs a detach and an attach in the same
     * transaction as one state move: the expected state does not change, so
     * the old view is kept and the page never takes the new theme. Two
     * commits force onDestroyView and then onCreateView, and for a
     * DialogFragment they create a new dialog from the live Activity theme.
     */
    private fun rebuildFragmentView(manager: FragmentManager, fragment: Fragment) {
        manager.beginTransaction()
            .detach(fragment)
            .commitNowAllowingStateLoss()
        try {
            manager.beginTransaction()
                .attach(fragment)
                .commitNowAllowingStateLoss()
        } catch (error: Exception) {
            // Leave the fragment attached before the recreate fallback runs.
            runCatching {
                manager.beginTransaction()
                    .attach(fragment)
                    .commitNowAllowingStateLoss()
            }
            throw error
        }
    }

    /** Rebuilds open dialog fragments, including dialogs owned by a page. */
    private fun refreshDialogs(rootManager: FragmentManager): Boolean {
        var refreshed = false
        val pending = ArrayDeque<FragmentManager>()
        pending.add(rootManager)
        val visited = HashSet<Fragment>()
        val dialogs = ArrayList<Pair<FragmentManager, DialogFragment>>()
        while (pending.isNotEmpty()) {
            val manager = pending.removeFirst()
            for (fragment in manager.fragments.toList()) {
                if (!visited.add(fragment)) continue
                if (fragment is DialogFragment && !fragment.isRemoving &&
                    (fragment.view != null || fragment.dialog?.isShowing == true)
                ) {
                    dialogs.add(manager to fragment)
                }
                val child = fragment.childFragmentManager
                if (child.fragments.isNotEmpty()) pending.add(child)
            }
        }
        for ((manager, fragment) in dialogs) {
            try {
                rebuildFragmentView(manager, fragment)
                val sheet = fragment as? BottomSheetDialogFragment
                val dialogActivity = fragment.activity
                if (sheet != null && dialogActivity != null) {
                    applySheetWindowTheme(dialogActivity, sheet)
                }
                if (fragment is ThemeRefreshable) fragment.refreshTheme()
                refreshed = true
            } catch (_: Exception) {
                // A dialog that is already closing is left alone.
            }
        }
        return refreshed
    }

    private data class ScrollSnapshot(
        val scrollY: Int = 0,
        val firstPosition: Int = RecyclerView.NO_POSITION,
        val offset: Int = 0,
    )

    /** The first vertical scroller of a page, with its current position. */
    private fun captureScroll(root: View?): ScrollSnapshot {
        if (root == null) return ScrollSnapshot()
        if (root is ScrollView) return ScrollSnapshot(scrollY = root.scrollY)
        if (root is NestedScrollView) return ScrollSnapshot(scrollY = root.scrollY)
        if (root is RecyclerView) {
            val layoutManager = root.layoutManager as? LinearLayoutManager
            val position = layoutManager?.findFirstVisibleItemPosition() ?: RecyclerView.NO_POSITION
            val child = if (position != RecyclerView.NO_POSITION) {
                layoutManager?.findViewByPosition(position)
            } else {
                null
            }
            return ScrollSnapshot(firstPosition = position, offset = child?.top ?: 0)
        }
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) {
                val found = captureScroll(root.getChildAt(index))
                if (found != ScrollSnapshot()) return found
            }
        }
        return ScrollSnapshot()
    }

    private fun restoreScroll(target: Fragment, snapshot: ScrollSnapshot) {
        if (snapshot == ScrollSnapshot()) return
        target.view?.post {
            val root = target.view ?: return@post
            val scroller = findScroller(root) ?: return@post
            when (scroller) {
                is ScrollView -> scroller.scrollTo(0, snapshot.scrollY)
                is NestedScrollView -> scroller.scrollTo(0, snapshot.scrollY)
                is RecyclerView -> if (snapshot.firstPosition != RecyclerView.NO_POSITION) {
                    (scroller.layoutManager as? LinearLayoutManager)
                        ?.scrollToPositionWithOffset(snapshot.firstPosition, snapshot.offset)
                }
            }
        }
    }

    /** The first vertical scroller of a page. */
    private fun findScroller(root: View?): View? {
        if (root == null) return null
        if (root is ScrollView || root is NestedScrollView || root is RecyclerView) return root
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) {
                val found = findScroller(root.getChildAt(index))
                if (found != null) return found
            }
        }
        return null
    }
}
