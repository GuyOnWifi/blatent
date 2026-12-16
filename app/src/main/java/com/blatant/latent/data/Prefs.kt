package com.blatant.latent.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.DayOfWeek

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
    private val DIM_DELAY = intPreferencesKey("dim_delay_sec")
    private val DIM_NOTICE_SESSION = stringPreferencesKey("dim_notice_session")
    private val DIM_VIDEO = stringPreferencesKey("dim_video_brightness")
    private val DIM_CLOCK = stringPreferencesKey("dim_clock_brightness")
    private val ALARM_MODE = stringPreferencesKey("alarm_mode")
    private val NOTIF_CATEGORIES = stringPreferencesKey("notif_categories_off")
    private val NOTIF_PROMPT_ASKED = booleanPreferencesKey("notif_prompt_asked")
    private val LIVE_ALERTS_OFF = stringPreferencesKey("live_alerts_off")
    private val DISMISSED_SUGGESTIONS = stringPreferencesKey("dismissed_friend_suggestions")
    private val NOTIFICATIONS = booleanPreferencesKey("notifications_on")
    private val SPEED = stringPreferencesKey("speed")
    private val CLOCK_STYLE = stringPreferencesKey("clock_style")
    private val DEFAULT_PRIVACY = stringPreferencesKey("default_privacy")
    private val BLOCKED_APPS = stringPreferencesKey("blocked_apps")
    private val TAGS = stringPreferencesKey("tags")
    private val TAG_EMOJI = stringPreferencesKey("tag_emoji")
    private val TAG_PARENT = stringPreferencesKey("tag_parent")
    private val TAG_ARCHIVED = stringPreferencesKey("tag_archived")
    private val TAG_NO_ALL_TIME = stringPreferencesKey("tag_no_all_time")
    private val DELETED_SESSIONS = stringPreferencesKey("deleted_sessions")
    private val LAST_OPENED = longPreferencesKey("last_opened_sec")
    private val SURVEY_SHOWN_FOR = longPreferencesKey("survey_shown_for_sec")
    private val INVITES_SENT = intPreferencesKey("invites_sent")
    private val WELCOME_SEEN = booleanPreferencesKey("welcome_seen")
    private val USAGE_SHARING = booleanPreferencesKey("usage_sharing")
    private val CONTACTS_DISCOVERABLE = booleanPreferencesKey("contacts_discoverable")
    private val SYNC_OVER_CELLULAR = booleanPreferencesKey("sync_over_cellular")
    private val HAPTICS = booleanPreferencesKey("haptics")
    private val NUDGE_REVEALS = booleanPreferencesKey("nudge_reveals")
    private val STREAK_WEEK_START = stringPreferencesKey("streak_week_start")
    private val STREAK_WEEK_START_CHANGED = longPreferencesKey("streak_week_start_changed_at")
    private val BLOCKED_ACCOUNTS = stringPreferencesKey("blocked_accounts")
    /** Server tag colours (tag_styles_v3 / work_types.color) cached per owner; see TagColors. */
    private val TAG_COLOR_CACHE = stringPreferencesKey("tag_color_cache")

    /**
     * Start of the newest session, mirrored here so the daily reminder worker
     * can measure the gap without opening Room. 0 means "not measured yet";
     * the worker backfills it from Room.
     */
    private val LAST_SESSION = longPreferencesKey("last_session_sec")
    private val REMINDERS_STOPPED = booleanPreferencesKey("reminders_stopped")

    // Each of these is ONE Flow instance, built once on first read. collectAsState keys its
    // subscription on the flow object, so the old `get() = store.data.map { … }` form built a
    // new flow on every read — every recomposition tore down and restarted the DataStore
    // collector (four subscriptions a second while recording). Lazy instances keep it stable.
    val cameraOn: Flow<Boolean> by lazy {
        store.data.map { it[CAMERA_ON] ?: true }
    }
    val autoDim: Flow<Boolean> by lazy {
        store.data.map { it[AUTO_DIM] ?: true }
    }
    val notificationsOn: Flow<Boolean> by lazy {
        store.data.map { it[NOTIFICATIONS] ?: true }
    }

    /** Share usage data (analytics). Off = [com.blatant.latent.analytics.Analytics.capture] is a no-op; crash reports stay on. */
    val usageSharing: Flow<Boolean> by lazy {
        store.data.map { it[USAGE_SHARING] ?: true }
    }

    /** "Let people find you": mirrored to profiles.contacts_discoverable for the signed-in user. */
    val contactsDiscoverable: Flow<Boolean> by lazy {
        store.data.map { it[CONTACTS_DISCOVERABLE] ?: true }
    }
    /** Media-only uploads on mobile data. Backend-less on Android; kept locally. */
    val syncOverCellular: Flow<Boolean> by lazy {
        store.data.map { it[SYNC_OVER_CELLULAR] ?: true }
    }
    val haptics: Flow<Boolean> by lazy {
        store.data.map { it[HAPTICS] ?: true }
    }
    val nudgeReveals: Flow<Boolean> by lazy {
        store.data.map { it[NUDGE_REVEALS] ?: true }
    }
    /** How long the Record screen waits before the dim countdown starts. */
    val dimDelaySec: Flow<Int> by lazy { store.data.map { it[DIM_DELAY] ?: 5 } }

    /** Preview brightness while dimmed, 0..1. 0 is fully dark. */
    val dimVideoBrightness: Flow<Float> by lazy {
        store.data.map { it[DIM_VIDEO]?.toFloatOrNull()?.coerceIn(0f, 1f) ?: 0f }
    }

    /** Clock brightness while dimmed, 0..1. Independent of the preview. */
    val dimClockBrightness: Flow<Float> by lazy {
        store.data.map { it[DIM_CLOCK]?.toFloatOrNull()?.coerceIn(0f, 1f) ?: 0f }
    }

    /**
     * Notification categories the account turned off. Absence means on: the first
     * grant enables every default, and a later re-grant keeps whatever was chosen.
     */
    val notifCategoriesOff: Flow<Set<String>> by lazy {
        store.data.map { p ->
            p[NOTIF_CATEGORIES]?.split(",")?.filter(String::isNotBlank)?.toSet() ?: emptySet()
        }
    }

    /** True once the runtime permission prompt has been shown at least once. */
    val notifPromptAsked: Flow<Boolean> by lazy {
        store.data.map { it[NOTIF_PROMPT_ASKED] ?: false }
    }

    /** Friends whose live-session alerts are off. Everyone else is on. */
    val liveAlertsOff: Flow<Set<String>> by lazy {
        store.data.map { p ->
            p[LIVE_ALERTS_OFF]?.split(",")?.filter(String::isNotBlank)?.toSet() ?: emptySet()
        }
    }

    /** "alarm", "vibrate" or "off" when a timer session reaches its target. */
    val alarmMode: Flow<String> by lazy { store.data.map { it[ALARM_MODE] ?: "alarm" } }

    /** Preferred first day of the streak week. Defaults to Sunday, like the iPhone app. */
    /**
     * Which day a streak week starts on. Null means "the day my streak starts":
     * each streak anchors its own week to the weekday it began on.
     */
    val streakWeekStart: Flow<DayOfWeek?> by lazy {
        store.data.map { p ->
            p[STREAK_WEEK_START]?.let { name -> runCatching { DayOfWeek.valueOf(name) }.getOrNull() }
        }
    }

    /** When the streak week start was last changed. The picker allows one change every 30 days. */
    val streakWeekStartChangedAt: Flow<Long?> by lazy {
        store.data.map { p -> p[STREAK_WEEK_START_CHANGED]?.takeIf { it > 0L } }
    }
    /** Handles blocked on this device. The shared backend has no block endpoint yet. */
    val blockedAccounts: Flow<Set<String>> by lazy {
        store.data.map {
            it[BLOCKED_ACCOUNTS]?.split(",")?.filter(String::isNotBlank)?.toSet() ?: emptySet()
        }
    }
    val speed: Flow<Float> by lazy {
        store.data.map { it[SPEED]?.toFloatOrNull() ?: 1f }
    }

    /** Which clock face the Record screen shows ("classic", "digital", "ring", "date"). */
    val clockStyle: Flow<String> by lazy {
        store.data.map { it[CLOCK_STYLE] ?: "classic" }
    }
    val defaultPrivacy: Flow<Privacy> by lazy {
        store.data.map { Privacy.fromWire(it[DEFAULT_PRIVACY]) }
    }
    val blockedApps: Flow<Set<String>> by lazy {
        store.data.map {
            it[BLOCKED_APPS]?.split(",")?.filter(String::isNotBlank)?.toSet() ?: emptySet()
        }
    }

    val tags: Flow<List<String>> by lazy {
        store.data.map { it[TAGS].toTagList() }
    }

    /** The tags a fresh install starts with, shown until the list is first written. */
    private val defaultTags = listOf("Building Latent", "Locked in", "Reading", "Studying", "Practice")

    /**
     * One tag per comma. A missing value means "never chosen" and shows the
     * defaults; an empty value means the user deleted them all, so it stays
     * empty. (Collapsing the two made deleting the last tag resurrect all five.)
     */
    private fun String?.toTagList(): List<String> =
        this?.split(",")?.filter(String::isNotBlank) ?: defaultTags

    /** Has the first-launch welcome flow been shown? (Deep link latent://welcome can replay it.) */
    val welcomeSeen: Flow<Boolean> by lazy {
        store.data.map { it[WELCOME_SEEN] ?: false }
    }
    suspend fun setWelcomeSeen() = store.edit { it[WELCOME_SEEN] = true }

    suspend fun setCameraOn(on: Boolean) = store.edit { it[CAMERA_ON] = on }
    suspend fun setAutoDim(on: Boolean) = store.edit { it[AUTO_DIM] = on }
    suspend fun setDimDelay(sec: Int) = store.edit { it[DIM_DELAY] = sec }

    /**
     * Claims the dimming notice for [sessionId]: shown once per recording, not
     * once per install, and not again on re-dim or resume of the same session.
     */
    suspend fun claimDimNotice(sessionId: String): Boolean {
        var first = false
        store.edit { p ->
            if (p[DIM_NOTICE_SESSION] != sessionId) {
                first = true
                p[DIM_NOTICE_SESSION] = sessionId
            }
        }
        return first
    }
    suspend fun setDimVideoBrightness(v: Float) = store.edit { it[DIM_VIDEO] = v.coerceIn(0f, 1f).toString() }
    suspend fun setDimClockBrightness(v: Float) = store.edit { it[DIM_CLOCK] = v.coerceIn(0f, 1f).toString() }
    suspend fun setAlarmMode(mode: String) = store.edit { it[ALARM_MODE] = mode }
    suspend fun setNotifCategory(key: String, on: Boolean) = store.edit { p ->
        val off = (p[NOTIF_CATEGORIES]?.split(",")?.filter(String::isNotBlank)?.toSet() ?: emptySet())
        p[NOTIF_CATEGORIES] = (if (on) off - key else off + key).joinToString(",")
    }
    suspend fun setNotifPromptAsked() = store.edit { it[NOTIF_PROMPT_ASKED] = true }
    suspend fun setLiveAlert(handle: String, on: Boolean) = store.edit { p ->
        val off = (p[LIVE_ALERTS_OFF]?.split(",")?.filter(String::isNotBlank)?.toSet() ?: emptySet())
        p[LIVE_ALERTS_OFF] = (if (on) off - handle else off + handle).joinToString(",")
    }
    /** Friend suggestions you tapped x on; never suggested again on this device. */
    val dismissedSuggestions: Flow<Set<String>> by lazy {
        store.data.map { p ->
            p[DISMISSED_SUGGESTIONS]?.split(",")?.filter(String::isNotBlank)?.toSet() ?: emptySet()
        }
    }
    suspend fun dismissSuggestion(userId: String) = store.edit { p ->
        val cur = p[DISMISSED_SUGGESTIONS]?.split(",")?.filter(String::isNotBlank)?.toSet() ?: emptySet()
        p[DISMISSED_SUGGESTIONS] = (cur + userId).joinToString(",")
    }
    suspend fun setNotificationsOn(on: Boolean) = store.edit { it[NOTIFICATIONS] = on }
    suspend fun setUsageSharing(on: Boolean) = store.edit { it[USAGE_SHARING] = on }
    suspend fun setContactsDiscoverable(on: Boolean) = store.edit { it[CONTACTS_DISCOVERABLE] = on }
    suspend fun setSyncOverCellular(on: Boolean) = store.edit { it[SYNC_OVER_CELLULAR] = on }
    suspend fun setHaptics(on: Boolean) = store.edit { it[HAPTICS] = on }
    suspend fun setNudgeReveals(on: Boolean) = store.edit { it[NUDGE_REVEALS] = on }
    /**
     * Saves the streak week start. Null selects "the day my streak starts".
     * Returns false when the 30-day change window has not opened yet; the caller
     * shows that rather than silently ignoring the tap.
     */
    suspend fun setStreakWeekStart(day: DayOfWeek?): Boolean {
        val now = System.currentTimeMillis() / 1000
        var saved = true
        store.edit { p ->
            val last = p[STREAK_WEEK_START_CHANGED] ?: 0L
            val current = p[STREAK_WEEK_START]?.let { name ->
                runCatching { DayOfWeek.valueOf(name) }.getOrNull()
            }
            val unchanged = day == current
            val locked = !unchanged && last > 0L && now - last < STREAK_WEEK_START_COOLDOWN_SEC
            if (locked) {
                saved = false
            } else {
                if (day == null) p.remove(STREAK_WEEK_START) else p[STREAK_WEEK_START] = day.name
                if (!unchanged) p[STREAK_WEEK_START_CHANGED] = now
            }
        }
        return saved
    }
    suspend fun setBlockedAccounts(handles: Set<String>) =
        store.edit { it[BLOCKED_ACCOUNTS] = handles.joinToString(",") }
    /** The cached server tag colours, or null before the first save. */
    suspend fun tagColorCache(): String? = runCatching { store.data.first()[TAG_COLOR_CACHE] }.getOrNull()
    suspend fun setTagColorCache(encoded: String?) = store.edit {
        if (encoded == null) it.remove(TAG_COLOR_CACHE) else it[TAG_COLOR_CACHE] = encoded
    }
    suspend fun setSpeed(speed: Float) = store.edit { it[SPEED] = speed.toString() }
    suspend fun setClockStyle(id: String) = store.edit { it[CLOCK_STYLE] = id }
    suspend fun setDefaultPrivacy(privacy: Privacy) = store.edit { it[DEFAULT_PRIVACY] = privacy.wire }
    suspend fun setBlockedApps(apps: Set<String>) = store.edit { it[BLOCKED_APPS] = apps.joinToString(",") }
    suspend fun setTags(tags: List<String>) = store.edit { it[TAGS] = tags.joinToString(",") }

    /**
     * Optional emoji per tag, kept beside the tag list (not inside the tag
     * string) so session tags and stats grouping never change. One
     * "tag<TAB>emoji" pair per line.
     */
    val tagEmoji: Flow<Map<String, String>> by lazy {
        store.data.map { prefs ->
    prefs[TAG_EMOJI].orEmpty().lineSequence()
    .mapNotNull { line -> line.split('\t').takeIf { it.size == 2 && it[1].isNotBlank() }?.let { it[0] to it[1] } }
    .toMap()
    }
    }

    suspend fun setTagEmoji(map: Map<String, String>) = store.edit { prefs ->
        prefs[TAG_EMOJI] = map.entries.joinToString("\n") { "${it.key}\t${it.value}" }
    }

    // ------------------------------------------------------- tag management

    private fun String?.toPairs(): Map<String, String> = orEmpty().lineSequence()
        .mapNotNull { line -> line.split('\t').takeIf { it.size == 2 && it[0].isNotBlank() }?.let { it[0] to it[1] } }
        .toMap()

    private fun Map<String, String>.fromPairs(): String =
        entries.joinToString("\n") { "${it.key}\t${it.value}" }

    /** child tag -> parent tag. One level deep: a tag with subtags can't itself become one. */
    val tagParents: Flow<Map<String, String>> by lazy {
        store.data.map { it[TAG_PARENT].toPairs() }
    }

    /** Tags that don't count toward All time. Subtags follow their parent's setting. */
    val tagsOutsideAllTime: Flow<Set<String>> by lazy {
        store.data.map { it[TAG_NO_ALL_TIME].orEmpty().lines().filter(String::isNotBlank).toSet() }
    }

    /** Archived tags (hidden from pickers, still counted) with the epoch second they were archived. */
    val tagsArchived: Flow<Map<String, Long>> by lazy {
        store.data.map { p -> p[TAG_ARCHIVED].toPairs().mapNotNull { (k, v) -> v.toLongOrNull()?.let { k to it } }.toMap() }
    }

    /** Posts deleted from a tag: session id -> epoch second deleted. They stay recoverable for 30 days. */
    val deletedSessions: Flow<Map<String, Long>> by lazy {
        store.data.map { p -> p[DELETED_SESSIONS].toPairs().mapNotNull { (k, v) -> v.toLongOrNull()?.let { k to it } }.toMap() }
    }

    val tagRules: Flow<TagRules> by lazy {
        kotlinx.coroutines.flow.combine(tagParents, tagsOutsideAllTime) { p, o -> TagRules(p, o) }
    }

    suspend fun setTagParents(map: Map<String, String>) = store.edit { it[TAG_PARENT] = map.fromPairs() }
    suspend fun setTagsOutsideAllTime(tags: Set<String>) = store.edit { it[TAG_NO_ALL_TIME] = tags.joinToString("\n") }
    suspend fun setTagsArchived(map: Map<String, Long>) =
        store.edit { it[TAG_ARCHIVED] = map.mapValues { (_, v) -> v.toString() }.fromPairs() }

    /**
     * Every tag choice at once: the list, their emoji, nesting, the All time
     * flag and the archive stamps.
     */
    data class TagState(
        val tags: List<String>,
        val emoji: Map<String, String>,
        val parents: Map<String, String>,
        val outsideAllTime: Set<String>,
        val archived: Map<String, Long>,
    )

    private fun androidx.datastore.preferences.core.Preferences.tagState() = TagState(
        tags = this[TAGS].toTagList(),
        emoji = this[TAG_EMOJI].toPairs(),
        parents = this[TAG_PARENT].toPairs(),
        outsideAllTime = this[TAG_NO_ALL_TIME].orEmpty().lines().filter(String::isNotBlank).toSet(),
        archived = this[TAG_ARCHIVED].toPairs().mapNotNull { (k, v) -> v.toLongOrNull()?.let { k to it } }.toMap(),
    )

    /**
     * Read-modify-write of all tag keys inside one DataStore transaction.
     *
     * The tags screen draws from a snapshot of these values; writing that
     * snapshot back loses anything changed while it was stale — two quick
     * taps on two tags, or a delete racing a rename. Mutations therefore take
     * the current state inside the transaction, the same way
     * [editDeletedSessions] does for Recently deleted.
     */
    suspend fun editTags(block: (TagState) -> TagState) = store.edit { prefs ->
        val next = block(prefs.tagState())
        prefs[TAGS] = next.tags.joinToString(",")
        prefs[TAG_EMOJI] = next.emoji.fromPairs()
        prefs[TAG_PARENT] = next.parents.fromPairs()
        prefs[TAG_NO_ALL_TIME] = next.outsideAllTime.joinToString("\n")
        prefs[TAG_ARCHIVED] = next.archived.mapValues { (_, v) -> v.toString() }.fromPairs()
    }

    /** Read-modify-write inside one DataStore transaction, so two quick taps can't lose a delete. */
    suspend fun editDeletedSessions(block: (Map<String, Long>) -> Map<String, Long>) = store.edit { p ->
        val cur = p[DELETED_SESSIONS].toPairs().mapNotNull { (k, v) -> v.toLongOrNull()?.let { k to it } }.toMap()
        p[DELETED_SESSIONS] = block(cur).mapValues { (_, v) -> v.toString() }.fromPairs()
    }

    // --------------------------------------------------------------- invites

    /** Invite links you've handed to the share sheet (iOS: the invite_shared event). */
    val invitesSent: Flow<Int> by lazy {
        store.data.map { it[INVITES_SENT] ?: 0 }
    }
    suspend fun bumpInvitesSent() = store.edit { it[INVITES_SENT] = (it[INVITES_SENT] ?: 0) + 1 }

    // ------------------------------------------------------------ retention

    val lastOpenedSec: Flow<Long> by lazy {
        store.data.map { it[LAST_OPENED] ?: 0L }
    }
    val surveyShownForSec: Flow<Long> by lazy {
        store.data.map { it[SURVEY_SHOWN_FOR] ?: 0L }
    }
    suspend fun setLastOpenedSec(sec: Long) = store.edit { it[LAST_OPENED] = sec }
    suspend fun setSurveyShownFor(sec: Long) = store.edit { it[SURVEY_SHOWN_FOR] = sec }

    // -------------------------------------------------------------- reminders

    val lastSessionSec: Flow<Long> by lazy {
        store.data.map { it[LAST_SESSION] ?: 0L }
    }

    /**
     * Record the newest session start. A new session also un-stops the
     * "we'll stop these for now" run of reminders.
     */
    suspend fun bumpLastSessionSec(sec: Long) = store.edit { prefs ->
        if (sec > (prefs[LAST_SESSION] ?: 0L)) prefs[LAST_SESSION] = sec
        prefs[REMINDERS_STOPPED] = false
    }

    /** Set when the long-gap "we'll stop these" reminder has gone out, so it goes out once. */
    val remindersStopped: Flow<Boolean> by lazy {
        store.data.map { it[REMINDERS_STOPPED] ?: false }
    }
    suspend fun setRemindersStopped(stopped: Boolean) = store.edit { it[REMINDERS_STOPPED] = stopped }
}

/** The reference app allows one streak-week-start change every 30 days. */
const val STREAK_WEEK_START_COOLDOWN_DAYS = 30
private const val STREAK_WEEK_START_COOLDOWN_SEC = STREAK_WEEK_START_COOLDOWN_DAYS * 24L * 60L * 60L
