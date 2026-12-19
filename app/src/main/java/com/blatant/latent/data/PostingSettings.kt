package com.blatant.latent.data

import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.data.remote.runCatchingCancellable
import com.blatant.latent.data.remote.withNetworkTimeout
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** One row of the shared `posting_settings` table (best effort, may have blank columns). */
data class PostingSettings(
    val audience: Privacy? = null,
    val groupIds: List<String> = emptyList(),
    val withFriends: Boolean? = null,
)

object PostingSettingsRepository {

    /**
     * Reads the account's posting default from `posting_settings`:
     * select audience, group_ids, with_friends limit 1. Returns null when signed
     * out, offline, or the table isn't reachable.
     */
    suspend fun fetch(): PostingSettings? {
        if (!Supabase.enabled) return null
        val signedIn = runCatchingCancellable { Supabase.client.auth.currentUserOrNull() }.getOrNull() ?: return null
        if (signedIn.id.isBlank()) return null
        return runCatchingCancellable {
            withNetworkTimeout {
                Supabase.client.from("posting_settings")
                    .select(Columns.raw("audience, group_ids, with_friends")) {
                        limit(1)
                    }
                    .decodeList<JsonObject>()
                    .firstOrNull()
                    ?.let(::parse)
            }
        }.getOrNull()
    }

    fun parse(row: JsonObject): PostingSettings = PostingSettings(
        audience = parseAudience(row.str("audience")),
        groupIds = parseGroupIds(row["group_ids"]),
        withFriends = parseBool(row["with_friends"]),
    )

    /** Server default if present and usable, otherwise the current local default. */
    suspend fun defaultAudience(fallback: Privacy): Privacy =
        resolveAudience(fetch(), fallback)

    fun resolveAudience(settings: PostingSettings?, fallback: Privacy): Privacy {
        settings ?: return fallback
        settings.audience?.let { return it }
        if (settings.withFriends == true) return Privacy.Friends
        if (settings.groupIds.isNotEmpty()) return Privacy.Group
        return fallback
    }

    private fun parseAudience(raw: String?): Privacy? = when (raw?.trim()?.lowercase()) {
        "private", "only_me", "only me", "only_you", "only you", "just_me", "just me", "me", "self" -> Privacy.Private
        "friends", "friend", "close_friends" -> Privacy.Friends
        "group", "groups", "study_group", "study_groups" -> Privacy.Group
        else -> null
    }

    private fun parseGroupIds(element: JsonElement?): List<String> = when (element) {
        null, is JsonNull -> emptyList()
        is JsonArray -> element.mapNotNull { item ->
            (item as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.takeIf { it.isNotBlank() }
        }
        is JsonPrimitive -> {
            val text = element.contentOrNull?.trim().orEmpty()
            when {
                text.isBlank() -> emptyList()
                text.startsWith("[") -> {
                    runCatching {
                        (kotlinx.serialization.json.Json.parseToJsonElement(text) as? JsonArray)
                            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }
                            .orEmpty()
                    }.getOrDefault(emptyList())
                }
                text.startsWith("{") && text.endsWith("}") -> text.substring(1, text.length - 1)
                    .split(',')
                    .map { it.trim().trim('"') }
                    .filter(String::isNotBlank)
                else -> listOf(text)
            }
        }
        else -> emptyList()
    }

    private fun parseBool(element: JsonElement?): Boolean? {
        val primitive = element as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        return primitive.booleanOrNull ?: primitive.contentOrNull?.toBooleanStrictOrNull()
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
}
