package com.music.myusiq.ui.components

import android.content.Context
import android.content.res.Configuration
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.music.myusiq.R
import com.music.myusiq.utils.ThemeUtils

class SettingsHubItem @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr) {

    private val hubAttrs: AttributeSet? = attrs

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(20)
        
        val typedArray = context.obtainStyledAttributes(attrs, R.styleable.SettingsHubItem)
        var iconRes = 0
        var titleText: String? = null
        var subtitleText: String? = null
        try {
            iconRes = typedArray.getResourceId(R.styleable.SettingsHubItem_hubIcon, 0)
            titleText = typedArray.getString(R.styleable.SettingsHubItem_hubTitle)
            subtitleText = typedArray.getString(R.styleable.SettingsHubItem_hubSubtitle)
        } catch (_: Exception) {
            // Fallback gracefully if attribute resolution fails
        } finally {
            typedArray.recycle()
        }

        LayoutInflater.from(context).inflate(R.layout.view_settings_hub_item, this, true)

        findViewById<ImageView>(R.id.ivHubIcon).apply {
            if (iconRes != 0) setImageResource(iconRes)
        }
        refreshThemeColors()
        
        findViewById<TextView>(R.id.tvHubTitle).text = titleText
        findViewById<TextView>(R.id.tvHubSubtitle).text = subtitleText
        
        val outValue = TypedValue()
        if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)) {
            if (outValue.resourceId != 0) {
                setBackgroundResource(outValue.resourceId)
            } else if (outValue.type >= TypedValue.TYPE_FIRST_COLOR_INT && outValue.type <= TypedValue.TYPE_LAST_COLOR_INT) {
                setBackgroundColor(outValue.data)
            }
        }
        isClickable = true
        isFocusable = true
    }

    /** Re-reads the icon tint from the live theme after a light/dark change. */
    fun refreshThemeColors() {
        val fallback = ThemeUtils.getThemeColor(context, android.R.attr.colorPrimary)
        val typedArray = context.obtainStyledAttributes(hubAttrs, R.styleable.SettingsHubItem)
        val tint = try {
            typedArray.getColor(R.styleable.SettingsHubItem_hubIconTint, fallback)
        } catch (_: Exception) {
            fallback
        } finally {
            typedArray.recycle()
        }
        findViewById<ImageView>(R.id.ivHubIcon)?.setColorFilter(tint)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshThemeColors()
    }

    private fun setPadding(dp: Int) {
        val px = (dp * context.resources.displayMetrics.density).toInt()
        setPadding(px, px, px, px)
    }
}
