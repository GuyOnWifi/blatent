package com.blatant.latent.data

/**
 * Pure default choices for the Save session screen.
 */
object SessionDefaults {

    /**
     * The tag a session should start with on the Save session screen.
     *
     * Honours a tag already chosen on [current] and never overrides it. Otherwise
     * uses the tag of the most recently started *other* session (synced history
     * is part of [allSessions]), falling back to the first available tag. A most
     * recent other session without a tag also falls back to the first tag.
     */
    fun defaultTag(
        current: Session,
        allSessions: List<Session>,
        availableTags: List<String>,
    ): String? {
        current.tag?.takeIf { it.isNotBlank() }?.let { return it }
        val latestOther = allSessions
            .asSequence()
            .filter { it.id != current.id }
            .maxWithOrNull(compareBy<Session> { it.startedAtSec }.thenBy { it.id })
        val latestTag = latestOther?.tag?.takeIf { it.isNotBlank() }
        return latestTag ?: availableTags.firstOrNull { it.isNotBlank() }
    }
}
