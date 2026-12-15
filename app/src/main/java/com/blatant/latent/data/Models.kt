package com.blatant.latent.data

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

/** A finished stretch of work. The atomic unit of everything in this app. */
data class Session(
    val id: String,
    val startedAtSec: Long,
    val durationSec: Long,
    val tag: String? = null,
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
)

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
)

/** Someone locked in right now. The red-ringed avatars. */
data class LiveNowUser(
    val handle: String,
    val displayName: String,
    val avatarUrl: String?,
    val elapsedSec: Long,
)

/** A comment on a shared session. */
data class FeedComment(
    val id: String,
    val authorHandle: String,
    val authorAvatarUrl: String?,
    val body: String,
    val createdAtSec: Long,
)

/** One row of the study-group leaderboard: hours plus what they were for. */
data class GroupStanding(
    val handle: String,
    val displayName: String,
    val avatarUrl: String?,
    val totalSec: Long,
    val tagSplits: List<Pair<String, Long>>,
    val lockedInNow: Boolean?,
    val elapsedSec: Long?,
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
    val songTitle: String? = null,
    val songArtist: String? = null,
)