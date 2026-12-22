package com.blatant.latent.data

/**
 * Pure draft rules shared by the repository, the upload paths and the Drafts
 * sheet. Drafts are phone-local until posted: they never enter the push queue,
 * the media upload, the launch backfill or history sync, and posting only flips
 * the draft flag (which then marks the row dirty for the normal upload).
 */
object DraftRules {

    /** Unposted sessions, newest first, for the Drafts sheet. */
    fun visibleDrafts(sessions: List<Session>): List<Session> =
        sessions.filter { it.isDraft }.sortedByDescending { it.startedAtSec }

    /** Posted sessions: the only ones allowed in the history/stats surfaces. */
    fun posted(sessions: List<Session>): List<Session> =
        sessions.filter { !it.isDraft }

    /** A row is pushed to Supabase only once it has been posted. */
    fun pushable(rowIsDraft: Boolean): Boolean = !rowIsDraft

    /**
     * Media uploads are allowed for posted rows. `null` means this device has
     * no local row for the id (the caller already established ownership).
     */
    fun uploadAllowed(localIsDraft: Boolean?): Boolean = localIsDraft != true

    /**
     * Cloud history only inserts ids this device has no local row for. Local
     * drafts count as present, so sync can never overwrite or delete them.
     */
    fun shouldInsertHistoryRow(localIds: Set<String>, remoteId: String): Boolean =
        remoteId !in localIds

    fun historyInsertIds(localIds: Set<String>, remoteIds: List<String>): List<String> =
        remoteIds.filter { shouldInsertHistoryRow(localIds, it) }

    /**
     * Launch backfill uploads posted local media, never drafts: a local clip,
     * attached photos, or both. Photo-only sessions (including ones whose clip
     * was removed) must still retry their photos after a failed upload/relaunch.
     */
    fun backfillClips(sessions: List<Session>): List<Session> =
        sessions.filter { s ->
            !s.isDraft && (
                !s.videoLocalPath.isNullOrBlank() ||
                    s.media.any { SessionPhotos.isLocalPhoto(it) }
                )
        }
}
