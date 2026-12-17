package com.blatant.latent.data

import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.data.remote.withNetworkTimeout
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * The one place the app learns what colour a subject is. Every source the
 * server offers lands here, per owner (a tag label is only unique within one
 * person's work_types):
 *  - rpc `tag_styles_v3` ([refresh]): the full `{label, color}` sheet;
 *  - `work_types(label, color)` embedded on session rows ([observe]);
 *  - rpc `friend_session_stats_v3`'s `work_type_color` ([observeAll]).
 *
 * [styles] is what `LocalTagStyles` provides app-wide: the signed-in user's
 * colours first, then everyone else's for labels you don't have. Screens about
 * one person (a friend's profile, a feed card) ask [forOwner]. The map is
 * cached in Prefs so colours paint before the network answers; the local hash
 * palette is only used for a label no source has coloured (or a null colour).
 */
object TagColors {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val owners = MutableStateFlow<Map<String, TagStyles>>(emptyMap())
    private val _styles = MutableStateFlow(TagStyles.Empty)
    private var me: String? = null
    private val fetched = HashSet<String>()
    private val fetchLock = Mutex()
    @Volatile private var loaded = false

    /** Everyone's tag colours, the signed-in user's winning on a shared label. */
    val styles: StateFlow<TagStyles> = _styles.asStateFlow()

    /** Owner id used when a row doesn't say whose tag it is. */
    private const val UNKNOWN_OWNER = "_"

    /** Reads the Prefs cache once; safe to call repeatedly. */
    fun load() {
        if (loaded) return
        loaded = true
        scope.launch {
            val cached = decodeCache(runCatching { Prefs.tagColorCache() }.getOrNull())
            if (cached.isEmpty()) return@launch
            // Anything learnt while the cache was loading wins over the cache.
            owners.update { live -> cached.mergeOwners(live) }
            publish()
        }
    }

    /** Who "me" is, so their colours win in [styles]. Null on sign-out clears the cache. */
    fun setSignedIn(userId: String?) {
        if (userId == me) return
        val previous = me
        me = userId
        if (userId == null && previous != null) {
            owners.value = emptyMap()
            synchronized(fetched) { fetched.clear() }
            scope.launch { runCatching { Prefs.setTagColorCache(null) } }
        }
        if (userId != previous && previous != null) {
            TagRepository.reset()
        }
        publish()
        if (userId != null) {
            scope.launch { refresh(userId) }
            TagRepository.refreshAsync(userId)
        }
    }

    /** Native `work_types` rows for [ownerId] also colour and order their tags. */
    fun observeWorkTypes(ownerId: String?, tags: List<TagType>) {
        if (tags.isEmpty()) return
        val sheet = TagStyles(tags.mapIndexed { i, tag -> TagStyle(tag.label, tag.argb, i) })
        observeAll(ownerId, sheet)
    }

    /** [ownerId]'s colours, falling back to everyone else's for labels they haven't styled. */
    fun forOwner(ownerId: String?): TagStyles {
        val mine = ownerId?.let { owners.value[it] } ?: return _styles.value
        return mine.mergedWith(_styles.value)
    }

    /** One `work_types` row's colour. A null/blank colour is ignored (local palette). */
    fun observe(ownerId: String?, label: String?, argb: Int?) {
        if (label.isNullOrBlank() || argb == null) return
        val key = ownerId?.takeIf(String::isNotBlank) ?: UNKNOWN_OWNER
        var changed = false
        owners.update { map ->
            val before = map[key] ?: TagStyles.Empty
            val after = before.with(label, argb)
            if (after === before) map else { changed = true; map + (key to after) }
        }
        if (changed) changedSoon()
    }

    /** A whole style sheet for [ownerId] (tag_styles_v3 / friend_session_stats_v3). */
    fun observeAll(ownerId: String?, sheet: TagStyles) {
        if (sheet.isEmpty) return
        val key = ownerId?.takeIf(String::isNotBlank) ?: UNKNOWN_OWNER
        owners.update { map -> map + (key to sheet.mergedWith(map[key] ?: TagStyles.Empty)) }
        changedSoon()
    }

    /**
     * Fetches `tag_styles_v3` for [userId] (once per session unless [force]),
     * records it and returns it. Never throws; an unreachable RPC answers
     * whatever is cached.
     */
    suspend fun refresh(userId: String?, force: Boolean = false): TagStyles {
        if (userId.isNullOrBlank()) return TagStyles.Empty
        if (!Supabase.enabled) return forOwner(userId)
        val first = synchronized(fetched) { fetched.add(userId) }
        if (!first && !force) return forOwner(userId)
        val sheet = fetchLock.withLock { fetchTagStyles(userId) }
        if (sheet.isEmpty) {
            // Retry your own sheet next time (likely offline); a friend's empty or
            // refused sheet isn't re-asked on every feed refresh this session.
            if (first && userId == me) synchronized(fetched) { fetched.remove(userId) }
        } else {
            observeAll(userId, sheet)
        }
        return forOwner(userId)
    }

    /** [refresh] for several people in the background (feed authors, friends). */
    fun refreshAll(userIds: Collection<String?>) {
        val ids = userIds.filterNotNull().filter(String::isNotBlank).distinct()
        if (ids.isEmpty() || !Supabase.enabled) return
        scope.launch { ids.forEach { runCatching { refresh(it) } } }
    }

    private suspend fun fetchTagStyles(userId: String): TagStyles = runCatching {
        withNetworkTimeout {
            val candidates = buildList {
                add(buildJsonObject { put("p_user_id", userId) })
                add(buildJsonObject { put("p_owner_id", userId) })
                add(buildJsonObject { put("p_user_ids", JsonArray(listOf(JsonPrimitive(userId)))) })
                // The no-arg form answers the signed-in user only.
                if (userId == me) add(buildJsonObject {})
            }
            for (args in candidates) {
                val answer = runCatching {
                    Supabase.client.postgrest.rpc("tag_styles_v3", args).decodeAsOrNull<JsonElement>()
                }.getOrNull()
                if (answer != null && answer !is JsonNull) {
                    val parsed = TagStyles.parse(answer)
                    if (!parsed.isEmpty) return@withNetworkTimeout parsed
                }
            }
            TagStyles.Empty
        }
    }.getOrDefault(TagStyles.Empty)

    private var saveJob: kotlinx.coroutines.Job? = null

    /** Republishes now, persists shortly after (many rows land in one burst). */
    private fun changedSoon() {
        publish()
        synchronized(this) {
            saveJob?.cancel()
            saveJob = scope.launch {
                kotlinx.coroutines.delay(500)
                runCatching { Prefs.setTagColorCache(encodeCache(owners.value)) }
            }
        }
    }

    private fun publish() {
        _styles.value = mergeForViewer(owners.value, me)
    }

    // ----------------------------------------------------------- pure helpers

    /** The viewer's colours first, then everyone else's (unknown-owner rows last). */
    internal fun mergeForViewer(owners: Map<String, TagStyles>, viewer: String?): TagStyles {
        var out = viewer?.let { owners[it] } ?: TagStyles.Empty
        owners.forEach { (id, sheet) -> if (id != viewer && id != UNKNOWN_OWNER) out = out.mergedWith(sheet) }
        owners[UNKNOWN_OWNER]?.let { out = out.mergedWith(it) }
        return out
    }

    /** `@owner` header lines, each followed by that owner's [TagStyles.encode] lines. */
    internal fun encodeCache(owners: Map<String, TagStyles>): String =
        owners.entries.filter { !it.value.isEmpty }.joinToString("\n") { (id, sheet) -> "@$id\n${sheet.encode()}" }

    internal fun decodeCache(encoded: String?): Map<String, TagStyles> {
        if (encoded.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<String, StringBuilder>()
        var current: StringBuilder? = null
        encoded.lineSequence().forEach { line ->
            if (line.startsWith("@")) {
                current = out.getOrPut(line.substring(1).trim()) { StringBuilder() }
            } else {
                current?.append(line)?.append('\n')
            }
        }
        return out.mapValues { TagStyles.decode(it.value.toString()) }.filterValues { !it.isEmpty }
    }

    private fun Map<String, TagStyles>.mergeOwners(winner: Map<String, TagStyles>): Map<String, TagStyles> {
        val out = toMutableMap()
        winner.forEach { (id, sheet) -> out[id] = sheet.mergedWith(out[id] ?: TagStyles.Empty) }
        return out
    }

    /**
     * Colours out of `friend_session_stats_v3`: any row (at any depth) with a
     * work-type label and a non-null `work_type_color`. Strict on purpose: a
     * stats payload is mostly numbers, so unlike [TagStyles.parse] nothing is
     * read as a colour unless it is under a colour key.
     */
    fun parseWorkTypeColors(element: JsonElement?): TagStyles {
        var out = TagStyles.Empty
        fun label(row: JsonObject): String? {
            for (key in listOf("work_type_label", "work_type_name", "label", "tag", "work_type", "name")) {
                val value = row[key] ?: continue
                val text = when (value) {
                    is JsonPrimitive -> if (value.isString) value.contentOrNull else null
                    is JsonObject -> (value["label"] as? JsonPrimitive)?.contentOrNull
                    else -> null
                }?.trim()
                if (!text.isNullOrBlank()) return text
            }
            return null
        }
        fun color(row: JsonObject): Int? {
            for (key in listOf("work_type_color", "color")) {
                TagStyles.colorArgb(row[key])?.let { return it }
            }
            (row["work_type"] as? JsonObject)?.let { TagStyles.colorArgb(it["color"])?.let { c -> return c } }
            return null
        }
        fun walk(e: JsonElement?, depth: Int) {
            if (e == null || depth > 5) return
            when (e) {
                is JsonArray -> e.forEach { walk(it, depth + 1) }
                is JsonObject -> {
                    val l = label(e)
                    val c = color(e)
                    if (l != null && c != null) out = out.mergedWith(TagStyles(listOf(TagStyle(l, c))))
                    e.values.forEach { v -> if (v is JsonArray || v is JsonObject) walk(v, depth + 1) }
                }
                else -> Unit
            }
        }
        walk(element, 0)
        return out
    }
}
