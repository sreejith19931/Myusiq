package com.music.myusiq.ui.theme

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.card.MaterialCardView
import com.google.android.material.navigationrail.NavigationRailView
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.R as MaterialR

/**
 * Paints the phone's own colours onto the views that are already on screen.
 *
 * A theme change cannot be applied to a live activity without recreating it,
 * so the page, the cards, the bars, the text and the accent are recoloured in
 * place. Only views that still carry a theme colour are touched: a hard-coded
 * colour keeps its own colour.
 */
object SystemSurfaceApplier {

    /** Below this contrast a label is treated as unreadable and repainted. */
    private const val MIN_READABLE = 2.5

    fun apply(root: View, target: SystemSurfaces, previous: SystemSurfaces? = null) {
        val theme = readTheme(root.context)

        val surfaceFrom = setOfNotNull(theme.surfaces, previous?.let {
            setOf(it.background, it.surface, it.surfaceVariant)
        })
        val pageFrom = setOfNotNull(theme.page, previous?.let { setOf(it.background, it.surface) })
        val onSurfaceFrom = setOfNotNull(theme.onSurfaces, previous?.let { setOf(it.onSurface) })
        val onVariantFrom = setOfNotNull(theme.onSurfaceVariants, previous?.let { setOf(it.onSurfaceVariant) })
        val accentFrom = setOfNotNull(theme.accents, previous?.let { setOf(it.accent) })
        val accentContainerFrom = setOfNotNull(
            theme.accentContainers,
            previous?.let { setOf(it.accentContainer) },
        )

        walk(root) { view ->
            when (view) {
                is MaterialCardView -> {
                    val current = view.cardBackgroundColor.defaultColor
                    when {
                        current == Color.TRANSPARENT -> Unit
                        current in surfaceFrom -> {
                            view.setCardBackgroundColor(target.surface)
                            if (view.strokeWidth > 0) view.strokeColor = target.outlineVariant
                        }
                        current in accentContainerFrom ->
                            view.setCardBackgroundColor(target.accentContainer)
                    }
                }
                is BottomNavigationView -> {
                    view.backgroundTintList = ColorStateList.valueOf(target.surface)
                    view.setBackgroundColor(target.surface)
                    view.itemIconTintList = accentSelector(target.accent)
                    view.itemTextColor = accentSelector(target.accent)
                }
                is NavigationRailView -> {
                    view.backgroundTintList = ColorStateList.valueOf(target.surface)
                    view.setBackgroundColor(target.surface)
                    view.itemIconTintList = accentSelector(target.accent)
                    view.itemTextColor = accentSelector(target.accent)
                }
                is ImageView -> {
                    val tint = view.imageTintList?.defaultColor
                    if (tint != null) {
                        if (tint in accentFrom ||
                            SystemSurfaceResolver.contrast(tint, target.surface) < MIN_READABLE
                        ) {
                            view.imageTintList = ColorStateList.valueOf(target.accent)
                        }
                    }
                }
                is TextView -> {
                    val current = view.currentTextColor
                    when {
                        current in onSurfaceFrom -> view.setTextColor(target.onSurface)
                        current in onVariantFrom -> view.setTextColor(target.onSurfaceVariant)
                        current in accentFrom -> view.setTextColor(target.accent)
                        current in accentContainerFrom -> view.setTextColor(target.accent)
                    }
                    // A colour that cannot be read on the new surface is
                    // replaced, so a stale theme can never hide a label.
                    if (view.text.isNotEmpty() &&
                        SystemSurfaceResolver.contrast(view.currentTextColor, target.surface) < MIN_READABLE
                    ) {
                        view.setTextColor(target.onSurface)
                    }
                    val compound = view.compoundDrawableTintList?.defaultColor
                    if (compound != null && compound in accentFrom) {
                        view.compoundDrawableTintList = ColorStateList.valueOf(target.accent)
                    }
                }
            }

            if (view !is MaterialCardView) {
                val background = view.background
                if (background is ColorDrawable) {
                    when (background.color) {
                        in pageFrom -> view.setBackgroundColor(target.background)
                        in surfaceFrom -> view.setBackgroundColor(target.surface)
                    }
                }
            }

            // A tint list wins over a plain background colour, so it must be
            // replaced as well. This is what the bottom bar and the filled
            // buttons use.
            val tint = view.backgroundTintList?.defaultColor
            if (tint != null) {
                when {
                    tint in pageFrom || tint in surfaceFrom ->
                        view.backgroundTintList = ColorStateList.valueOf(target.surface)
                    tint in accentFrom ->
                        view.backgroundTintList = ColorStateList.valueOf(target.accent)
                    tint in accentContainerFrom ->
                        view.backgroundTintList = ColorStateList.valueOf(target.accentContainer)
                }
            }
        }
    }

    /**
     * Recolours a dialog panel, which is its own window and so is not reached
     * by the view walk.
     */
    fun tintDialog(dialog: Dialog, target: SystemSurfaces) {
        val window = dialog.window ?: return
        val shape = findShape(window.decorView.background) ?: return
        shape.fillColor = ColorStateList.valueOf(target.surface)
    }

    private fun accentSelector(accent: Int): ColorStateList = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf(-android.R.attr.state_checked)),
        intArrayOf(accent, (accent and 0x00FFFFFF) or 0x66000000),
    )

    private fun setOfNotNull(first: Set<Int>, second: Set<Int>?): Set<Int> =
        if (second == null) first else first + second

    private fun findShape(drawable: Drawable?): MaterialShapeDrawable? = when (drawable) {
        is MaterialShapeDrawable -> drawable
        is InsetDrawable -> findShape(drawable.drawable)
        else -> null
    }

    private fun walk(view: View, action: (View) -> Unit) {
        action(view)
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) walk(view.getChildAt(index), action)
        }
    }

    private class ThemeColors(
        val surfaces: Set<Int>,
        val page: Set<Int>,
        val onSurfaces: Set<Int>,
        val onSurfaceVariants: Set<Int>,
        val accents: Set<Int>,
        val accentContainers: Set<Int>,
    )

    // The indexes below are TypedArray positions, not resource ids. Lint reads
    // them as resource ids and reports a type error that does not exist.
    @SuppressLint("ResourceType")
    private fun readTheme(context: Context): ThemeColors {
        val attrs = context.obtainStyledAttributes(
            intArrayOf(
                MaterialR.attr.colorSurface,
                MaterialR.attr.colorSurfaceContainer,
                MaterialR.attr.colorSurfaceContainerLow,
                MaterialR.attr.colorSurfaceContainerHigh,
                MaterialR.attr.colorSurfaceContainerHighest,
                MaterialR.attr.colorSurfaceVariant,
                android.R.attr.colorBackground,
                MaterialR.attr.colorOnSurface,
                MaterialR.attr.colorOnSurfaceVariant,
                MaterialR.attr.colorOnBackground,
                androidx.appcompat.R.attr.colorPrimary,
                MaterialR.attr.colorPrimaryContainer,
                MaterialR.attr.colorSecondaryContainer,
                MaterialR.attr.colorTertiaryContainer,
            )
        )
        return try {
            val surfaces = buildSet {
                for (index in 0..5) add(attrs.getColor(index, Color.TRANSPARENT))
            }
            ThemeColors(
                surfaces = surfaces,
                page = surfaces + attrs.getColor(6, Color.TRANSPARENT),
                onSurfaces = setOf(
                    attrs.getColor(7, Color.TRANSPARENT),
                    attrs.getColor(9, Color.TRANSPARENT),
                ),
                onSurfaceVariants = setOf(attrs.getColor(8, Color.TRANSPARENT)),
                accents = setOf(attrs.getColor(10, Color.TRANSPARENT)),
                accentContainers = setOf(
                    attrs.getColor(11, Color.TRANSPARENT),
                    attrs.getColor(12, Color.TRANSPARENT),
                    attrs.getColor(13, Color.TRANSPARENT),
                ),
            )
        } finally {
            attrs.recycle()
        }
    }
}
