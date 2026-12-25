package com.mygymapp.data.sync

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncConfigMigrationTest {

    private val config = mapOf<String, Any?>("serverUrl" to "https://gym.example", "bearerToken" to "t", "enabled" to true)

    @Test
    fun `copies url, token and toggle`() {
        val to = FakePrefs()
        assertTrue(copySyncConfig(FakePrefs(config), to))
        assertEquals(config + ("tarballManifestSha" to ""), to.all)
    }

    @Test
    fun `a failed write is reported so the plaintext copy is kept`() {
        assertFalse(copySyncConfig(FakePrefs(config), FakePrefs(commitResult = false)))
    }

    @Test
    fun `an unreadable store is replaced only when url and token are both known`() {
        assertTrue(FakePrefs(config).hasServerConfig())
        assertFalse(FakePrefs(config - "bearerToken").hasServerConfig())
        assertFalse(FakePrefs(config + ("serverUrl" to " ")).hasServerConfig())
        assertFalse(FakePrefs().hasServerConfig())
    }

    private class FakePrefs(
        initial: Map<String, Any?> = emptyMap(),
        private val commitResult: Boolean = true,
    ) : SharedPreferences {
        private val values = initial.toMutableMap()

        override fun getAll(): MutableMap<String, *> = values
        override fun getString(key: String, defValue: String?) = values[key] as String? ?: defValue
        override fun getBoolean(key: String, defValue: Boolean) = values[key] as Boolean? ?: defValue
        override fun contains(key: String) = key in values
        override fun getStringSet(key: String, defValues: MutableSet<String>?) = error("unused")
        override fun getInt(key: String, defValue: Int) = error("unused")
        override fun getLong(key: String, defValue: Long) = error("unused")
        override fun getFloat(key: String, defValue: Float) = error("unused")
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun edit() = object : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            override fun putString(key: String, value: String?) = apply { pending[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
            override fun putStringSet(key: String, values: MutableSet<String>?) = error("unused")
            override fun putInt(key: String, value: Int) = error("unused")
            override fun putLong(key: String, value: Long) = error("unused")
            override fun putFloat(key: String, value: Float) = error("unused")
            override fun remove(key: String) = error("unused")
            override fun clear() = error("unused")
            override fun apply() { commit() }
            override fun commit(): Boolean {
                if (commitResult) values.putAll(pending)
                return commitResult
            }
        }
    }
}
