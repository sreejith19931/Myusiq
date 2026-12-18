package com.music.myusiq.ui

import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.widget.TextView
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch

/**
 * Makes every switch row under this view toggle its switch from a tap anywhere
 * on the row. The switch itself stays usable. TalkBack gets one switch control
 * per row with the row text, the current state and the toggle action.
 */
fun View.bindSwitchRows() {
    forEachSwitch { switch ->
        val row = switch.parent as? View ?: return@forEachSwitch
        if (row !is MaterialCardView) switch.bindClickableRow(row)
    }
}

private fun View.forEachSwitch(visit: (MaterialSwitch) -> Unit) {
    if (this is MaterialSwitch) visit(this)
    if (this is ViewGroup) {
        for (i in 0 until childCount) getChildAt(i).forEachSwitch(visit)
    }
}

/**
 * Binds [row] as the clickable row for this switch. Safe to call again, for
 * example after the switch changes its enabled state while loading.
 *
 * The switch keeps its own click. A tap on the switch is consumed by the
 * switch, so the row listener does not fire a second time.
 */
fun MaterialSwitch.bindClickableRow(row: View = parent as View) {
    row.isClickable = true
    row.isFocusable = true
    row.isEnabled = isEnabled
    row.setOnClickListener {
        if (!isEnabled) return@setOnClickListener
        toggle()
        row.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
    }

    // The row is the single TalkBack control for this switch. Hide the inner
    // switch from TalkBack so it is not read twice, and keep keyboard focus
    // on the row as well.
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    isFocusable = false

    ViewCompat.setAccessibilityDelegate(row, object : AccessibilityDelegateCompat() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.className = "android.widget.Switch"
            info.isCheckable = true
            info.isChecked = this@bindClickableRow.isChecked
            info.isEnabled = this@bindClickableRow.isEnabled
            info.isClickable = true
            info.isFocusable = true
            val label = rowText(row, this@bindClickableRow)
            if (label.isNotEmpty()) info.contentDescription = label
            info.addAction(AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK)
        }
    })
}

/** Reads the visible title and description of the row, never the switch itself. */
private fun rowText(row: View, switch: MaterialSwitch): String {
    val parts = mutableListOf<String>()
    fun collect(view: View) {
        if (view === switch) return
        if (view is TextView && view.isVisible) {
            val text = view.text?.toString()?.trim().orEmpty()
            if (text.isNotEmpty()) parts += text
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) collect(view.getChildAt(i))
        }
    }
    collect(row)
    return parts.distinct().joinToString(", ")
}
