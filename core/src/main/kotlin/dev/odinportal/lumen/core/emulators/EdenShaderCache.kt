package dev.odinportal.lumen.core.emulators

import dev.odinportal.lumen.core.retro.EmulatorFiles
import dev.odinportal.lumen.core.retro.EmulatorProfile
import org.json.JSONException
import org.json.JSONObject

/**
 * LumenDo: Eden's shader cache of a game that crashed while loading it, deleted so the game starts again (user,
 * 2026-12-30). Which game it was, Eden says itself: `cache/launched.json` has each title ID with the time it last started.
 */
class EdenShaderCache(private val files: EmulatorFiles, private val clear: suspend (packageName: String, titleId: Long) -> Boolean) {
    /** Deletes the cache of the game [packageName] started since [launchedAtMillis]; true when there was one to delete. */
    suspend fun repair(packageName: String, launchedAtMillis: Long): Boolean {
        val launched = files.read(listOf("${EmulatorProfile.appFolder(packageName)}/cache/launched.json"))?.firstOrNull() ?: return false
        return clear(packageName, lastStarted(launched.decodeToString(), launchedAtMillis) ?: return false)
    }

    internal companion object {
        /** The title ID started last, if it was since [sinceMillis] (Eden's times are whole seconds). */
        fun lastStarted(json: String, sinceMillis: Long): Long? {
            val games = try {
                JSONObject(json)
            } catch (_: JSONException) {
                return null
            }
            return games.keys().asSequence()
                .mapNotNull { key ->
                    val titleId = key.takeIf { it.length == 16 }?.toLongOrNull(16)?.takeIf { it > 0 } ?: return@mapNotNull null
                    // an older Eden wrote the time alone
                    titleId to (games.optJSONObject(key)?.optLong("timestamp") ?: games.optLong(key))
                }
                .maxByOrNull { it.second }
                ?.takeIf { it.second >= sinceMillis / 1000 }
                ?.first
        }
    }
}
