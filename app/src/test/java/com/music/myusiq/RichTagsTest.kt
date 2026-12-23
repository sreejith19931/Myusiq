package com.music.myusiq

import com.music.myusiq.data.platform.ExtraTagCacheCodec
import com.music.myusiq.data.platform.ExtraTagFields
import com.music.myusiq.data.platform.ExtraTagStore
import com.music.myusiq.utils.TagValues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class RichTagsTest {

    @Test
    fun `tag numbers parse plain, slash and junk forms`() {
        assertEquals(3, TagValues.parseNumber("3/12"))
        assertEquals(3, TagValues.parseNumber("03"))
        assertEquals(0, TagValues.parseNumber(""))
        assertEquals(0, TagValues.parseNumber(null))
        assertEquals(0, TagValues.parseNumber("abc"))
        assertEquals(0, TagValues.parseNumber("-2"))
        assertEquals(2, TagValues.parseNumber("2 / 14"))
    }

    @Test
    fun `multi values split, join and remove the primary`() {
        assertEquals(listOf("Rock", "Pop | Jazz"), TagValues.splitMulti("Rock; Pop | Jazz"))
        assertEquals(listOf("Rock"), TagValues.splitMulti("Rock; ROCK"))
        assertEquals("Rock; Pop", TagValues.joinMulti(listOf(" Rock ", "Pop", "rock", "")))
        assertEquals("Guest; Other", TagValues.extras(listOf("Main", "Guest", "main", "Other"), "Main"))
        assertEquals(listOf("Main", "Guest", "Other"), TagValues.allValues("Main", "Guest; Main; Other"))
        // A literal ";" or "|" inside one name survives a join + split round trip.
        val literal = listOf("AC/DC; Live", "Rock | Roll", "Back\\Slash")
        assertEquals(literal, TagValues.splitMulti(TagValues.joinMulti(literal)))
        assertEquals(listOf("A; B", "C"), TagValues.splitMulti(TagValues.joinMulti(listOf("A; B", "C"))))
    }

    @Test
    fun `tag cache codec round trips odd characters`() {
        val entries = linkedMapOf(
            "/Music/a\tb|c.mp3|100|5" to ExtraTagFields("AA", "Composer", 3, 2, "Guest; Other", "Rock"),
            "/Music/café.mp3|0|0" to ExtraTagFields(),
        )
        val decoded = ExtraTagCacheCodec.decode(ExtraTagCacheCodec.encode(entries))
        assertEquals(entries, decoded)
    }

    @Test
    fun `extra tag store is bounded and reloads from disk`() {
        val dir = Files.createTempDirectory("tagstore").toFile()
        val file = File(dir, "cache.txt")
        try {
            val store = ExtraTagStore(file, maxEntries = 2)
            store.put("a", ExtraTagFields(albumArtist = "AA"))
            store.put("b", ExtraTagFields(composer = "BB", trackNumber = 4))
            store.put("c", ExtraTagFields(discNumber = 2))
            store.save()
            assertNull(store.get("a"))
            val reloaded = ExtraTagStore(file, maxEntries = 2)
            assertEquals(ExtraTagFields(composer = "BB", trackNumber = 4), reloaded.get("b"))
            assertEquals(ExtraTagFields(discNumber = 2), reloaded.get("c"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `contract - rich tag scanning, editing, UI and backup wiring is present`() {
        val scanner = read("app/src/main/java/com/music/myusiq/data/platform/AndroidMusicScanner.kt")
        assertTrue(scanner.contains("readStoreExtras"))
        assertTrue(scanner.contains("ExtraTagReader.readCached"))
        assertTrue(scanner.contains("METADATA_KEY_ALBUMARTIST"))
        assertTrue(scanner.contains("METADATA_KEY_CD_TRACK_NUMBER"))
        assertTrue(scanner.contains("extraTagStore?.save()"))

        val fallback = read("app/src/main/java/com/music/myusiq/data/platform/ExtraTagFallback.kt")
        assertTrue(fallback.contains("FieldKey.ALBUM_ARTIST"))
        assertTrue(fallback.contains("FieldKey.COMPOSER"))
        assertTrue(fallback.contains("FieldKey.DISC_NO"))
        assertTrue(fallback.contains("class ExtraTagStore"))

        val editor = read("app/src/main/java/com/music/myusiq/utils/FileTagEditor.kt")
        assertTrue(editor.contains("val albumArtist: String? = null"))
        assertTrue(editor.contains("val trackNumber: Int? = null"))
        assertTrue(editor.contains("FieldKey.ALBUM_ARTIST"))
        assertTrue(editor.contains("writeMulti"))
        assertTrue(editor.contains("sameNumber(FieldKey.TRACK"))

        val layout = read("app/src/main/res/layout/dialog_edit_tags.xml")
        listOf(
            "etAlbumArtist", "etComposer", "etTrackNumber",
            "etDiscNumber", "etExtraArtists", "etExtraGenres",
        ).forEach { assertTrue("missing $it", layout.contains("@+id/$it")) }

        val sheet = read("app/src/main/java/com/music/myusiq/ui/components/TrackInfoBottomSheet.kt")
        assertTrue(sheet.contains("R.id.etAlbumArtist"))
        assertTrue(sheet.contains("albumArtist = newAlbumArtist"))
        assertTrue(sheet.contains("field_album_artist"))
        assertTrue(sheet.contains("field_composer"))

        val update = read("app/src/main/java/com/music/myusiq/ui/viewmodels/MetadataUpdateUseCase.kt")
        assertTrue(update.contains("albumArtist = data.albumArtist"))
        assertTrue(update.contains("private fun overrideFrom"))

        val backup = read("app/src/main/java/com/music/myusiq/utils/backup/BackupPayload.kt")
        assertTrue(backup.contains("var albumArtist: String? = null"))
        assertTrue(backup.contains("var composer: String? = null"))
    }

    private fun read(path: String) =
        (if (File(path).exists()) File(path) else File("../$path")).readText()
}
