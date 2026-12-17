package com.blatant.latent.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.util.Locale

/** One row of the user's server `work_types` table, as the native app stores a tag. */
data class TagType(
    val label: String,
    /** Six hex digits, no '#', lowercase, e.g. `c9704a`. */
    val color: String,
    val symbol: String = TagSync.SYMBOL,
    val sortOrder: Int = 0,
    val isPrivate: Boolean = false,
    val archivedAt: String? = null,
    val deletedAt: String? = null,
) {
    val isCatchAll: Boolean get() = TagSync.isCatchAll(label)
    val argb: Int get() = TagStyles.colorArgb(color) ?: 0xFF6E8CA8.toInt()
}

/**
 * Pure tag rules shared by the picker, the local cache and the server sync:
 * wire payloads, parsing `work_types`, and the merge that never loses a server
 * tag to an empty or stale local list.
 */
object TagSync {
    const val CATCH_ALL_LABEL = "Other"
    const val SYMBOL = "tag.fill"

    /** The six native swatches, as wire hex (no '#'). */
    val PALETTE: List<String> = listOf(
        "c9704a", "8a6fb8", "8fae72", "e8c95f", "6e8ca8", "c4677e",
    )
    const val DEFAULT_COLOR = "6e8ca8"

    fun isCatchAll(label: String?): Boolean =
        label?.trim()?.equals(CATCH_ALL_LABEL, ignoreCase = true) == true

    /** A tag label as Prefs stores it (commas delimit its tag list). */
    fun cleanLabel(raw: String): String = raw.replace(',', ' ').trim()

    /** Always six hex digits without '#': opaque server form, lowercase. */
    fun wireColor(raw: String?): String {
        val argb = TagStyles.colorArgb(raw) ?: return DEFAULT_COLOR
        return String.format(Locale.ROOT, "%06x", argb and 0xFFFFFF)
    }

    data class WorkTypeSet(
        /** Active tags, ordered by `sort_order`. */
        val active: List<TagType> = emptyList(),
        /** Labels the server already deleted or archived; stale local copies must not return. */
        val retiredLabels: Set<String> = emptySet(),
    )

    /** Parses `GET /rest/v1/work_types` rows (`deleted_at` tombstones included). */
    fun parseWorkTypes(element: JsonElement?): WorkTypeSet {
        val rows: List<JsonObject> = when (element) {
            is JsonArray -> element.filterIsInstance<JsonObject>()
            is JsonObject -> listOf("work_types", "rows", "data", "items")
                .firstNotNullOfOrNull { (element[it] as? JsonArray)?.filterIsInstance<JsonObject>() }
                ?: listOf(element)
            else -> emptyList()
        }
        val active = ArrayList<TagType>()
        val retired = HashSet<String>()
        rows.forEachIndexed { index, row ->
            val label = row.str("label")?.let(::cleanLabel)?.takeIf(String::isNotEmpty) ?: return@forEachIndexed
            val deleted = row.str("deleted_at")?.takeIf(String::isNotBlank)
            val archived = row.str("archived_at")?.takeIf(String::isNotBlank)
            if (deleted != null || archived != null) {
                retired += label.lowercase(Locale.ROOT)
                return@forEachIndexed
            }
            active += TagType(
                label = label,
                color = wireColor(row.str("color")),
                symbol = SYMBOL,
                sortOrder = row.num("sort_order") ?: index,
                isPrivate = row.bool("is_private") ?: false,
                archivedAt = archived,
                deletedAt = deleted,
            )
        }
        val ordered = active.sortedWith(compareBy { it.sortOrder })
        val deduped = LinkedHashMap<String, TagType>()
        ordered.forEach { tag ->
            deduped.putIfAbsent(tag.label.lowercase(Locale.ROOT), tag)
            if (tag.label.lowercase(Locale.ROOT) in retired) deduped.remove(tag.label.lowercase(Locale.ROOT))
        }
        return WorkTypeSet(
            active = deduped.values.mapIndexed { i, tag -> tag.copy(sortOrder = i) },
            retiredLabels = retired,
        )
    }

    /**
     * Server tags always win their place and colour. Local labels the server
     * doesn't know are appended (with palette colours); labels the server
     * tombstoned or archived are never resurrected. An empty server answer
     * leaves local tags intact, an empty local list leaves every server tag.
     */
    fun merge(localLabels: List<String>, server: WorkTypeSet): List<TagType> {
        val out = LinkedHashMap<String, TagType>()
        server.active.forEach { tag ->
            val clean = cleanLabel(tag.label)
            if (clean.isEmpty()) return@forEach
            out.putIfAbsent(clean.lowercase(Locale.ROOT), tag.copy(label = clean, color = wireColor(tag.color)))
        }
        val retired = server.retiredLabels.mapTo(HashSet()) { it.lowercase(Locale.ROOT) }
        localLabels.forEach { raw ->
            val clean = cleanLabel(raw)
            if (clean.isEmpty()) return@forEach
            val key = clean.lowercase(Locale.ROOT)
            if (key in out || key in retired) return@forEach
            out[key] = TagType(
                label = clean,
                color = PALETTE[out.size % PALETTE.size],
                sortOrder = out.size,
            )
        }
        return out.values.mapIndexed { i, tag -> tag.copy(sortOrder = i) }
    }

    /** Case-insensitive key for comparing tag labels. */
    fun labelKey(label: String): String = cleanLabel(label).lowercase(Locale.ROOT)

    /**
     * Rows that may be sent to `push_tag_set`: tags that came from the server
     * plus any tag the user is explicitly creating or editing right now.
     * Local-only labels stay on this device.
     */
    fun pushableRows(
        rows: List<TagType>,
        serverLabels: Set<String>,
        extraLabels: Set<String> = emptySet(),
    ): List<TagType> {
        val allowed = HashSet<String>()
        serverLabels.forEach { key -> labelKey(key).takeIf(String::isNotEmpty)?.let(allowed::add) }
        extraLabels.forEach { key -> labelKey(key).takeIf(String::isNotEmpty)?.let(allowed::add) }
        return rows.filter { labelKey(it.label) in allowed }
    }

    /** `push_tag_set` body: all rows on create/reorder, one row on edit. */
    fun pushTagSetArgs(rows: List<TagType>): JsonObject = buildJsonObject {
        put("rows", JsonArray(rows.map { row ->
            buildJsonObject {
                put("label", cleanLabel(row.label))
                put("color", wireColor(row.color))
                put("symbol", SYMBOL)
                put("sort_order", row.sortOrder)
                put("is_private", row.isPrivate)
            }
        }))
    }

    fun renameTagArgs(oldLabel: String, newLabel: String): JsonObject = buildJsonObject {
        put("old_label", cleanLabel(oldLabel))
        put("new_label", cleanLabel(newLabel))
    }

    fun reassignDeletedTagArgs(deadLabel: String, catchAllLabel: String = CATCH_ALL_LABEL): JsonObject = buildJsonObject {
        put("dead_label", cleanLabel(deadLabel))
        put("catch_all_label", cleanLabel(catchAllLabel))
    }

    fun tombstoneTagsArgs(labels: List<String>): JsonObject = buildJsonObject {
        putJsonArray("labels") { labels.forEach { add(JsonPrimitive(cleanLabel(it))) } }
    }

    /** Remaining rows for a delete, reindexed; null refuses Other/unknown/stale deletes. */
    fun remainingAfterDelete(tags: List<TagType>, deadLabel: String): List<TagType>? {
        val dead = cleanLabel(deadLabel)
        if (dead.isEmpty() || isCatchAll(dead)) return null
        val match = tags.indexOfFirst { it.label.equals(dead, ignoreCase = true) }
        if (match < 0) return null
        return tags.filterIndexed { i, _ -> i != match }
            .mapIndexed { i, tag -> tag.copy(sortOrder = i) }
    }

    /**
     * Applies a new order without ever dropping a tag the stale UI didn't send:
     * unknown names are ignored and any omitted tag stays appended at the end.
     */
    fun reorder(tags: List<TagType>, orderedLabels: List<String>): List<TagType> {
        val byKey = tags.associateBy { it.label.lowercase(Locale.ROOT) }
        val out = ArrayList<TagType>(tags.size)
        val seen = HashSet<String>()
        orderedLabels.forEach { raw ->
            val key = cleanLabel(raw).lowercase(Locale.ROOT)
            if (key.isNotEmpty() && seen.add(key)) byKey[key]?.let { out += it }
        }
        tags.forEach { tag ->
            if (seen.add(tag.label.lowercase(Locale.ROOT))) out += tag
        }
        return out.mapIndexed { i, tag -> tag.copy(sortOrder = i) }
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.trim()

    private fun JsonObject.num(key: String): Int? {
        val p = this[key] as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        return p.intOrNull ?: p.contentOrNull?.trim()?.toDoubleOrNull()?.toInt()
    }

    private fun JsonObject.bool(key: String): Boolean? {
        val p = this[key] as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        return p.booleanOrNull ?: when (p.contentOrNull?.trim()?.lowercase(Locale.ROOT)) {
            "t", "true", "1", "yes" -> true
            "f", "false", "0", "no" -> false
            else -> null
        }
    }
}

