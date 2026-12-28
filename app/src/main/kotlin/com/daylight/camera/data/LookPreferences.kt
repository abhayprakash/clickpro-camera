package com.daylight.camera.data

import android.content.Context
import com.daylight.colorengine.Look

/**
 * Persistence abstraction for the user's selected Daylight Look across sessions.
 */
interface LookStore {
    fun load(): Look
    fun save(look: Look)
}

/**
 * SharedPreferences-backed persistence for the active Look (`True Bright` default).
 */
class SharedPreferencesLookStore(context: Context) : LookStore {

    private val prefs = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE,
    )

    override fun load(): Look {
        val raw = prefs.getString(KEY_SELECTED_LOOK, null)
        return LookStorageCodec.decode(raw)
    }

    override fun save(look: Look) {
        prefs.edit().putString(KEY_SELECTED_LOOK, LookStorageCodec.encode(look)).apply()
    }

    companion object {
        private const val PREFS_NAME = "daylight_camera_prefs"
        private const val KEY_SELECTED_LOOK = "selected_look"
    }
}

/**
 * Pure JVM codec mapping [Look] values to/from stable storage strings with safe fallback.
 */
object LookStorageCodec {
    fun encode(look: Look): String = look.name

    fun decode(raw: String?): Look {
        if (raw.isNullOrBlank()) return Look.TRUE_BRIGHT
        return Look.entries.firstOrNull { it.name == raw } ?: Look.TRUE_BRIGHT
    }
}

/**
 * In-memory [LookStore] for deterministic JVM unit testing.
 */
class InMemoryLookStore(initial: Look = Look.TRUE_BRIGHT) : LookStore {
    private var stored: String = LookStorageCodec.encode(initial)

    override fun load(): Look = LookStorageCodec.decode(stored)

    override fun save(look: Look) {
        stored = LookStorageCodec.encode(look)
    }
}
