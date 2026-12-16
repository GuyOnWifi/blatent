package com.blatant.latent.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import java.util.Locale
import kotlin.math.roundToInt

/** One tag's style from `rpc/tag_styles_v3`: its label, ARGB colour and server order. */
data class TagStyle(
    val tag: String,
    val colorArgb: Int,
    val order: Int = 0,
)

/**
 * A profile's tag styles, in the order the server returned them. Colours stay
 * ARGB ints so the data layer doesn't depend on Compose; UI callers resolve a
 * colour through `LatentTagPalette.colorFor(tag, styles)` and sort chips with
 * [orderTags].
 */
data class TagStyles(val styles: List<TagStyle> = emptyList()) {
    private val byTag: Map<String, Int> = styles.associate { it.tag to it.colorArgb }
    private val byTagLower: Map<String, Int> = styles.associate { it.tag.lowercase(Locale.ROOT) to it.colorArgb }
    private val rank: Map<String, Int> = styles.withIndex().associate { (i, s) -> s.tag to i }
    private val rankLower: Map<String, Int> = styles.withIndex().associate { (i, s) -> s.tag.lowercase(Locale.ROOT) to i }

    val isEmpty: Boolean get() = styles.isEmpty()

    /** The server colour for [tag] as ARGB, or null to keep the local hash palette. */
    fun argb(tag: String?): Int? {
        if (tag == null) return null
        return byTag[tag] ?: byTagLower[tag.lowercase(Locale.ROOT)]
    }

    /**
     * Orders [tags] by the server's style list, keeping [tags]' order for any
     * tag the server didn't mention.
     */
    fun orderTags(tags: List<String>): List<String> {
        if (styles.isEmpty()) return tags
        return tags.sortedWith(compareBy { tag ->
            rank[tag] ?: rankLower[tag.lowercase(Locale.ROOT)] ?: Int.MAX_VALUE
        })
    }

    /**
     * These styles with [other]'s filling the gaps: a tag already styled here
     * keeps its colour, tags only [other] knows are appended in its order.
     */
    fun mergedWith(other: TagStyles): TagStyles {
        if (other.isEmpty) return this
        if (isEmpty) return other
        val out = LinkedHashMap<String, TagStyle>()
        styles.forEach { out.putIfAbsent(it.tag.lowercase(Locale.ROOT), it) }
        other.styles.forEach { out.putIfAbsent(it.tag.lowercase(Locale.ROOT), it) }
        return TagStyles(out.values.mapIndexed { i, s -> s.copy(order = i) })
    }

    /** [tag] restyled to [argb] (replacing any old colour, keeping its place), or appended. */
    fun with(tag: String, argb: Int): TagStyles {
        val label = tag.trim()
        if (label.isEmpty()) return this
        val key = label.lowercase(Locale.ROOT)
        val existing = styles.indexOfFirst { it.tag.lowercase(Locale.ROOT) == key }
        if (existing >= 0) {
            if (styles[existing].colorArgb == argb) return this
            return TagStyles(styles.toMutableList().also { it[existing] = it[existing].copy(colorArgb = argb) })
        }
        return TagStyles(styles + TagStyle(label, argb, styles.size))
    }

    /** `label\tRRGGBB` lines (alpha kept as AARRGGBB when not opaque), for the Prefs cache. */
    fun encode(): String = styles.joinToString("\n") { "${it.tag.replace('\t', ' ').replace('\n', ' ')}\t${hex(it.colorArgb)}" }

    companion object {
        val Empty = TagStyles()

        /** Reverses [encode]; malformed lines are skipped. */
        fun decode(encoded: String?): TagStyles {
            if (encoded.isNullOrBlank()) return Empty
            val out = LinkedHashMap<String, TagStyle>()
            encoded.lineSequence().forEach { line ->
                val parts = line.split('\t')
                if (parts.size != 2) return@forEach
                val tag = parts[0].trim().takeIf(String::isNotEmpty) ?: return@forEach
                val argb = colorArgb(parts[1]) ?: return@forEach
                out.putIfAbsent(tag, TagStyle(tag, argb, out.size))
            }
            return if (out.isEmpty()) Empty else TagStyles(out.values.toList())
        }

        /**
         * A server colour as opaque-by-default ARGB: `RRGGBB` (the wire form,
         * no '#'), `#RRGGBB`, `AARRGGBB`, short hex, `rgb()` or a palette name.
         * Null/blank/garbage answers null so callers keep the local palette.
         */
        fun colorArgb(raw: String?): Int? = raw?.let { parseColorString(it) }

        /** [colorArgb] for a JSON value (string, number, null). */
        fun colorArgb(element: JsonElement?): Int? = parseColor(element)

        /** `RRGGBB`, or `AARRGGBB` when the colour isn't opaque. */
        fun hex(argb: Int): String =
            if ((argb ushr 24) == 0xFF) String.format(Locale.ROOT, "%06X", argb and 0xFFFFFF)
            else String.format(Locale.ROOT, "%08X", argb)

        private data class RawStyle(val tag: String, val argb: Int, val order: Int?)

        private val TagKeys = listOf(
            "tag", "label", "name", "tag_name", "tag_label", "title", "work_type", "slug",
        )
        private val ColorKeys = listOf(
            "color", "colour", "hex", "color_hex", "hex_color", "colour_hex", "tint", "fill", "accent",
            "foreground", "background", "style",
        )
        private val OrderKeys = listOf(
            "order", "sort_order", "position", "rank", "display_order", "index", "idx", "sort",
        )
        private val WrapperKeys = listOf(
            "tag_styles", "styles", "tags", "data", "items", "rows", "result", "results",
        )

        /**
         * Decodes whichever shape `tag_styles_v3` answers with: an array of
         * `{label, color}` rows, an object wrapping that array, or a
         * `{tag: color}` map. Unknown shapes simply produce [Empty], so the
         * profile falls back to its local palette.
         */
        fun parse(element: JsonElement?): TagStyles {
            val parsed = parseElement(element, 0)
            if (parsed.isEmpty()) return Empty
            val hasExplicitOrder = parsed.any { it.order != null }
            val sorted = if (hasExplicitOrder) {
                parsed.sortedWith(compareBy { it.order ?: Int.MAX_VALUE })
            } else parsed
            val deduped = LinkedHashMap<String, TagStyle>()
            sorted.forEachIndexed { index, raw ->
                deduped.putIfAbsent(raw.tag, TagStyle(raw.tag, raw.argb, index))
            }
            return TagStyles(deduped.values.toList())
        }

        private fun parseElement(element: JsonElement?, depth: Int): List<RawStyle> {
            if (element == null || element is JsonNull || depth > 4) return emptyList()
            if (element is JsonPrimitive) {
                val text = element.contentOrNull?.trim().orEmpty()
                if (text.startsWith("[") || text.startsWith("{")) {
                    return runCatching {
                        parseElement(Json.parseToJsonElement(text), depth + 1)
                    }.getOrDefault(emptyList())
                }
                return emptyList()
            }
            if (element is JsonArray) {
                return element.flatMap { item ->
                    if (item is JsonObject) parseObjectRow(item) else parseElement(item, depth + 1)
                }
            }
            if (element !is JsonObject) return emptyList()

            // A single style row.
            val singleTag = extractTag(element)
            val singleColor = extractColor(element)
            if (singleTag != null && singleColor != null) {
                return listOf(RawStyle(singleTag, singleColor, extractOrder(element)))
            }

            // An object wrapping the list/map of styles.
            for (key in WrapperKeys) {
                val nested = element[key] ?: continue
                if (nested is JsonArray || nested is JsonObject) {
                    val styles = parseElement(nested, depth + 1)
                    if (styles.isNotEmpty()) return styles
                }
            }

            // A map of tag label -> colour or style object.
            val out = mutableListOf<RawStyle>()
            element.forEach { (key, value) ->
                if (key in WrapperKeys || key in TagKeys || key in ColorKeys) return@forEach
                if (value is JsonObject) {
                    val color = extractColor(value)
                    if (color != null) out += RawStyle(key, color, extractOrder(value))
                } else {
                    val color = parseColor(value) ?: return@forEach
                    out += RawStyle(key, color, null)
                }
            }
            return out
        }

        private fun parseObjectRow(row: JsonObject): List<RawStyle> {
            val tag = extractTag(row) ?: return parseElement(row, 1)
            val color = extractColor(row) ?: return emptyList()
            return listOf(RawStyle(tag, color, extractOrder(row)))
        }

        private fun extractTag(obj: JsonObject): String? {
            for (key in TagKeys) {
                val value = obj[key] ?: continue
                val tag = when (value) {
                    is JsonPrimitive -> value.contentOrNull
                    is JsonObject -> extractTag(value)
                    else -> null
                }?.trim()
                if (!tag.isNullOrBlank()) return tag
            }
            return null
        }

        private fun extractColor(obj: JsonObject): Int? {
            for (key in ColorKeys) {
                parseColor(obj[key])?.let { return it }
            }
            obj["value"]?.let { value ->
                if (value is JsonPrimitive && value.isString) parseColor(value)?.let { return it }
            }
            // Some RPCs flatten the colour channels into the row itself.
            parseChannelObject(obj)?.let { return it }
            return null
        }

        private fun extractOrder(obj: JsonObject): Int? {
            obj["style"]?.let { if (it is JsonObject) extractOrder(it)?.let { order -> return order } }
            for (key in OrderKeys) {
                val value = obj[key] ?: continue
                if (value is JsonPrimitive) {
                    val text = value.contentOrNull ?: continue
                    text.trim().toIntOrNull()?.let { return it }
                    text.trim().toDoubleOrNull()?.let { return it.roundToInt() }
                }
            }
            return null
        }

        private fun parseColor(element: JsonElement?): Int? {
            if (element == null || element is JsonNull) return null
            return when (element) {
                is JsonPrimitive -> {
                    if (element.isString) {
                        parseColorString(element.contentOrNull.orEmpty())
                    } else {
                        element.longOrNull?.let { number ->
                            if (number > 0xFFFFFFL) number.toInt()
                            else (0xFF000000L or number).toInt()
                        } ?: parseColorString(element.contentOrNull.orEmpty())
                    }
                }
                is JsonObject -> {
                    for (key in ColorKeys) {
                        parseColor(element[key])?.let { return it }
                    }
                    parseChannelObject(element) ?: run {
                        element["value"]?.let { value ->
                            if (value is JsonPrimitive && value.isString) parseColorString(value.contentOrNull.orEmpty()) else null
                        }
                    }
                }
                is JsonArray -> {
                    if (element.size >= 3) {
                        val channels = element.take(4).map { part ->
                            (part as? JsonPrimitive)?.contentOrNull?.trim()?.toFloatOrNull()
                        }
                        if (channels.take(3).all { it != null }) {
                            val r = channels[0]!!.roundToInt().coerceIn(0, 255)
                            val g = channels[1]!!.roundToInt().coerceIn(0, 255)
                            val b = channels[2]!!.roundToInt().coerceIn(0, 255)
                            val a = channels.getOrNull(3)?.let { alpha ->
                                if (alpha <= 1f) (alpha * 255f).roundToInt() else alpha.roundToInt()
                            } ?: 255
                            argb(a.coerceIn(0, 255), r, g, b)
                        } else null
                    } else null
                }
            }
        }

        private fun parseChannelObject(obj: JsonObject): Int? {
            fun channel(vararg keys: String): Float? {
                for (key in keys) {
                    val value = obj[key] as? JsonPrimitive ?: continue
                    val text = value.contentOrNull?.trim() ?: continue
                    text.toFloatOrNull()?.let { return it }
                }
                return null
            }
            val r = channel("r", "red") ?: return null
            val g = channel("g", "green") ?: return null
            val b = channel("b", "blue") ?: return null
            val a = channel("a", "alpha", "opacity")?.let { alpha ->
                if (alpha <= 1f) (alpha * 255f).roundToInt() else alpha.roundToInt()
            } ?: 255
            return argb(a.coerceIn(0, 255), r.roundToInt().coerceIn(0, 255), g.roundToInt().coerceIn(0, 255), b.roundToInt().coerceIn(0, 255))
        }

        private fun parseColorString(raw: String): Int? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val lower = trimmed.lowercase(Locale.ROOT)
            val normalized = lower.filter { it.isLetterOrDigit() }
            NamedColors[lower]?.let { return it }
            NamedColors[normalized]?.let { return it }

            if (lower.startsWith("rgb")) {
                val open = lower.indexOf('(')
                val close = lower.lastIndexOf(')')
                if (open >= 0 && close > open) {
                    val parts = lower.substring(open + 1, close).split(',').map { it.trim() }
                    if (parts.size >= 3) {
                        fun channel(text: String): Int? {
                            val value = text.toFloatOrNull() ?: return null
                            return if (text.endsWith("%")) {
                                (value * 255f / 100f).roundToInt().coerceIn(0, 255)
                            } else value.roundToInt().coerceIn(0, 255)
                        }
                        val r = channel(parts[0])
                        val g = channel(parts[1])
                        val b = channel(parts[2])
                        if (r != null && g != null && b != null) {
                            val alpha = parts.getOrNull(3)?.let { part ->
                                val value = part.toFloatOrNull() ?: return@let 255
                                if (part.endsWith("%")) (value * 255f / 100f).roundToInt().coerceIn(0, 255)
                                else if (value <= 1f) (value * 255f).roundToInt().coerceIn(0, 255)
                                else value.roundToInt().coerceIn(0, 255)
                            } ?: 255
                            return argb(alpha, r, g, b)
                        }
                    }
                }
            }

            var hex = trimmed
            if (hex.startsWith("#")) hex = hex.substring(1)
            if (hex.startsWith("0x", ignoreCase = true)) hex = hex.substring(2)
            val isHex = hex.isNotEmpty() && hex.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }
            if (isHex) {
                when (hex.length) {
                    3 -> {
                        val expanded = hex.map { "$it$it" }.joinToString("")
                        return (0xFF000000L or expanded.toLong(16)).toInt()
                    }
                    4 -> {
                        val expanded = hex.map { "$it$it" }.joinToString("")
                        return expanded.toLong(16).toInt()
                    }
                    6 -> return (0xFF000000L or hex.toLong(16)).toInt()
                    8 -> return hex.toLong(16).toInt()
                }
            }
            trimmed.toLongOrNull()?.let { number ->
                return if (number > 0xFFFFFFL) number.toInt() else (0xFF000000L or number).toInt()
            }
            return null
        }

        private fun argb(a: Int, r: Int, g: Int, b: Int): Int =
            (a shl 24) or (r shl 16) or (g shl 8) or b

        private val NamedColors: Map<String, Int> = mapOf(
            // Latent's palette names.
            "clay" to 0xFFC9704A.toInt(),
            "plum" to 0xFF8A6FB8.toInt(),
            "sage" to 0xFF8FAE72.toInt(),
            "butter" to 0xFFE8C95F.toInt(),
            "slate" to 0xFF6E8CA8.toInt(),
            "rose" to 0xFFC4677E.toInt(),
            // Common backend colour words.
            "purple" to 0xFF9B6FB8.toInt(),
            "violet" to 0xFF8A6FB8.toInt(),
            "lavender" to 0xFFB19CD9.toInt(),
            "lilac" to 0xFFC8A2C8.toInt(),
            "mauve" to 0xFFB784A7.toInt(),
            "magenta" to 0xFFC84B9E.toInt(),
            "pink" to 0xFFD07A9B.toInt(),
            "green" to 0xFF8FAE72.toInt(),
            "mint" to 0xFF8FCFA8.toInt(),
            "emerald" to 0xFF4FA77A.toInt(),
            "teal" to 0xFF4F9D9D.toInt(),
            "cyan" to 0xFF6BC5D2.toInt(),
            "sky" to 0xFF7DB7D9.toInt(),
            "blue" to 0xFF6E8CA8.toInt(),
            "indigo" to 0xFF6A6FB0.toInt(),
            "yellow" to 0xFFE8C95F.toInt(),
            "gold" to 0xFFD9B44A.toInt(),
            "amber" to 0xFFD99A4A.toInt(),
            "mustard" to 0xFFC9A33F.toInt(),
            "orange" to 0xFFD9824A.toInt(),
            "coral" to 0xFFD9705A.toInt(),
            "red" to 0xFFE05A5A.toInt(),
            "brown" to 0xFFA07855.toInt(),
            "grey" to 0xFF8C8880.toInt(),
            "gray" to 0xFF8C8880.toInt(),
            "white" to 0xFFF7F3EA.toInt(),
            "black" to 0xFF0E0D0C.toInt(),
        )
    }
}
