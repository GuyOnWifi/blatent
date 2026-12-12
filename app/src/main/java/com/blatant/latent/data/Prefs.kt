package com.blatant.latent.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.prefsStore by preferencesDataStore(name = "latent_prefs")

/**
 * The small durable choices: camera on or off, whether the screen dims,
 * which apps get blocked while you record, your tags, your default privacy.
 * DataStore-backed; every screen reads flows, setters suspend.
 */
object Prefs {

    private lateinit var store: DataStore<androidx.datastore.preferences.core.Preferences>

    fun init(context: Context) {
        store = context.prefsStore
    }

    private val CAMERA_ON = booleanPreferencesKey("camera_on")
    private val AUTO_DIM = booleanPreferencesKey("auto_dim")
    private val NOTIFICATIONS = booleanPreferencesKey("notifications_on")
    private val SPEED = stringPreferencesKey("speed")
    private val DEFAULT_PRIVACY = stringPreferencesKey("default_privacy")
    private val BLOCKED_APPS = stringPreferencesKey("blocked_apps")
    private val TAGS = stringPreferencesKey("tags")
    private val TAG_EMOJI = stringPreferencesKey("tag_emoji")

    val cameraOn: Flow<Boolean> get() = store.data.map { it[CAMERA_ON] ?: true }
    val autoDim: Flow<Boolean> get() = store.data.map { it[AUTO_DIM] ?: true }
    val notificationsOn: Flow<Boolean> get() = store.data.map { it[NOTIFICATIONS] ?: true }
    val speed: Flow<Float> get() = store.data.map { it[SPEED]?.toFloatOrNull() ?: 1f }
    val defaultPrivacy: Flow<Privacy> get() =
        store.data.map { Privacy.fromWire(it[DEFAULT_PRIVACY]) }
    val blockedApps: Flow<Set<String>> get() =
        store.data.map {
            it[BLOCKED_APPS]?.split(",")?.filter(String::isNotBlank)?.toSet() ?: emptySet()
        }

    val tags: Flow<List<String>> get() =
        store.data.map {
            it[TAGS]?.split(",")?.filter(String::isNotBlank)
                ?: listOf("Building Latent", "Locked in", "Reading", "Studying", "Practice")
        }

    suspend fun setCameraOn(on: Boolean) = store.edit { it[CAMERA_ON] = on }
    suspend fun setAutoDim(on: Boolean) = store.edit { it[AUTO_DIM] = on }
    suspend fun setNotificationsOn(on: Boolean) = store.edit { it[NOTIFICATIONS] = on }
    suspend fun setSpeed(speed: Float) = store.edit { it[SPEED] = speed.toString() }
    suspend fun setDefaultPrivacy(privacy: Privacy) = store.edit { it[DEFAULT_PRIVACY] = privacy.wire }
    suspend fun setBlockedApps(apps: Set<String>) = store.edit { it[BLOCKED_APPS] = apps.joinToString(",") }
    suspend fun setTags(tags: List<String>) = store.edit { it[TAGS] = tags.joinToString(",") }

    /**
     * Optional emoji per tag, kept beside the tag list (not inside the tag
     * string) so session tags and stats grouping never change. One
     * "tag<TAB>emoji" pair per line.
     */
    val tagEmoji: Flow<Map<String, String>> get() =
        store.data.map { prefs ->
            prefs[TAG_EMOJI].orEmpty().lineSequence()
                .mapNotNull { line -> line.split('\t').takeIf { it.size == 2 && it[1].isNotBlank() }?.let { it[0] to it[1] } }
                .toMap()
        }

    suspend fun setTagEmoji(map: Map<String, String>) = store.edit { prefs ->
        prefs[TAG_EMOJI] = map.entries.joinToString("\n") { "${it.key}\t${it.value}" }
    }
}