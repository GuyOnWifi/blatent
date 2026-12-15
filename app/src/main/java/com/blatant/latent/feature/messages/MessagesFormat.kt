package com.blatant.latent.feature.messages

import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One-line preview under a conversation's name, matching the kind of the last message. */
internal fun conversationPreview(conv: Conversation, myId: String?): String {
    val hasLast = conv.lastMessageId != null || !conv.lastBody.isNullOrBlank() ||
        !conv.lastKind.isNullOrBlank()
    if (!hasLast) return "No messages yet"
    val fromMe = conv.lastSenderId != null && conv.lastSenderId == myId
    val kind = conv.lastKind?.lowercase(Locale.US).orEmpty()
    val body = conv.lastBody?.trim().orEmpty()
    val base = when (kind) {
        "nudge" -> if (fromMe) "You nudged them" else "Nudged you"
        "image", "photo", "picture" ->
            if (fromMe) "You sent a photo" else "Sent a photo"
        "video", "clip" ->
            if (fromMe) "You sent a video" else "Sent a video"
        "gif" -> if (fromMe) "You sent a GIF" else "Sent a GIF"
        "voice", "audio" -> if (fromMe) "You sent a voice note" else "Sent a voice note"
        "file" -> if (fromMe) "You sent a file" else "Sent a file"
        else -> body.takeIf { it.isNotEmpty() }
            ?: if (fromMe) "You sent a message" else "New message"
    }
    return when {
        fromMe && !base.startsWith("You") -> "You: $base"
        conv.isGroup && !fromMe && !base.startsWith("You") -> {
            val name = conv.lastSenderName?.takeIf { it.isNotBlank() }
            if (name != null) "$name: $base" else base
        }
        else -> base
    }
}

/** "now", "4m", "21h", "3d", "2w", or "Dec 3" for older conversations. */
internal fun relativeShort(iso: String?): String {
    val instant = parseInstant(iso) ?: return ""
    val now = System.currentTimeMillis()
    val diff = (now - instant.toEpochMilli()).coerceAtLeast(0L)
    return when {
        diff < 60_000L -> "now"
        diff < 3_600_000L -> "${diff / 60_000L}m"
        diff < 86_400_000L -> "${diff / 3_600_000L}h"
        diff < 7 * 86_400_000L -> "${diff / 86_400_000L}d"
        diff < 14 * 86_400_000L -> "1w"
        else -> DateTimeFormatter.ofPattern("MMM d", Locale.US)
            .format(instant.atZone(ZoneId.systemDefault()))
    }
}

/** A bubble timestamp: "9:54 PM" today, "Dec 3, 9:54 PM" this year, date+year older. */
internal fun chatTime(iso: String?): String {
    val instant = parseInstant(iso) ?: return ""
    val zoned = instant.atZone(ZoneId.systemDefault())
    val today = LocalDate.now(zoned.zone)
    val date = zoned.toLocalDate()
    // Lowercase am/pm, like the rest of the app (9:50 pm).
    return when {
        date == today -> DateTimeFormatter.ofPattern("h:mm a", Locale.US).format(zoned)
        date.year == today.year -> DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.US).format(zoned)
        else -> DateTimeFormatter.ofPattern("MMM d yyyy, h:mm a", Locale.US).format(zoned)
    }.lowercase(Locale.US)
}

internal fun messageText(msg: ChatMessage): String {
    if (msg.removed) return "Message removed"
    val body = msg.body?.trim().orEmpty()
    return when (msg.kind.lowercase(Locale.US)) {
        "nudge" -> "👋 " + body.ifEmpty { "Nudged you" }
        "image", "photo", "picture" -> "📷 Photo" + if (body.isNotEmpty()) " · $body" else ""
        "video", "clip" -> "🎬 Video" + if (body.isNotEmpty()) " · $body" else ""
        "gif" -> if (body.isNotEmpty()) body else "GIF"
        "voice", "audio" -> "🎙 Voice note"
        "file" -> "📎 " + body.ifEmpty { "File" }
        else -> body
    }
}

internal fun friendlyMessageError(e: Throwable): String {
    val m = e.message.orEmpty().lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
    return when {
        m.isBlank() -> "Couldn't reach Latent. Try again."
        m.length > 120 -> "Couldn't do that. Try again."
        else -> m.replaceFirstChar { it.uppercase() }.let { if (it.endsWith('.')) it else "$it." }
    }
}

internal fun initialOf(title: String): String =
    title.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"

private fun parseInstant(iso: String?): Instant? {
    if (iso.isNullOrBlank()) return null
    return runCatching { OffsetDateTime.parse(iso).toInstant() }.getOrNull()
}
