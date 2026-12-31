package com.lastwave.app.data.rediscover

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.lastwave.app.data.local.readSafely
import com.lastwave.app.data.local.recoverPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

data class RediscoverSettings(
    val enabled: Boolean = true,
    val window: RediscoverWindow = RediscoverWindow.DAYS_30,
    val includeLocalHistory: Boolean = true,
    val snoozes: Map<String, Long> = emptyMap(),
    val localFeedback: Map<String, String> = emptyMap(),
    val cachedSnapshot: RediscoverSnapshot? = null,
)

@Singleton
class RediscoverPreferences @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    private val json = Json { ignoreUnknownKeys = true }

    private object Keys {
        val ENABLED = booleanPreferencesKey("lw_rediscover_enabled")
        val WINDOW_DAYS = intPreferencesKey("lw_rediscover_window_days")
        val INCLUDE_LOCAL = booleanPreferencesKey("lw_rediscover_include_local")
        val SNOOZES = stringPreferencesKey("lw_rediscover_snoozes")
        val FEEDBACK = stringPreferencesKey("lw_rediscover_feedback")
        val CACHE = stringPreferencesKey("lw_rediscover_cache")
    }

    val settings: Flow<RediscoverSettings> = dataStore.data
        .recoverPreferences("RediscoverPreferences")
        .map { p ->
            val rawSnoozes = p.readSafely(Keys.SNOOZES).orEmpty()
            val rawFeedback = p.readSafely(Keys.FEEDBACK).orEmpty()
            val rawCache = p.readSafely(Keys.CACHE).orEmpty()
            RediscoverSettings(
                enabled = p.readSafely(Keys.ENABLED) ?: true,
                window = RediscoverWindow.fromDays(p.readSafely(Keys.WINDOW_DAYS)),
                includeLocalHistory = p.readSafely(Keys.INCLUDE_LOCAL) ?: true,
                snoozes = if (rawSnoozes.isBlank()) emptyMap()
                else runCatching { json.decodeFromString<Map<String, Long>>(rawSnoozes) }.getOrDefault(emptyMap()),
                localFeedback = if (rawFeedback.isBlank()) emptyMap()
                else runCatching { json.decodeFromString<Map<String, String>>(rawFeedback) }.getOrDefault(emptyMap()),
                cachedSnapshot = if (rawCache.isBlank()) null
                else runCatching { json.decodeFromString<RediscoverSnapshot>(rawCache) }.getOrNull(),
            )
        }

    suspend fun setEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.ENABLED] = enabled }
    }

    suspend fun setWindow(window: RediscoverWindow) {
        dataStore.edit { it[Keys.WINDOW_DAYS] = window.days }
    }

    suspend fun setIncludeLocalHistory(include: Boolean) {
        dataStore.edit { it[Keys.INCLUDE_LOCAL] = include }
    }

    suspend fun snooze(trackKey: String, expiresAtMillis: Long, nowMillis: Long = System.currentTimeMillis()) {
        dataStore.edit { prefs ->
            val existing = prefs[Keys.SNOOZES]?.takeIf(String::isNotBlank)?.let {
                runCatching { json.decodeFromString<Map<String, Long>>(it) }.getOrDefault(emptyMap())
            }.orEmpty()
            val pruned = existing.filterValues { it > nowMillis } + (trackKey to expiresAtMillis)
            prefs[Keys.SNOOZES] = json.encodeToString(pruned)
            recordFeedbackLocked(prefs, trackKey, "snoozed:$nowMillis")
        }
    }

    suspend fun recordFeedback(trackKey: String, action: String, nowMillis: Long = System.currentTimeMillis()) {
        dataStore.edit { prefs -> recordFeedbackLocked(prefs, trackKey, "$action:$nowMillis") }
    }

    private fun recordFeedbackLocked(
        prefs: androidx.datastore.preferences.core.MutablePreferences,
        trackKey: String,
        entry: String,
    ) {
        val existing = prefs[Keys.FEEDBACK]?.takeIf(String::isNotBlank)?.let {
            runCatching { json.decodeFromString<Map<String, String>>(it) }.getOrDefault(emptyMap())
        }.orEmpty()
        // Keep bounded local feedback history without accumulating unbounded keys.
        val updated = (existing + (trackKey to entry)).entries.toList().takeLast(MAX_FEEDBACK_ENTRIES)
            .associate { it.key to it.value }
        prefs[Keys.FEEDBACK] = json.encodeToString(updated)
    }

    suspend fun saveCache(snapshot: RediscoverSnapshot) {
        dataStore.edit { it[Keys.CACHE] = json.encodeToString(snapshot) }
    }

    suspend fun clearCache() {
        dataStore.edit { it.remove(Keys.CACHE) }
    }

    private companion object {
        const val MAX_FEEDBACK_ENTRIES = 500
    }
}
