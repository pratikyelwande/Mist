package com.lastwave.app.playback

import android.content.Context
import com.lastwave.app.data.autoeq.AutoEqController
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import javax.inject.Singleton

/** Kept for old backup reads. New writes belong to the active sound profile. */
internal val Context.loudnessDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "loudness_prefs",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

@kotlinx.serialization.Serializable
data class LoudnessSettings(
    val mode: LoudnessMode = LoudnessMode.OFF,
    val preampDb: Float = 0f,
)

internal suspend fun Context.legacyLoudness(): LoudnessSettings {
    val prefs = loudnessDataStore.data.first()
    return LoudnessSettings(
        LoudnessMode.fromId(prefs[stringPreferencesKey("lw_loudness_mode")]),
        sanitizePreamp(prefs[floatPreferencesKey("lw_loudness_preamp_db")]),
    )
}

private fun sanitizePreamp(value: Float?) =
    value?.takeIf { it.isFinite() }?.coerceIn(-LOUDNESS_PREAMP_MAX_DB, LOUDNESS_PREAMP_MAX_DB) ?: 0f

@Singleton
class LoudnessPrefs @Inject constructor(
    private val controller: AutoEqController,
    applicationScope: CoroutineScope,
) {
    val settings: StateFlow<LoudnessSettings> = controller.studio.filterNotNull().map { it.profile.loudness }
        .stateIn(applicationScope, SharingStarted.Eagerly, LoudnessSettings())

    fun setMode(mode: LoudnessMode) = edit { it.copy(mode = mode) }
    fun setPreampDb(preampDb: Float) = edit { it.copy(preampDb = sanitizePreamp(preampDb)) }

    private fun edit(transform: (LoudnessSettings) -> LoudnessSettings) {
        val id = controller.studio.value?.profile?.id ?: return
        controller.edit(id) { it.copy(loudness = transform(it.loudness)) }
    }
}
