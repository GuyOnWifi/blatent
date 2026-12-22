package com.blatant.latent.data

import kotlinx.serialization.json.put

/** Who may see a session. Chosen per session, never globally. */
enum class Privacy(val wire: String) {
    Private("private"),
    Friends("friends"),
    Group("group");

    companion object {
        fun fromWire(w: String?): Privacy =
            entries.firstOrNull { it.wire == w } ?: Private
    }
}

/**
 * The track attached to a post: the iOS app's `sessions.post_card.song`. [preview] is a
 * public ~30 s audio URL; [startSec]/[lengthSec] are the window the poster picked.
 */
data class Song(
    val id: String,
    val title: String,
    val artist: String,
    val preview: String? = null,
    val artwork: String? = null,
    val link: String? = null,
    val startSec: Double = 0.0,
    val lengthSec: Double = 15.0,
) {
    fun toJson(): kotlinx.serialization.json.JsonObject = kotlinx.serialization.json.buildJsonObject {
        put("id", id); put("title", title); put("artist", artist)
        put("preview", preview); put("artwork", artwork); put("link", link)
        put("start", startSec); put("length", lengthSec)
    }

    companion object {
        fun fromJson(o: kotlinx.serialization.json.JsonObject?): Song? {
            o ?: return null
            fun str(k: String) = (o[k] as? kotlinx.serialization.json.JsonPrimitive)
                ?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content?.takeIf { it.isNotBlank() }
            fun num(k: String) = str(k)?.toDoubleOrNull()
            val title = str("title") ?: return null
            return Song(
                id = str("id").orEmpty(), title = title, artist = str("artist").orEmpty(),
                preview = str("preview"), artwork = str("artwork"), link = str("link"),
                startSec = num("start") ?: 0.0, lengthSec = (num("length") ?: 15.0).coerceAtLeast(1.0),
            )
        }

        fun parse(json: String?): Song? = json?.let {
            runCatching { fromJson(kotlinx.serialization.json.Json.parseToJsonElement(it) as? kotlinx.serialization.json.JsonObject) }.getOrNull()
        }
    }
}

/** One stretch inside a multi-focus session: a `session_tags` row. */
data class SessionFocus(
    val label: String,
    val seconds: Long,
    val order: Int = 0,
)

/**
 * The per-post presentation the iPhone writes into `sessions.post_card`.
 *
 * A `null` flag means the post predates the layout flags, so the card keeps the
 * legacy stamp (focus label, duration, time range) older posts have always had.
 * When the flags are present they are authoritative: the author may have asked
 * for a different stamp, or for none at all.
 */
data class PostCard(
    val showFocus: Boolean? = null,
    val showDuration: Boolean? = null,
    val showTime: Boolean? = null,
    val hidesStamp: Boolean? = null,
    /** Kinds already drawn into the media card itself, e.g. `stamp`. */
    val embeddedKinds: List<String> = emptyList(),
    val stickerCenterX: Float? = null,
    val stickerCenterY: Float? = null,
    val stickerWidthFraction: Float? = null,
) {
    /** True when this row carries layout data from a build that knows the flags. */
    val described: Boolean
        get() = showFocus != null || showDuration != null || showTime != null || hidesStamp != null

    /**
     * The clip card lists a `stamp` overlay: the author placed the stamp on the
     * clip. Native draws these overlays live over the media (they are not burned
     * into the uploaded mp4), so this asks for the stamp rather than hiding it.
     */
    val stampEmbedded: Boolean
        get() = embeddedKinds.any { it.equals("stamp", ignoreCase = true) }
}

/**
 * One slide of a post's carousel: a `media` row. A post can carry its timelapse
 * plus photos the author added, ordered by `position`. [url] is the playable clip
 * for a video and the full picture for an image; [thumbnailUrl] is the poster.
 * [width]/[height] come straight from the row when the uploader recorded them.
 */
data class PostMedia(
    val id: String,
    val kind: Kind,
    val url: String? = null,
    val thumbnailUrl: String? = null,
    val position: Int? = null,
    val width: Int? = null,
    val height: Int? = null,
) {
    enum class Kind { Video, Image }

    val isVideo: Boolean get() = kind == Kind.Video

    /** width / height, or null when the row didn't record a size. */
    val aspect: Float?
        get() = if ((width ?: 0) > 0 && (height ?: 0) > 0) width!!.toFloat() / height!! else null

    companion object {
        /** `media.kind` on the wire; anything else (audio, card renders) is not a slide. */
        fun kindOf(wire: String?): Kind? = when (wire?.lowercase()) {
            "timelapse", "video", "clip" -> Kind.Video
            "image", "photo" -> Kind.Image
            else -> null
        }

        /**
         * Slides in the order the author arranged them: `position` ascending, rows
         * without a position last, and on a tie the clip before photos.
         */
        fun ordered(media: List<PostMedia>): List<PostMedia> =
            media.withIndex().sortedWith(
                compareBy<IndexedValue<PostMedia>> { it.value.position ?: Int.MAX_VALUE }
                    .thenBy { if (it.value.isVideo) 0 else 1 }
                    .thenBy { it.index },
            ).map { it.value }

        /**
         * Whether a slide is drawn letterboxed (whole frame, black bars) rather than
         * cropped to fill the card. Photos always fit; a clip fits once it is known to
         * be sideways (wider than tall). A portrait clip keeps filling the card.
         */
        fun fits(kind: Kind, width: Int?, height: Int?): Boolean {
            if (kind == Kind.Image) return true
            val w = width ?: return false
            val h = height ?: return false
            return w > 0 && h > 0 && w > h
        }
    }
}

/** Someone tagged in a post. */
data class TaggedPerson(
    val handle: String,
    val displayName: String = "",
    val avatarUrl: String? = null,
)

/** A finished stretch of work. The atomic unit of everything in this app. */
data class Session(
    val id: String,
    val startedAtSec: Long,
    val durationSec: Long,
    val tag: String? = null,
    /**
     * [tag]'s server colour (`work_types.color`) as ARGB, when the row carried
     * one. Null means "ask TagColors / the local palette".
     */
    val tagColor: Int? = null,
    /** One line about what you were doing — the backend's `sessions.note`. */
    val note: String? = null,
    val privacy: Privacy = Privacy.Private,
    val videoLocalPath: String? = null,
    val videoRemoteUrl: String? = null,
    val thumbnailLocalPath: String? = null,
    val thumbnailRemoteUrl: String? = null,
    val kudosCount: Int = 0,
    val commentCount: Int = 0,
    val sharedAtSec: Long? = null,
    /**
     * True while this session is a local draft: recorded and kept on this phone
     * but not yet posted. Drafts are never pushed, uploaded or merged into cloud
     * history; posting flips this to false and queues the normal upload.
     */
    val isDraft: Boolean = false,
    /** Attached song, pushed as `post_card.song`. */
    val song: Song? = null,
    /** The tag rows behind [tag], in the order the poster worked them. */
    val focuses: List<SessionFocus> = emptyList(),
    /** How this post wants its stamp drawn, straight from `post_card`. */
    val postCard: PostCard? = null,
    /**
     * People tagged in this post, shown in the "In this post" sheet. Resolved
     * best-effort from the shared backend; empty when there are none (or when
     * the backend has no tagging table reachable from this build).
     */
    val taggedPeople: List<FriendProfile> = emptyList(),
    /**
     * Every slide of the post (timelapse, then added photos), ordered by position.
     * Empty until the media pass fills it; [videoRemoteUrl]/[thumbnailRemoteUrl]
     * still carry the first clip and cover for callers that only want one.
     * Draft/device-local rows include their added photos here as local `file://`
     * image slides (see [SessionPhotos]), so the editor and carousel can render
     * them before the cloud media rows land.
     */
    val media: List<PostMedia> = emptyList(),
    /** Real wall-clock end, epoch seconds; null on older rows (fall back to start + duration). */
    val endedAtSec: Long? = null,
) {
    /** The end to display/push: the stored real end, or start + duration for legacy rows. */
    val endedAtOrFallbackSec: Long
        get() = endedAtSec ?: (startedAtSec + durationSec)
}

/** A person on Latent: your streak, your numbers, your grid. */
data class FriendProfile(
    val id: String,
    val handle: String,
    val displayName: String,
    val avatarUrl: String? = null,
    val bio: String? = null,
    val kudos: Int = 0,
    val friendsCount: Int? = null,
    val allTimeSec: Long? = null,
    val longestSec: Long? = null,
    /** When the account was made (profiles.created_at), epoch seconds. Floors the stats date stepper. */
    val createdAtSec: Long? = null,
)

/**
 * Someone locked in right now. The red-ringed avatars.
 *
 * Holds the server's presence.started_at, not a duration: every clock on screen
 * is `now - startedAtSec` (see [liveElapsedSec]), so Home, Record and Profile
 * agree to the second and never drift across refetches or recompositions.
 * presence has no paused-time column, so a paused session keeps counting, the
 * same as the native clock built off the same row.
 */
data class LiveNowUser(
    val handle: String,
    val displayName: String,
    val avatarUrl: String?,
    val startedAtSec: Long,
) {
    /** Seconds live at [nowSec]. */
    fun elapsedAt(nowSec: Long): Long = liveElapsedSec(startedAtSec, nowSec)
}

/** The one live-clock rule: wall clock minus presence.started_at, never negative. */
fun liveElapsedSec(startedAtSec: Long, nowSec: Long): Long = (nowSec - startedAtSec).coerceAtLeast(0)

/** A comment on a shared session. */
data class FeedComment(
    val id: String,
    val authorHandle: String,
    val authorAvatarUrl: String?,
    val body: String,
    val createdAtSec: Long,
    /** The profile's display name; falls back to the handle when the embed is hidden. */
    val authorDisplayName: String = "",
    val authorId: String = "",
    /** Set when this comment is a reply to another comment in the thread. */
    val parentCommentId: String? = null,
    /** `comment_kudos` count and whether the signed-in user is one of them. */
    val likeCount: Int = 0,
    val likedByMe: Boolean = false,
    /** An inline GIF/image attached to the comment, when the row carries one. */
    val gifUrl: String? = null,
)

/** One row of the study-group leaderboard: hours plus what they were for. */
data class GroupStanding(
    val handle: String,
    val displayName: String,
    val avatarUrl: String?,
    val totalSec: Long,
    val tagSplits: List<Pair<String, Long>>,
    val lockedInNow: Boolean?,
    /** presence.started_at while locked in; tick with [liveElapsedSec]. */
    val liveStartedAtSec: Long?,
)

/** A friend feed card: a shared session with its kudos and comments around it. */
data class FeedItem(
    val session: Session,
    val author: FriendProfile,
    val kudosUsers: List<String>,
    /**
     * Six RGB colours sampled from the actual clip, straight out of the backend's
     * `media.preview` blob (19 bytes: a 1-byte header then 6 x RGB). The video file
     * itself lives in storage only the iPhone app can address, but the colours do
     * travel — so a poster can wear the clip's real palette instead of a hash of
     * its tag. Kept as ARGB ints so the data layer stays free of Compose types.
     */
    val posterColors: List<Int> = emptyList(),
    /** The track attached to the post (`sessions.post_card.song`), when the author picked one. */
    val song: Song? = null,
    /**
     * The first few people behind the kudos, with their faces, for the overlapping
     * avatars beside "Kudos from …". Same order as [kudosUsers]; may be empty even
     * when [kudosUsers] is not (older fallback query had no avatars).
     */
    val kudosers: List<FriendProfile> = emptyList(),
)
