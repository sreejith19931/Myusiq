package com.music.myusiq.utils

/**
 * Pure rules for the setup folder step: what is selected by default, when the
 * step can continue, and which folders become the blacklist.
 */
object SetupFolderPolicy {

    /**
     * Default selection for a fresh, untouched install: the public Music
     * folder when it exists among [folders], or a folder named "Music" on a
     * removable volume. When there is no Music folder at all, keep every
     * discovered folder included so setup never finishes with an empty library.
     * With no folders discovered, still point at [musicRoot].
     */
    fun defaultSelection(folders: Collection<String>, musicRoot: String): Set<String> {
        val paths = folders.map { it.trim() }.filter { it.isNotBlank() }
        val root = musicRoot.trim().trimEnd('/')
        val exactRoot = paths.firstOrNull { it.trimEnd('/').equals(root, ignoreCase = true) }
        if (exactRoot != null) return setOf(exactRoot)
        val namedMusic = paths.filter {
            it.trimEnd('/').substringAfterLast('/').equals("Music", ignoreCase = true)
        }
        if (namedMusic.isNotEmpty()) return setOf(namedMusic.maxByOrNull { it.length }!!)
        if (paths.isNotEmpty()) return paths.toSet()
        return if (root.isNotEmpty()) setOf(root) else emptySet()
    }

    /** Next is allowed only after the scan is ready and something is selected. */
    fun canContinue(scanReady: Boolean, selection: Collection<String>): Boolean =
        scanReady && selection.any { it.isNotBlank() }

    /**
     * Builds the blacklist for a scan-all commit. Returns null when nothing is
     * selected: an empty selection must never be committed as "blacklist
     * everything". A selected folder also includes its subfolders, and an
     * existing blacklist entry that covers a selected folder is dropped.
     */
    fun blacklistForSelection(
        existingBlacklist: Set<String>,
        discoveredFolders: Collection<String>,
        selectedFolders: Collection<String>,
    ): Set<String>? {
        val selected = selectedFolders
            .map { it.trim().trimEnd('/').lowercase() }
            .filter { it.isNotEmpty() }
            .toSet()
        if (selected.isEmpty()) return null

        val kept = existingBlacklist.filterNot { entry ->
            val entryLower = entry.trimEnd('/').lowercase()
            selected.any { sel -> PathMatch.isUnder(sel, entryLower) }
        }.toMutableSet()

        discoveredFolders.forEach { path ->
            val pathLower = path.trimEnd('/').lowercase()
            val isSelectedOrInsideSelected = selected.any { sel -> PathMatch.isUnder(pathLower, sel) }
            val hasSelectedInside = selected.any { sel -> PathMatch.isUnder(sel, pathLower) && sel != pathLower }
            if (!isSelectedOrInsideSelected && !hasSelectedInside) {
                val alreadyCovered = kept.any { entry ->
                    PathMatch.matchesExclusion(pathLower, entry.lowercase())
                }
                if (!alreadyCovered) kept.add(path)
            }
        }
        return kept
    }
}
