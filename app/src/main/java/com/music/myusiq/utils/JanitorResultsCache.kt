package com.music.myusiq.utils

import android.content.Context
import com.music.myusiq.domain.models.JanitorItemType
import com.music.myusiq.domain.models.JanitorUpdateItem
import com.music.myusiq.domain.models.PendingTrackEdit
import com.music.myusiq.domain.models.Song
import com.music.myusiq.domain.usecase.FieldValue
import com.music.myusiq.domain.usecase.MetadataField
import com.music.myusiq.domain.usecase.MetadataFixPlan
import com.music.myusiq.domain.usecase.MetadataFixPlanner
import com.music.myusiq.domain.usecase.MetadataSource
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Persists the Janitor's background scan results so the review sheet can
 * open them directly instead of re-running the whole network scan, and
 * remembers matches the user dismissed so they stop being re-proposed.
 */
object JanitorResultsCache {
    private const val FILE_NAME = "janitor_last_results.json"
    private const val MAX_AGE_MS = 72L * 60 * 60 * 1000

    data class CachedResults(val timestamp: Long, val items: List<JSONObject>)

    fun save(context: Context, results: List<JanitorUpdateItem>) {
        try {
            val root = JSONObject()
            root.put("timestamp", System.currentTimeMillis())
            val arr = JSONArray()
            for (item in results) {
                val e = item.proposedEdit
                arr.put(JSONObject().apply {
                    put("songId", item.songId)
                    put("itemType", item.itemType.name)
                    put("isSelected", item.isSelected)
                    put("title", e.title)
                    put("artist", e.artist)
                    put("album", e.album)
                    put("year", e.year)
                    put("genre", e.genre)
                    put("artworkUri", e.artworkUri?.toString() ?: "")
                    put("path", e.path)
                    put("confidence", e.matchConfidence)
                    // What the fix would change, and whether the track already
                    // has art, so a cached scan still answers the review filters.
                    put("hasArtwork", item.hasArtwork)
                    put("genreGuessed", item.genreGuessed)
                    item.fixPlan?.let { plan -> put("plan", planToJson(plan)) }
                })
            }
            root.put("items", arr)
            File(context.cacheDir, FILE_NAME).writeText(root.toString())
        } catch (_: Exception) {}
    }

    fun load(context: Context): CachedResults? {
        return try {
            val file = File(context.cacheDir, FILE_NAME)
            if (!file.exists()) return null
            val root = JSONObject(file.readText())
            val ts = root.optLong("timestamp", 0)
            if (System.currentTimeMillis() - ts > MAX_AGE_MS) {
                file.delete()
                return null
            }
            CachedResults(ts, mutableListOf<JSONObject>().apply {
                val arr = root.optJSONArray("items") ?: return@apply
                for (i in 0 until arr.length()) add(arr.getJSONObject(i))
            })
        } catch (_: Exception) {
            null
        }
    }

    /** Rebuilds JanitorUpdateItems against the current library. */
    fun rebuildItems(
        context: Context,
        library: List<Song>,
    ): List<JanitorUpdateItem> {
        val cached = load(context) ?: return emptyList()
        val byId = library.associateBy { it.id.toString() }
        return cached.items.mapNotNull { e ->
            val song = byId[e.optString("songId")] ?: return@mapNotNull null
            val edit = PendingTrackEdit(
                songId = song.id,
                title = e.optString("title"),
                artist = e.optString("artist"),
                album = e.optString("album"),
                year = e.optString("year"),
                genre = e.optString("genre"),
                artworkUri = e.optString("artworkUri").takeIf { it.isNotBlank() }?.let { android.net.Uri.parse(it) },
                path = e.optString("path"),
                matchConfidence = e.optInt("confidence", 0)
            )
            val itemType = try { JanitorItemType.valueOf(e.optString("itemType", "SUGGESTION")) } catch (_: Exception) { JanitorItemType.SUGGESTION }
            val hasArtwork = e.optBoolean("hasArtwork", false)
            // A cache written before the plan was kept has no plan: build one
            // from the edit, so the review sheet still says what will change.
            val plan = runCatching { planFromJson(e.optJSONObject("plan")) }.getOrNull()
                ?: MetadataFixPlanner.planForEdit(song, edit, hasArtwork)
            JanitorUpdateItem(
                songId = song.id.toString(),
                song = song,
                currentArtworkUri = if (hasArtwork) {
                    runCatching {
                        com.music.myusiq.utils.ArtworkUtils
                            .getArtworkFile(context, song.id, song.path, song.album)
                            ?.takeIf { it.exists() && it.length() > 0 }
                            ?.let { android.net.Uri.fromFile(it) }
                    }.getOrNull()
                } else {
                    null
                },
                itemType = itemType,
                rawMetadata = mapOf("title" to edit.title, "artist" to edit.artist, "album" to edit.album),
                proposedEdit = edit,
                isSelected = e.optBoolean("isSelected", false),
                suggestedMatches = emptyList(),
                fixPlan = plan,
                genreGuessed = if (e.has("genreGuessed")) {
                    e.optBoolean("genreGuessed", false)
                } else {
                    plan.genre.source == MetadataSource.ONLINE
                },
                hasArtwork = hasArtwork
            )
        }
    }

    // ------------------------------------------------------------------ plan

    /** The fix plan, field by field, so a cached scan keeps its summary text. */
    private fun planToJson(plan: MetadataFixPlan): JSONObject = JSONObject().apply {
        put("title", fieldToJson(plan.title))
        put("artist", fieldToJson(plan.artist))
        put("album", fieldToJson(plan.album))
        put("year", fieldToJson(plan.year))
        put("genre", fieldToJson(plan.genre))
        put("artwork", fieldToJson(plan.artwork))
        put("changed", JSONArray(plan.changed.map { it.name }))
        put("missing", JSONArray(plan.missing.map { it.name }))
    }

    private fun fieldToJson(value: FieldValue): JSONObject = JSONObject().apply {
        put("v", value.value ?: "")
        put("s", value.source.name)
    }

    /** Null when the object has no usable plan (a cache from a trial build). */
    private fun planFromJson(root: JSONObject?): MetadataFixPlan? {
        if (root == null || root.length() == 0) return null
        fun field(name: String): FieldValue {
            val entry = root.optJSONObject(name) ?: return FieldValue(null, MetadataSource.NONE)
            return FieldValue(
                entry.optString("v").takeIf { it.isNotBlank() },
                sourceOf(entry.optString("s")),
            )
        }
        fun fields(name: String): List<MetadataField> {
            val array = root.optJSONArray(name) ?: return emptyList()
            return (0 until array.length()).mapNotNull { index ->
                val text = array.optString(index)
                MetadataField.entries.firstOrNull { it.name == text }
            }
        }
        return MetadataFixPlan(
            title = field("title"),
            artist = field("artist"),
            album = field("album"),
            year = field("year"),
            genre = field("genre"),
            artwork = field("artwork"),
            changed = fields("changed"),
            missing = fields("missing"),
        )
    }

    private fun sourceOf(name: String): MetadataSource =
        MetadataSource.entries.firstOrNull { it.name == name } ?: MetadataSource.NONE

    /** Remembers proposals the user closed without applying, so the Janitor
     *  stops re-proposing the same rejected match on every scan. */
    fun recordDismissed(context: Context, items: List<JanitorUpdateItem>) {
        try {
            val prefs = context.getSharedPreferences("app_prefs", android.content.Context.MODE_PRIVATE)
            val existing = prefs.getStringSet("janitor_dismissed_matches", emptySet())?.toMutableSet() ?: mutableSetOf()
            for (item in items) {
                val e = item.proposedEdit
                existing.add("${item.songId}|${e.title.trim().lowercase()}|${e.artist.trim().lowercase()}")
            }
            // Bound growth
            if (existing.size > 500) existing.take(250).forEach { existing.remove(it) }
            prefs.edit().putStringSet("janitor_dismissed_matches", existing).apply()
        } catch (_: Exception) {}
    }
}
