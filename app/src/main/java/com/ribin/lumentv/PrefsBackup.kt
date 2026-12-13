package com.ribin.lumentv

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * A second copy of a settings DataStore, so an unreadable settings file (seen on the stick:
 * zero-filled after a power cut / reboot during a write) is restored instead of being reset
 * to empty, which used to lose the hidden apps, the dock order and the rest.
 *
 * Written after every settings change with [AtomicFile] (fsync, then rename), and read only by
 * the stores' corruption handlers. App-private like the DataStore files themselves.
 */
internal object PrefsBackup {
    private const val TAG = "LumenTV"

    /** Set from [LumenApp.attachBaseContext]: corruption handlers get no Context of their own. */
    @Volatile private var app: Context? = null

    fun init(context: Context) { app = context }

    private fun file(ctx: Context, name: String) = AtomicFile(File(ctx.filesDir, "$name.backup.json"))

    fun exists(ctx: Context, name: String) = file(ctx, name).baseFile.exists()

    // One lock per backup: two settings changes in quick succession would otherwise write the
    // same AtomicFile at once (interleaved / corrupt) or finish out of order (older one wins).
    private val locks = java.util.concurrent.ConcurrentHashMap<String, Mutex>()

    private fun lock(name: String) = locks.getOrPut(name) { Mutex() }

    /**
     * Mirror the store's contents, read through [current] under this backup's lock, so the
     * latest state always wins whatever order concurrent edits finish in. An empty set is never
     * written: it would wipe the copy a reset needs.
     */
    suspend fun write(ctx: Context, name: String, current: suspend () -> Preferences) = withContext(Dispatchers.IO) {
        lock(name).withLock { writeLocked(ctx, name, current()) }
    }

    /** First start of a version with backups: copy the current contents once (same lock as [write]). */
    suspend fun ensure(ctx: Context, name: String, current: suspend () -> Preferences) = withContext(Dispatchers.IO) {
        lock(name).withLock { if (!exists(ctx, name)) writeLocked(ctx, name, current()) }
    }

    private fun writeLocked(ctx: Context, name: String, prefs: Preferences) {
        val map = prefs.asMap()
        if (map.isEmpty()) return
        val json = JSONObject()
        for ((key, value) in map) {
            val entry = when (value) {
                is Boolean -> JSONObject().put("t", "b").put("v", value)
                is Int -> JSONObject().put("t", "i").put("v", value)
                is Long -> JSONObject().put("t", "l").put("v", value)
                is Float -> JSONObject().put("t", "f").put("v", value.toDouble())
                is Double -> JSONObject().put("t", "d").put("v", value)
                is String -> JSONObject().put("t", "s").put("v", value)
                is Set<*> -> JSONObject().put("t", "ss").put("v", JSONArray(value.map { it.toString() }))
                else -> continue
            }
            json.put(key.name, entry)
        }
        val f = file(ctx, name)
        val out = runCatching { f.startWrite() }.getOrNull() ?: return
        runCatching {
            out.write(json.toString().toByteArray(Charsets.UTF_8))
            f.finishWrite(out)
        }.onFailure { f.failWrite(out); Log.w(TAG, "$name backup not written", it) }
    }

    /** For a corruption handler: the last backup of [name], or empty prefs if there is none. */
    fun restore(name: String, cause: Throwable): Preferences {
        val ctx = app
        val restored = ctx?.let { c ->
            runCatching {
                val json = JSONObject(String(file(c, name).readFully(), Charsets.UTF_8))
                val prefs = mutablePreferencesOf()
                for (k in json.keys()) {
                    val e = json.getJSONObject(k)
                    when (e.getString("t")) {
                        "b" -> prefs[booleanPreferencesKey(k)] = e.getBoolean("v")
                        "i" -> prefs[intPreferencesKey(k)] = e.getInt("v")
                        "l" -> prefs[longPreferencesKey(k)] = e.getLong("v")
                        "f" -> prefs[floatPreferencesKey(k)] = e.getDouble("v").toFloat()
                        "d" -> prefs[doublePreferencesKey(k)] = e.getDouble("v")
                        "s" -> prefs[stringPreferencesKey(k)] = e.getString("v")
                        "ss" -> prefs[stringSetPreferencesKey(k)] = e.getJSONArray("v").let { a -> (0 until a.length()).mapTo(HashSet()) { a.getString(it) } }
                    }
                }
                prefs.toPreferences()
            }.getOrNull()
        }
        if (restored != null) Log.e(TAG, "$name was unreadable; restored from its backup", cause)
        else Log.e(TAG, "$name was unreadable and has no usable backup; reset", cause)
        return restored ?: emptyPreferences()
    }
}
