package com.music.myusiq.data.platform

import com.music.myusiq.utils.PathMatch
import java.io.File

/**
 * Pure decisions for the scanner's extra file walk, kept out of the Android
 * class so a plain JVM test can cover them.
 */
internal object ScanWalkPolicy {

    /**
     * Which roots the file walk should visit: duplicates removed, broader
     * roots first, and any root that lies inside one already being walked
     * skipped (so Music/ is not walked twice when the whole primary storage is
     * allowed).
     */
    fun planRoots(roots: List<File>, normalize: (String) -> String): List<File> {
        val byNormalized = LinkedHashMap<String, File>()
        for (root in roots) {
            val key = normalize(root.absolutePath)
            if (key.isNotEmpty() && key !in byNormalized) byNormalized[key] = root
        }
        val kept = mutableListOf<Pair<String, File>>()
        for (root in byNormalized.values.sortedBy { it.absolutePath.length }) {
            val key = normalize(root.absolutePath)
            if (kept.any { (previous, _) -> PathMatch.isUnder(key, previous) }) continue
            kept.add(key to root)
        }
        return kept.map { it.second }
    }

    /**
     * True when [normalizedPath] is not one of the paths MediaStore already
     * returned. The check is per file, not per folder: one indexed song in
     * Music/ must not hide a newly copied, unindexed file in the same folder.
     */
    fun isNewFile(normalizedPath: String, knownPathsLowercase: Set<String>): Boolean =
        normalizedPath.lowercase() !in knownPathsLowercase
}
