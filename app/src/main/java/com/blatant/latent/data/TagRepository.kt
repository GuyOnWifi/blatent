package com.blatant.latent.data

import com.blatant.latent.BuildConfig
import com.blatant.latent.data.remote.ApiHttp
import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.data.remote.withNetworkTimeout
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.util.Locale

/**
 * The signed-in user's tags, synced with the native `work_types` rows.
 *
 * Reads always happen first and merge with the local list; writes refuse to
 * run until that read has succeeded, so an empty or stale local cache can
 * never push an empty tag set or tombstone a server tag.
 */
object TagRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    private val _tags = MutableStateFlow<List<TagType>>(emptyList())
    val tags: StateFlow<List<TagType>> = _tags.asStateFlow()

    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    private var ready = false
    private var serverBacked = false
    private var owner: String? = null
    /** Lowercase labels known to exist on the server for [owner]. */
    private var serverLabels: Set<String> = emptySet()
    /** Bumped on reset so a load started for a previous account cannot commit. */
    private var accountGeneration = 0L

    /** Loads server tags once and merges them over the local list. */
    suspend fun load(force: Boolean = false, userId: String? = null): Boolean = mutex.withLock {
        if (!Supabase.enabled) {
            if (_tags.value.isEmpty()) _tags.value = TagSync.merge(localTags(), TagSync.WorkTypeSet())
            serverLabels = emptySet()
            ready = true
            _loaded.value = true
            return true
        }
        if (!force && ready && serverBacked) return true
        val generation = accountGeneration
        val local = localTags()
        if (generation != accountGeneration) return false
        if (_tags.value.isEmpty() && local.isNotEmpty()) _tags.value = TagSync.merge(local, TagSync.WorkTypeSet())
        val me = userId ?: Supabase.currentOwnerId()
        if (me == null) {
            if (generation != accountGeneration) return false
            ready = true
            _loaded.value = true
            return false
        }
        if (!stillCurrentAccount(generation, me)) return false
        val fetched = fetchWorkTypes(me) ?: run {
            if (!stillCurrentAccount(generation, me)) return false
            ready = true
            serverBacked = false
            _loaded.value = true
            return false
        }
        if (!stillCurrentAccount(generation, me)) return false
        val merged = TagSync.merge(local, fetched)
        owner = me
        serverLabels = fetched.active.mapTo(HashSet()) { TagSync.labelKey(it.label) }
        ready = true
        serverBacked = true
        _loaded.value = true
        SessionRepository.invalidateWorkTypeCache()
        commit(merged, me)
        true
    }

    private suspend fun stillCurrentAccount(generation: Long, me: String): Boolean =
        generation == accountGeneration && Supabase.currentOwnerId() == me

    /** Sign-out clears the in-memory server view; local rows never become another account's. */
    fun reset() {
        accountGeneration++
        ready = false
        serverBacked = false
        owner = null
        serverLabels = emptySet()
        _tags.value = emptyList()
        _loaded.value = false
    }

    fun refreshAsync(userId: String?) {
        if (userId == null) return
        scope.launch { runCatching { load(force = true, userId = userId) } }
    }

    suspend fun createTag(label: String, color: String, isPrivate: Boolean): Boolean {
        val clean = TagSync.cleanLabel(label)
        if (clean.isEmpty()) return false
        if (!ensureReady()) return false
        return mutex.withLock {
            val current = _tags.value
            if (current.any { it.label.equals(clean, ignoreCase = true) }) return@withLock false
            val next = current.mapIndexed { i, t -> t.copy(sortOrder = i) } +
                TagType(clean, TagSync.wireColor(color), sortOrder = current.size, isPrivate = isPrivate)
            val pushRows = TagSync.pushableRows(next, serverLabels, setOf(clean))
            val ok = runCatching {
                if (Supabase.enabled && pushRows.isNotEmpty()) {
                    postRpc("push_tag_set", TagSync.pushTagSetArgs(pushRows))
                }
            }.isSuccess
            if (!ok) return@withLock false
            if (Supabase.enabled) serverLabels = serverLabels + TagSync.labelKey(clean)
            commit(next, owner)
            true
        }
    }

    /** Edits one row: rename first when the label changed, then upsert that row. */
    suspend fun updateTag(original: TagType, label: String, color: String, isPrivate: Boolean): Boolean {
        val clean = TagSync.cleanLabel(label)
        if (clean.isEmpty()) return false
        if (!ensureReady()) return false
        return mutex.withLock {
            val current = _tags.value
            val index = current.indexOfFirst { it.label.equals(original.label, ignoreCase = true) }
            if (index < 0) return@withLock false
            if (current.any { it != current[index] && it.label.equals(clean, ignoreCase = true) }) return@withLock false
            val existing = current[index]
            val labelChanged = existing.label != clean
            val oldKey = TagSync.labelKey(existing.label)
            val newKey = TagSync.labelKey(clean)
            val edited = existing.copy(
                label = clean,
                color = TagSync.wireColor(color),
                sortOrder = existing.sortOrder,
                isPrivate = isPrivate,
            )
            val ok = runCatching {
                if (Supabase.enabled) {
                    if (labelChanged) {
                        postRpc("rename_tag", TagSync.renameTagArgs(existing.label, clean))
                    }
                    postRpc("push_tag_set", TagSync.pushTagSetArgs(listOf(edited)))
                }
            }.isSuccess
            if (!ok) return@withLock false
            if (labelChanged) {
                runCatching {
                    com.blatant.latent.data.local.AppDatabase.instance.sessionDao()
                        .reassignTag(existing.label, clean)
                }
                SessionRepository.invalidateWorkTypeCache()
            }
            serverLabels = serverLabels - oldKey + newKey
            commit(current.toMutableList().also { it[index] = edited }, owner)
            true
        }
    }

    suspend fun reorderTags(ordered: List<TagType>): Boolean {
        if (!ensureReady()) return false
        return mutex.withLock {
            val current = _tags.value
            val next = TagSync.reorder(current, ordered.map { it.label })
            if (next == current) return@withLock true
            val pushRows = TagSync.pushableRows(next, serverLabels)
            val ok = runCatching {
                if (Supabase.enabled && pushRows.isNotEmpty()) {
                    postRpc("push_tag_set", TagSync.pushTagSetArgs(pushRows))
                }
            }.isSuccess
            if (!ok) return@withLock false
            commit(next, owner)
            true
        }
    }

    /** Delete: push remaining rows, move sessions to Other, then tombstone the label. */
    suspend fun deleteTag(tag: TagType): Boolean {
        if (tag.isCatchAll) return false
        if (!ensureReady()) return false
        return mutex.withLock {
            val current = _tags.value
            val remaining = TagSync.remainingAfterDelete(current, tag.label) ?: return@withLock false
            val pushRows = TagSync.pushableRows(remaining, serverLabels)
            val ok = runCatching {
                if (Supabase.enabled) {
                    if (pushRows.isNotEmpty()) {
                        postRpc("push_tag_set", TagSync.pushTagSetArgs(pushRows))
                    }
                    postRpc("reassign_deleted_tag", TagSync.reassignDeletedTagArgs(tag.label, TagSync.CATCH_ALL_LABEL))
                    postRpc("tombstone_tags", TagSync.tombstoneTagsArgs(listOf(tag.label)))
                }
            }.isSuccess
            if (!ok) return@withLock false
            runCatching {
                com.blatant.latent.data.local.AppDatabase.instance.sessionDao()
                    .reassignTag(tag.label, TagSync.CATCH_ALL_LABEL)
            }
            SessionRepository.invalidateWorkTypeCache()
            serverLabels = serverLabels - TagSync.labelKey(tag.label)
            commit(remaining, owner)
            true
        }
    }

    private suspend fun ensureReady(): Boolean {
        if (ready && (!Supabase.enabled || serverBacked)) return true
        return runCatching { load(force = true) }.getOrDefault(false)
    }

    private suspend fun commit(next: List<TagType>, ownerId: String?) {
        _tags.value = next
        runCatching {
            val labels = next.map { it.label }
            Prefs.editTags { st ->
                val keep = labels.toSet()
                st.copy(
                    tags = labels,
                    emoji = st.emoji.filterKeys { it in keep },
                    parents = st.parents.filterKeys { it in keep }.filterValues { it in keep },
                )
            }
        }
        ownerId?.let { TagColors.observeWorkTypes(it, next) }
    }

    private suspend fun localTags(): List<String> =
        runCatching { Prefs.tags.first() }.getOrDefault(emptyList())

    private suspend fun postRpc(name: String, args: JsonObject) {
        withNetworkTimeout {
            Supabase.client.postgrest.rpc(name, args).decodeAsOrNull<JsonElement>()
        }
    }

    /** GET /rest/v1/work_types; null means unreachable (not an empty tag set). */
    private suspend fun fetchWorkTypes(ownerId: String): TagSync.WorkTypeSet? {
        val token = runCatching { Supabase.client.auth.currentSessionOrNull()?.accessToken }.getOrNull() ?: return null
        return withContext(Dispatchers.IO) {
            runCatching {
                withNetworkTimeout {
                    val url = BuildConfig.SUPABASE_URL.trimEnd('/').toHttpUrl().newBuilder()
                        .addPathSegments("rest/v1/work_types")
                        .addQueryParameter("select", "label,color,symbol,sort_order,is_private,archived_at,deleted_at")
                        .addQueryParameter("owner_id", "eq.$ownerId")
                        .build()
                    val request = Request.Builder()
                        .url(url)
                        .header("apikey", BuildConfig.SUPABASE_ANON_KEY)
                        .header("Authorization", "Bearer $token")
                        .header("Accept", "application/json")
                        .build()
                    ApiHttp.client.newCall(request).execute().use { resp ->
                        if (!resp.isSuccessful) return@use null
                        val text = resp.body?.string().orEmpty()
                        TagSync.parseWorkTypes(Json.parseToJsonElement(text))
                    }
                }
            }.getOrNull()
        }
    }
}
