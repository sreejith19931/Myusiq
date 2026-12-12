package com.music.myusiq.ui

/**
 * The small pieces of arithmetic behind the grouped Tracks list.
 *
 * The chip row and the pinned section label share one bar above the list, so
 * the list never draws over them. A chip tap must land with the section header
 * fully visible, which means the scroll offset is the list's own top padding.
 */
object GroupScroll {

    /** No section is active (the list is empty or not grouped). */
    const val NO_SECTION = -1

    /**
     * The section that owns the first visible row: the last anchor at or above
     * [firstVisible]. [anchors] must be ascending.
     */
    fun activeSection(anchors: IntArray, firstVisible: Int): Int {
        if (anchors.isEmpty()) return NO_SECTION
        var active = NO_SECTION
        for (index in anchors.indices) {
            if (anchors[index] <= firstVisible) active = index else break
        }
        return active
    }

    /**
     * The offset a chip tap uses. The bar sits above the list, so the section
     * header must start at the list's content top, not at its very edge.
     */
    fun chipScrollOffset(listPaddingTop: Int): Int = listPaddingTop.coerceAtLeast(0)
}
