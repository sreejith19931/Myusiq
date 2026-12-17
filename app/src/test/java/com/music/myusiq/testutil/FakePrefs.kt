package com.music.myusiq.testutil

import android.content.Context
import android.content.SharedPreferences
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk

/** A map-backed SharedPreferences for unit tests, with one store per file name. */
class FakePrefsStore {
    val values = mutableMapOf<String, Any?>()
    val prefs: SharedPreferences = mockk()
    private val editor: SharedPreferences.Editor = mockk()

    init {
        every { prefs.getBoolean(any(), any()) } answers {
            values[firstArg<String>()] as? Boolean ?: secondArg<Boolean>()
        }
        every { prefs.getString(any(), any()) } answers {
            values[firstArg<String>()] as? String ?: secondArg<String?>()
        }
        every { prefs.getFloat(any(), any()) } answers {
            val stored = values[firstArg<String>()]
            when (stored) {
                null -> secondArg<Float>()
                is Float -> stored
                else -> throw ClassCastException("${firstArg<String>()} is not a Float")
            }
        }
        every { prefs.getInt(any(), any()) } answers {
            values[firstArg<String>()] as? Int ?: secondArg<Int>()
        }
        every { prefs.getLong(any(), any()) } answers {
            values[firstArg<String>()] as? Long ?: secondArg<Long>()
        }
        every { prefs.getStringSet(any(), any()) } answers {
            @Suppress("UNCHECKED_CAST")
            (values[firstArg<String>()] as? Set<String>) ?: secondArg<Set<String>?>()
        }
        every { prefs.contains(any()) } answers { values.containsKey(firstArg<String>()) }
        every { prefs.edit() } returns editor
        every { editor.putBoolean(any(), any()) } answers {
            values[firstArg<String>()] = secondArg<Boolean>()
            editor
        }
        every { editor.putString(any(), any()) } answers {
            values[firstArg<String>()] = secondArg<String?>()
            editor
        }
        every { editor.putFloat(any(), any()) } answers {
            values[firstArg<String>()] = secondArg<Float>()
            editor
        }
        every { editor.putInt(any(), any()) } answers {
            values[firstArg<String>()] = secondArg<Int>()
            editor
        }
        every { editor.putLong(any(), any()) } answers {
            values[firstArg<String>()] = secondArg<Long>()
            editor
        }
        every { editor.putStringSet(any(), any()) } answers {
            @Suppress("UNCHECKED_CAST")
            values[firstArg<String>()] = secondArg<Set<String>?>()?.toSet()
            editor
        }
        every { editor.remove(any()) } answers {
            values.remove(firstArg<String>())
            editor
        }
        every { editor.clear() } answers {
            values.clear()
            editor
        }
        every { editor.apply() } just Runs
        every { editor.commit() } returns true
    }
}

class FakePrefsContext {
    private val stores = mutableMapOf<String, FakePrefsStore>()
    val context: Context = mockk()

    init {
        every { context.applicationContext } returns context
        every { context.getSharedPreferences(any(), any()) } answers {
            stores.getOrPut(firstArg<String>()) { FakePrefsStore() }.prefs
        }
    }

    fun store(name: String = "app_prefs"): FakePrefsStore =
        stores.getOrPut(name) { FakePrefsStore() }
}
