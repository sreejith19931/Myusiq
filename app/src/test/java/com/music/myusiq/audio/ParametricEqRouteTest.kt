package com.music.myusiq.audio

import android.content.Context
import android.content.SharedPreferences
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.Runs
import io.mockk.unmockkAll
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Parametric EQ profiles per audio route: the old single profile is copied to
 * all three routes once, then each route keeps its own values.
 */
class ParametricEqRouteTest {

    private class FakePrefs {
        val values = mutableMapOf<String, Any?>()
        val prefs: SharedPreferences = mockk()
        private val editor: SharedPreferences.Editor = mockk()

        init {
            every { prefs.getBoolean(any(), any()) } answers {
                values[firstArg<String>()] as? Boolean ?: secondArg<Boolean>()
            }
            every { prefs.getString(any(), any()) } answers {
                values[firstArg<String>()] as? String
            }
            every { prefs.getLong(any(), any()) } answers {
                values[firstArg<String>()] as? Long ?: secondArg<Long>()
            }
            every { prefs.edit() } returns editor
            every { editor.putBoolean(any(), any()) } answers {
                values[firstArg<String>()] = secondArg<Boolean>()
                editor
            }
            every { editor.putString(any(), any()) } answers {
                values[firstArg<String>()] = secondArg<String?>()
                editor
            }
            every { editor.putLong(any(), any()) } answers {
                values[firstArg<String>()] = secondArg<Long>()
                editor
            }
            every { editor.apply() } just Runs
        }

        fun context(): Context {
            val ctx = mockk<Context>()
            every { ctx.applicationContext } returns ctx
            every { ctx.getSharedPreferences("app_prefs", Context.MODE_PRIVATE) } returns prefs
            return ctx
        }
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `the old single profile is copied to all three routes once`() {
        val fake = FakePrefs()
        val legacyBands = """[{"f":60.0,"g":3.0,"q":1.4}]"""
        fake.values["peq_enabled"] = true
        fake.values["peq_preamp_db"] = (-3.0).toRawBits()
        fake.values["peq_bands_json"] = legacyBands
        val ctx = fake.context()

        ParametricEqStore.attach(ctx)
        ParametricEqStore.load(ctx)

        for (route in 0 until ParametricEqStore.ROUTE_COUNT) {
            assertEquals(true, fake.values[ParametricEqStore.routeKey(route, "enabled")])
            assertEquals((-3.0).toRawBits(), fake.values[ParametricEqStore.routeKey(route, "preamp_db")])
            assertEquals(legacyBands, fake.values[ParametricEqStore.routeKey(route, "bands_json")])
        }
        assertEquals(true, fake.values[ParametricEqStore.KEY_MIGRATED])

        // Every route starts with the old values.
        for (route in 0..2) {
            ParametricEqStore.selectRoute(ctx, route)
            assertTrue("route $route should keep the old enabled flag", ParametricEqStore.enabled)
            assertEquals(-3.0, ParametricEqStore.preampDb, 0.0001)
            assertTrue(ParametricEqStore.configVersion > 0)
        }
    }

    @Test
    fun `each route keeps its own enable and preamp values`() {
        val fake = FakePrefs()
        fake.values["peq_enabled"] = true
        fake.values["peq_preamp_db"] = (-3.0).toRawBits()
        val ctx = fake.context()
        ParametricEqStore.attach(ctx)
        ParametricEqStore.load(ctx)

        ParametricEqStore.selectRoute(ctx, 0)
        ParametricEqStore.setEnabled(ctx, false)
        ParametricEqStore.setPreamp(ctx, -1.5)

        ParametricEqStore.selectRoute(ctx, 1)
        assertTrue("wired keeps the old enabled flag", ParametricEqStore.enabled)
        assertEquals(-3.0, ParametricEqStore.preampDb, 0.0001)

        ParametricEqStore.selectRoute(ctx, 2)
        ParametricEqStore.setEnabled(ctx, true)
        ParametricEqStore.setPreamp(ctx, 4.0)

        ParametricEqStore.selectRoute(ctx, 0)
        assertFalse("speaker edit must not leak", ParametricEqStore.enabled)
        assertEquals(-1.5, ParametricEqStore.preampDb, 0.0001)

        ParametricEqStore.selectRoute(ctx, 1)
        assertTrue(ParametricEqStore.enabled)
        assertEquals(-3.0, ParametricEqStore.preampDb, 0.0001)

        ParametricEqStore.selectRoute(ctx, 2)
        assertTrue(ParametricEqStore.enabled)
        assertEquals(4.0, ParametricEqStore.preampDb, 0.0001)
    }

    @Test
    fun `a fresh install starts neutral on every route`() {
        val fake = FakePrefs()
        val ctx = fake.context()
        ParametricEqStore.attach(ctx)
        ParametricEqStore.load(ctx)
        for (route in 0..2) {
            ParametricEqStore.selectRoute(ctx, route)
            assertFalse(ParametricEqStore.enabled)
            assertEquals(0.0, ParametricEqStore.preampDb, 0.0001)
            assertTrue(ParametricEqStore.bands.isEmpty())
        }
        assertNull(fake.values[ParametricEqStore.routeKey(1, "bands_json")])
        assertEquals(true, fake.values[ParametricEqStore.KEY_MIGRATED])
    }

    @Test
    fun `route keys alone load without the old keys`() {
        val fake = FakePrefs()
        fake.values[ParametricEqStore.KEY_MIGRATED] = true
        fake.values[ParametricEqStore.routeKey(2, "enabled")] = true
        fake.values[ParametricEqStore.routeKey(2, "preamp_db")] = 2.5.toRawBits()
        val ctx = fake.context()
        ParametricEqStore.attach(ctx)

        ParametricEqStore.selectRoute(ctx, 2)
        assertTrue(ParametricEqStore.enabled)
        assertEquals(2.5, ParametricEqStore.preampDb, 0.0001)

        ParametricEqStore.selectRoute(ctx, 0)
        assertFalse(ParametricEqStore.enabled)
        assertEquals(0.0, ParametricEqStore.preampDb, 0.0001)
    }

    @Test
    fun `unknown route numbers clamp to a real profile`() {
        assertEquals(0, ParametricEqStore.sanitizeRoute(-4))
        assertEquals(0, ParametricEqStore.sanitizeRoute(0))
        assertEquals(2, ParametricEqStore.sanitizeRoute(2))
        assertEquals(2, ParametricEqStore.sanitizeRoute(99))
        assertEquals("peq_route_2_enabled", ParametricEqStore.routeKey(7, "enabled"))

        val fake = FakePrefs()
        val ctx = fake.context()
        ParametricEqStore.attach(ctx)
        ParametricEqStore.selectRoute(ctx, 99)
        assertEquals(2, ParametricEqStore.activeRoute)
    }

    @Test
    fun `the wiring switches the store with the route and backs up the EQ file`() {
        val manager = source("app/src/main/java/com/music/myusiq/service/EqualizerManager.kt")
        assertTrue(manager.contains("ParametricEqStore.selectRoute(context.applicationContext, profileIndex)"))
        assertTrue(manager.contains("ParametricEqStore.selectRoute(context.applicationContext, detectedProfile)"))
        val fragment = source("app/src/main/java/com/music/myusiq/ui/EqualizerFragment.kt")
        assertTrue(fragment.contains("refreshPeqUi()"))
        val service = source("app/src/main/java/com/music/myusiq/service/PlaybackService.kt")
        assertTrue(service.contains("com.music.myusiq.audio.ParametricEqStore.load(this)"))
        val backup = source("app/src/main/java/com/music/myusiq/utils/BackupManager.kt")
        assertTrue(backup.contains("PREFS_EQ = \"music_player_equalizer_settings\""))
        assertTrue(backup.contains("BackupPrefPolicy.exportableEq(readPrefs(context, PREFS_EQ))"))
        assertTrue(backup.contains("BackupPrefPolicy.restoreableEq(payload.eqPrefs.orEmpty())"))
    }

    private fun source(path: String): String {
        val f = if (File(path).exists()) File(path) else File(path.removePrefix("app/"))
        return f.readText()
    }
}
