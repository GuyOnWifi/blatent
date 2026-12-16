package com.blatant.latent.data

import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.data.remote.withNetworkTimeout
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull

/** A public study group from `rpc/public_groups_v2`. */
data class PublicGroup(
    val id: String,
    val name: String,
    val subject: String? = null,
    /** `banner_colors`, top-left to bottom-right, as ARGB. Empty: use the local banner. */
    val bannerColors: List<Int> = emptyList(),
    val memberCount: Int? = null,
)

object PublicGroups {

    /** Null when the RPC is unreachable (so the UI can keep its copy). */
    suspend fun fetch(): List<PublicGroup>? {
        if (!Supabase.enabled) return null
        return runCatching {
            withNetworkTimeout {
                parse(Supabase.client.postgrest.rpc("public_groups_v2", buildJsonObject {}).decodeAsOrNull<JsonElement>())
            }
        }.getOrNull()
    }

    /** Rows (or `{groups: [...]}`) into groups; rows without a name are skipped. */
    fun parse(element: JsonElement?): List<PublicGroup> {
        val rows: List<JsonObject> = when (element) {
            is JsonArray -> element.filterIsInstance<JsonObject>()
            is JsonObject -> listOf("groups", "data", "rows", "items")
                .firstNotNullOfOrNull { (element[it] as? JsonArray)?.filterIsInstance<JsonObject>() }
                ?: listOf(element)
            else -> emptyList()
        }
        return rows.mapIndexedNotNull { i, row ->
            val name = row.text("name")?.takeIf(String::isNotBlank) ?: return@mapIndexedNotNull null
            PublicGroup(
                id = row.text("id") ?: row.text("group_id") ?: "group-$i",
                name = name,
                subject = row.text("subject")?.takeIf(String::isNotBlank),
                bannerColors = bannerColors(row["banner_colors"]),
                memberCount = row.text("member_count")?.toDoubleOrNull()?.toInt()
                    ?: row.text("members")?.toDoubleOrNull()?.toInt(),
            )
        }
    }

    /**
     * `banner_colors`: a JSON list of hex strings (no '#'), tolerating a
     * stringified list or a Postgres `{a,b}` array literal. Unparseable entries
     * are dropped; nulls are skipped.
     */
    fun bannerColors(element: JsonElement?): List<Int> = when (element) {
        null, is JsonNull -> emptyList()
        is JsonArray -> element.mapNotNull { TagStyles.colorArgb(it) }
        is JsonPrimitive -> {
            val text = element.contentOrNull?.trim().orEmpty()
            when {
                text.startsWith("[") -> runCatching { bannerColors(Json.parseToJsonElement(text)) }.getOrDefault(emptyList())
                text.startsWith("{") && text.endsWith("}") ->
                    text.substring(1, text.length - 1).split(',')
                        .mapNotNull { TagStyles.colorArgb(it.trim().trim('"')) }
                else -> listOfNotNull(TagStyles.colorArgb(text))
            }
        }
        is JsonObject -> emptyList()
    }

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
}
