package com.blatant.latent.feature.messages

import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.data.remote.runCatchingCancellable
import com.blatant.latent.data.remote.withNetworkTimeout
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.put
import java.time.OffsetDateTime

/** One row in the Messages list: a direct chat with [handle], or a group conversation. */
data class Conversation(
    val id: String,
    val isGroup: Boolean,
    /** Resolved display name: the other person's name for DMs, group title for groups. */
    val title: String,
    val handle: String? = null,
    val avatarUrl: String? = null,
    /** Same as `other_id` for DMs; used to resolve a freshly created DM when needed. */
    val otherId: String? = null,
    val lastBody: String? = null,
    val lastKind: String? = null,
    val lastSenderId: String? = null,
    val lastSenderName: String? = null,
    val lastMessageId: String? = null,
    val lastMessageAt: String? = null,
    val unreadCount: Int = 0,
    val memberCount: Int? = null,
)

data class MessageReaction(
    val emoji: String,
    val count: Int = 1,
)

data class ChatMessage(
    val id: String,
    val conversationId: String,
    val senderId: String,
    val senderUsername: String? = null,
    val senderName: String? = null,
    val kind: String = "text",
    val body: String? = null,
    val createdAt: String? = null,
    val editedAt: String? = null,
    val reactions: List<MessageReaction> = emptyList(),
    val removed: Boolean = false,
)

/** What `conversation_group(p_conversation_id)` says about a group, when there is one. */
data class GroupInfo(
    val title: String? = null,
    val memberCount: Int? = null,
)

data class MessagesSnapshot(
    val conversations: List<Conversation> = emptyList(),
    /** False until the first list answer lands, so the screen can tell loading from empty. */
    val loaded: Boolean = false,
    /** True when a pull failed and there is still nothing to show. */
    val failed: Boolean = false,
    val totalUnread: Int = 0,
)

/**
 * Direct messages and group chats on the shared Latent backend. Live shapes
 * (probed against api.trylatent.co with the probe account):
 *
 *  - `list_conversations()` → rows with conversation_id, other_id, other_username,
 *    other_display_name, other_avatar_url, last_message_id, last_body, last_kind,
 *    last_sender_id, last_created_at, last_message_at, unread_count.
 *  - `list_messages(p_conversation_id, p_limit, p_before)` → newest page of messages,
 *    each with sender_username/sender_display_name/sender_avatar_url and reactions[].
 *  - `send_to_conversation(p_conversation_id, p_body, p_kind, p_media_id)` → new row.
 *  - `send_message(p_recipient_id, p_body, p_kind, p_media_id)` → creates/reuses the DM.
 *  - `conversation_seen(p_conversation_id)` marks read (clears unread_count).
 *  - `conversation_group(p_conversation_id)` → group object for group chats, null for DMs.
 *  - plus `conversation_other`, `rename_conversation(p_conversation_id, p_title)`,
 *    `clear_conversation`, `leave_conversation`, `delete_message(p_message_id)`,
 *    `edit_message(p_message_id, p_body)`, `chat_streaks(...)`.
 *
 * One shared instance so the Home paper-plane dot and the Messages page agree.
 */
object MessagesRepository {

    private val _state = MutableStateFlow(MessagesSnapshot())
    val state: StateFlow<MessagesSnapshot> = _state.asStateFlow()

    private val lock = Mutex()
    private var owner: String? = null

    /**
     * Locally remembers the last message id we've seen per conversation so a
     * list pull can't resurrect an unread dot for a message already opened
     * (the shared backend's `conversation_seen` is not always reflected in
     * `list_conversations.unread_count`).
     */
    private val seenMessageIds = java.util.concurrent.ConcurrentHashMap<String, String>()

    private val myId: String?
        get() = runCatchingCancellable { Supabase.client.auth.currentUserOrNull()?.id }.getOrNull()

    fun currentUserId(): String? = myId

    /** Drops everything on sign-out so the next account never sees the last one's chats. */
    fun clear() {
        _state.value = MessagesSnapshot()
        owner = null
        seenMessageIds.clear()
    }

    suspend fun refresh() {
        val me = myId
        if (!Supabase.enabled || me == null) { clear(); return }
        lock.withLock {
            if (owner != me) { _state.value = MessagesSnapshot(); owner = me }
            val old = _state.value
            val rows = runCatchingCancellable {
                withNetworkTimeout {
                    Supabase.client.postgrest.rpc("list_conversations", buildJsonObject {})
                        .decodeList<JsonObject>()
                }
            }.getOrNull()
            if (rows == null) {
                _state.value = old.copy(
                    loaded = old.loaded || old.conversations.isNotEmpty(),
                    failed = old.conversations.isEmpty(),
                )
                return@withLock
            }
            val parsed = rows.mapNotNull { it.toConversation() }.map { conv ->
                val seenId = seenMessageIds[conv.id]
                if (conv.unreadCount > 0 &&
                    seenId != null &&
                    (seenId.isEmpty() || conv.lastMessageId == null || conv.lastMessageId == seenId)
                ) conv.copy(unreadCount = 0) else conv
            }
            // Group rows may carry only a group_id; fill in title/member count when
            // the list shape didn't include them. DMs never call this.
            val enriched = parsed.map { conv ->
                if (conv.isGroup && conv.memberCount == null) {
                    val info = runCatchingCancellable { fetchGroupInfo(conv.id) }.getOrNull()
                    if (info == null) conv else conv.copy(
                        title = info.title ?: conv.title,
                        memberCount = info.memberCount ?: conv.memberCount,
                    )
                } else conv
            }
            val sorted = enriched.sortedByDescending { epochMillis(it.lastMessageAt) ?: Long.MIN_VALUE }
            _state.value = MessagesSnapshot(
                conversations = sorted,
                loaded = true,
                failed = false,
                totalUnread = sorted.sumOf { it.unreadCount },
            )
        }
    }

    /** The newest page of messages for one chat, oldest first. */
    suspend fun messages(
        conversationId: String,
        limit: Int = 100,
        before: String? = null,
    ): Result<List<ChatMessage>> {
        if (!Supabase.enabled) return Result.failure(IllegalStateException("No backend configured."))
        if (myId == null) return Result.failure(IllegalStateException("Sign in first."))
        return try {
            val rows = withNetworkTimeout {
                Supabase.client.postgrest.rpc("list_messages", buildJsonObject {
                    put("p_conversation_id", conversationId)
                    put("p_limit", limit)
                    put("p_before", before?.let { JsonPrimitive(it) } ?: JsonNull)
                }).decodeList<JsonObject>()
            }
            val parsed = rows.mapNotNull { it.toMessage(conversationId) }
            // Keep chronological order regardless of which direction the server sends.
            val sorted = parsed.withIndex().sortedWith(
                compareBy({ epochMillis(it.value.createdAt) ?: Long.MAX_VALUE }, { it.index })
            ).map { it.value }
            Result.success(sorted)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** Sends a text message into an existing conversation. Returns the created row. */
    suspend fun send(conversationId: String, body: String): Result<ChatMessage?> {
        if (!Supabase.enabled) return Result.failure(IllegalStateException("No backend configured."))
        if (myId == null) return Result.failure(IllegalStateException("Sign in first."))
        val text = body.trim()
        if (text.isEmpty()) return Result.success(null)
        return try {
            val result = withNetworkTimeout {
                Supabase.client.postgrest.rpc("send_to_conversation", buildJsonObject {
                    put("p_conversation_id", conversationId)
                    put("p_body", text)
                    put("p_kind", "text")
                    put("p_media_id", JsonNull)
                })
            }
            val created = runCatchingCancellable {
                result.decodeAsOrNull<JsonElement>()?.let { el ->
                    (el as? JsonObject)?.toMessage(conversationId)
                }
            }.getOrNull()
            // Keep the list's preview and sort order fresh right away.
            refresh()
            Result.success(created)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Starts (or reuses) a direct chat with [recipientId] and sends the first
     * message through `send_message`. Returns the conversation id to open.
     */
    suspend fun sendNew(recipientId: String, body: String): Result<String> {
        if (!Supabase.enabled) return Result.failure(IllegalStateException("No backend configured."))
        if (myId == null) return Result.failure(IllegalStateException("Sign in first."))
        val text = body.trim()
        if (text.isEmpty()) return Result.failure(IllegalArgumentException("Message is empty."))
        return try {
            val result = withNetworkTimeout {
                Supabase.client.postgrest.rpc("send_message", buildJsonObject {
                    put("p_recipient_id", recipientId)
                    put("p_body", text)
                    put("p_kind", "text")
                    put("p_media_id", JsonNull)
                })
            }
            val el = runCatchingCancellable { result.decodeAsOrNull<JsonElement>() }.getOrNull()
            val row = when (el) {
                is JsonObject -> el
                is JsonArray -> el.firstOrNull() as? JsonObject
                else -> null
            }
            val returnedId = row?.str("conversation_id")?.takeIf { it.isNotBlank() }
            refresh()
            val conversationId = returnedId
                ?: _state.value.conversations.firstOrNull { it.otherId == recipientId }?.id
            if (conversationId != null) Result.success(conversationId)
            else Result.failure(IllegalStateException("Message sent, but no conversation came back."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** Marks a conversation read on the server and clears its local unread badge. */
    suspend fun markSeen(conversationId: String, seenMessageId: String? = null): Result<Unit> {
        if (!Supabase.enabled || myId == null) return Result.failure(IllegalStateException("Sign in first."))
        val current = _state.value
        val conv = current.conversations.firstOrNull { it.id == conversationId }
        val newest = seenMessageId ?: conv?.lastMessageId
        if (!newest.isNullOrBlank()) {
            seenMessageIds[conversationId] = newest
        } else if (seenMessageId != null) {
            seenMessageIds.putIfAbsent(conversationId, "")
        }
        // Clear immediately so the dot goes away as soon as the chat opens, even
        // if the server call is slow or the list pull races it.
        val updated = current.conversations.map {
            if (it.id == conversationId && it.unreadCount > 0) it.copy(unreadCount = 0) else it
        }
        if (updated != current.conversations) {
            _state.value = current.copy(
                conversations = updated,
                totalUnread = updated.sumOf { it.unreadCount },
            )
        }
        return runCatchingCancellable {
            withNetworkTimeout {
                Supabase.client.postgrest.rpc("conversation_seen", buildJsonObject {
                    put("p_conversation_id", conversationId)
                })
            }
            Unit
        }
    }

    /** Group title and member count for a group conversation; null for a DM. */
    suspend fun groupInfo(conversationId: String): Result<GroupInfo?> {
        if (!Supabase.enabled || myId == null) return Result.success(null)
        return try {
            Result.success(fetchGroupInfo(conversationId))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun fetchGroupInfo(conversationId: String): GroupInfo? {
        val el = withNetworkTimeout {
            Supabase.client.postgrest.rpc("conversation_group", buildJsonObject {
                put("p_conversation_id", conversationId)
            }).decodeAsOrNull<JsonElement>()
        } ?: return null
        return el.toGroupInfo()
    }

    private fun JsonElement.toGroupInfo(): GroupInfo? = when (this) {
        is JsonNull -> null
        is JsonObject -> {
            val nested = obj("group") ?: obj("conversation") ?: obj("data")
            val title = str("title") ?: str("name") ?: str("group_title") ?: str("group_name")
                ?: str("display_name") ?: str("display_title") ?: str("conversation_title")
                ?: nested?.str("title") ?: nested?.str("name") ?: nested?.str("group_name")
            val membersEl = memberList() ?: nested?.memberList()
            val count = int("member_count") ?: int("members_count") ?: int("participant_count")
                ?: int("num_members") ?: int("count")
                ?: nested?.int("member_count") ?: nested?.int("members_count")
                ?: nested?.int("participant_count") ?: nested?.int("num_members")
                ?: countMembers(membersEl)
            if (title == null && count == null && membersEl == null) {
                if (nested != null && nested !== this) nested.toGroupInfo() else null
            } else GroupInfo(title = title, memberCount = count)
        }
        is JsonArray -> {
            // Could be the list of members, or a one-element list containing the group.
            val first = firstOrNull() as? JsonObject
            if (first != null &&
                (first.str("title") != null || first.str("name") != null ||
                    first.str("group_name") != null || first.str("member_count") != null ||
                    first.obj("group") != null || first.obj("conversation") != null)
            ) first.toGroupInfo() else GroupInfo(memberCount = size)
        }
        else -> null
    }

    /** Members may arrive as an array, a map keyed by user id, or {members:[...]}. */
    private fun countMembers(el: JsonElement?): Int? = when (el) {
        is JsonArray -> el.size
        is JsonObject -> {
            val nested = el.arr("members") ?: el.arr("participants") ?: el.arr("users") ?: el.arr("items")
            nested?.size ?: el.int("count") ?: el.int("member_count") ?: el.size
        }
        else -> null
    }

    private fun JsonObject.memberList(): JsonElement? =
        get("members")?.takeIf { it !is JsonNull }
            ?: get("participants")?.takeIf { it !is JsonNull }
            ?: get("member_list")?.takeIf { it !is JsonNull }
            ?: get("member_ids")?.takeIf { it !is JsonNull }
            ?: get("user_ids")?.takeIf { it !is JsonNull }

    private fun JsonObject.toConversation(): Conversation? {
        val id = str("conversation_id") ?: str("id") ?: str("conversation") ?: return null
        val group = obj("group") ?: obj("conversation_group")
        val other = obj("other") ?: obj("other_user")
        // Some list shapes nest the newest message under last_message (or a 1-row array).
        val last = obj("last_message") ?: obj("last")
            ?: (arr("last_message")?.firstOrNull() as? JsonObject)
        val otherId = str("other_id") ?: str("other_user_id") ?: str("recipient_id")
            ?: other?.str("id") ?: other?.str("user_id")
        val otherUsername = str("other_username") ?: str("other_handle") ?: str("username")
            ?: other?.str("username") ?: other?.str("handle")
        val otherDisplay = str("other_display_name") ?: str("other_name") ?: str("display_name")
            ?: other?.str("display_name") ?: other?.str("name")
        val otherAvatar = str("other_avatar_url") ?: str("avatar_url")
            ?: other?.str("avatar_url")
        val groupId = str("group_id") ?: group?.str("id") ?: group?.str("group_id")
        val groupTitle = str("group_title") ?: str("group_name") ?: str("conversation_title")
            ?: str("display_title") ?: str("title") ?: str("name")
            ?: group?.str("title") ?: group?.str("name")
        val explicitGroup = bool("is_group") == true
        val membersEl = memberList() ?: group?.memberList()
        val isGroup = explicitGroup || groupId != null ||
            (otherId == null && otherUsername == null && (groupTitle != null || membersEl != null || other == null))
        val memberCount = int("member_count") ?: int("group_member_count") ?: int("members_count")
            ?: int("participant_count") ?: int("num_members")
            ?: group?.int("member_count") ?: group?.int("members_count")
            ?: group?.int("participant_count") ?: group?.int("num_members")
            ?: countMembers(membersEl)
        val body = str("last_body") ?: last?.str("body") ?: str("last_message_body")
        val kind = str("last_kind") ?: last?.str("kind") ?: str("last_message_kind")
        val senderId = str("last_sender_id") ?: last?.str("sender_id")
        val senderName = str("last_sender_name") ?: str("last_sender_display_name")
            ?: str("last_sender_username") ?: last?.str("sender_display_name") ?: last?.str("sender_username")
        val lastMessageId = str("last_message_id") ?: last?.str("id")
        val lastAt = str("last_message_at") ?: str("last_created_at") ?: last?.str("created_at")
        val unread = int("unread_count") ?: int("unread") ?: int("unread_messages") ?: 0
        val title = if (isGroup) {
            groupTitle?.takeIf { it.isNotBlank() } ?: "Group chat"
        } else {
            otherDisplay?.takeIf { it.isNotBlank() }
                ?: otherUsername?.takeIf { it.isNotBlank() }
                ?: "Chat"
        }
        return Conversation(
            id = id,
            isGroup = isGroup,
            title = title,
            handle = if (isGroup) null else otherUsername,
            avatarUrl = if (isGroup) null else otherAvatar,
            otherId = if (isGroup) null else otherId,
            lastBody = body,
            lastKind = kind,
            lastSenderId = senderId,
            lastSenderName = senderName,
            lastMessageId = lastMessageId,
            lastMessageAt = lastAt,
            unreadCount = unread.coerceAtLeast(0),
            memberCount = if (isGroup) memberCount else null,
        )
    }

    private fun JsonObject.toMessage(conversationId: String): ChatMessage? {
        val id = str("id") ?: str("message_id") ?: return null
        val senderId = str("sender_id") ?: str("user_id") ?: ""
        val senderUsername = str("sender_username") ?: str("username")
        val senderName = str("sender_display_name") ?: str("sender_name") ?: str("display_name")
            ?: senderUsername
        val removed = str("moderation_removed_at") != null || bool("removed") == true
        return ChatMessage(
            id = id,
            conversationId = str("conversation_id") ?: conversationId,
            senderId = senderId,
            senderUsername = senderUsername,
            senderName = senderName,
            kind = str("kind") ?: "text",
            body = str("body"),
            createdAt = str("created_at") ?: str("sent_at"),
            editedAt = str("edited_at"),
            reactions = parseReactions(get("reactions")),
            removed = removed,
        )
    }

    private fun parseReactions(el: JsonElement?): List<MessageReaction> {
        val arr = el as? JsonArray ?: return emptyList()
        val counts = LinkedHashMap<String, Int>()
        for (item in arr) {
            when (item) {
                is JsonPrimitive -> {
                    val emoji = item.contentOrNull?.takeIf { it.isNotBlank() } ?: continue
                    counts[emoji] = (counts[emoji] ?: 0) + 1
                }
                is JsonObject -> {
                    val emoji = item.str("emoji") ?: item.str("reaction") ?: item.str("content")
                        ?: item.str("kind") ?: item.str("name") ?: continue
                    val n = (item.int("count") ?: item.int("total") ?: 1).coerceAtLeast(1)
                    counts[emoji] = (counts[emoji] ?: 0) + n
                }
                else -> Unit
            }
        }
        return counts.map { MessageReaction(it.key, it.value) }
    }

    private fun epochMillis(iso: String?): Long? {
        if (iso.isNullOrBlank()) return null
        return runCatchingCancellable {
            OffsetDateTime.parse(iso).toInstant().toEpochMilli()
        }.getOrNull()
    }

    private fun JsonObject.str(key: String): String? =
        (get(key)?.takeIf { it !is JsonNull } as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.int(key: String): Int? =
        (get(key) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let {
            it.intOrNull ?: it.contentOrNull?.toIntOrNull()
        }

    private fun JsonObject.bool(key: String): Boolean? =
        (get(key) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let {
            it.booleanOrNull ?: it.contentOrNull?.toBooleanStrictOrNull()
        }

    private fun JsonObject.obj(key: String): JsonObject? = get(key) as? JsonObject

    private fun JsonObject.arr(key: String): JsonArray? = get(key) as? JsonArray
}
