package com.blatant.latent.feature.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.blatant.latent.data.FriendProfile
import com.blatant.latent.data.Session
import com.blatant.latent.data.SessionRepository
import com.blatant.latent.data.SocialRepository
import com.blatant.latent.data.StatsRepository
import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.data.local.ProfileRow
import com.blatant.latent.data.remote.Supabase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Everything the profile page draws. Numbers are already resolved; the UI just formats. */
data class ProfileUi(
    val isMe: Boolean,
    val handle: String,
    val displayName: String = "",
    val avatarUrl: String? = null,
    val bio: String? = null,
    val kudos: Int = 0,
    val friendsCount: Int? = null,
    val allTimeSec: Long = 0,
    val longestSec: Long = 0,
    val sessions: List<Session> = emptyList(),
    val loading: Boolean = true,
    /** Set when a friend's page can't be filled: says why, honestly. */
    val emptyReason: String? = null,
)

/**
 * One view model for both pages. handle == null is you: Room is the truth, the
 * "me" row in the profiles table holds your name and bio. Otherwise it's a friend:
 * the Room cache paints first, Supabase replaces it when it answers.
 */
class ProfileViewModel(private val handle: String?) : ViewModel() {

    private val db = AppDatabase.instance
    private val sessionRepo = SessionRepository(db)
    private val social = SocialRepository(db)
    val stats = StatsRepository(db)

    private val _relationship = MutableStateFlow(Relationship.Friend)
    val relationship: StateFlow<Relationship> = _relationship

    val state: StateFlow<ProfileUi> =
        (if (handle == null) mine() else friend(handle))
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ProfileUi(handle == null, handle ?: ""))

    init {
        if (handle == null) viewModelScope.launch { refreshMe() }
    }

    private fun mine() = combine(
        sessionRepo.sessions,
        db.profileDao().observeAll().map { rows -> rows.firstOrNull { it.id == ME_ID } },
    ) { sessions, me ->
        ProfileUi(
            isMe = true,
            handle = me?.handle?.takeIf { it.isNotBlank() } ?: "you",
            displayName = me?.displayName?.takeIf { it.isNotBlank() } ?: "You",
            avatarUrl = me?.avatarUrl,
            bio = me?.bio,
            // kudos you've collected, summed off your own sessions
            kudos = sessions.sumOf { it.kudosCount },
            friendsCount = me?.friendsCount,
            allTimeSec = stats.totalOf(sessions),
            longestSec = stats.longestSession(sessions),
            sessions = sessions,
            loading = false,
        )
    }

    private fun friend(h: String) = flow {
        val cached = db.profileDao().byHandle(h)?.toProfile()
        if (cached != null) emit(friendUi(cached, emptyList(), loading = Supabase.enabled))

        if (!Supabase.enabled) {
            emit(
                cached?.let { friendUi(it, emptyList(), loading = false).copy(emptyReason = OFFLINE_SESSIONS) }
                    ?: ProfileUi(isMe = false, handle = h, loading = false, emptyReason = OFFLINE_PROFILE)
            )
            return@flow
        }

        val result = runCatching {
            val profile = ProfileRemote.profileByHandle(h)
            profile to (profile?.let { ProfileRemote.sharedSessions(it.id) } ?: emptyList())
        }
        val (profile, sessions) = result.getOrNull() ?: (null to emptyList())
        when {
            profile != null -> {
                db.profileDao().upsert(profile.toRow())
                emit(friendUi(profile, sessions, loading = false))
            }
            cached != null -> emit(
                friendUi(cached, emptyList(), loading = false)
                    .copy(emptyReason = if (result.isFailure) UNREACHABLE else null)
            )
            else -> emit(
                ProfileUi(
                    isMe = false, handle = h, loading = false,
                    emptyReason = if (result.isFailure) UNREACHABLE else "No one goes by @$h.",
                )
            )
        }
    }

    /** Profile-level numbers win when the server has them; otherwise count what we can see. */
    private fun friendUi(p: FriendProfile, sessions: List<Session>, loading: Boolean) = ProfileUi(
        isMe = false,
        handle = p.handle,
        displayName = p.displayName,
        avatarUrl = p.avatarUrl,
        bio = p.bio,
        kudos = sessions.sumOf { it.kudosCount }.takeIf { it > 0 } ?: p.kudos,
        friendsCount = p.friendsCount,
        allTimeSec = p.allTimeSec ?: stats.totalOf(sessions),
        longestSec = p.longestSec ?: stats.longestSession(sessions),
        sessions = sessions,
        loading = loading,
    )

    /** Pull your own profile row down from Supabase when signed in, so the header isn't "You". */
    private suspend fun refreshMe() {
        if (!Supabase.enabled) return
        val id = ProfileRemote.currentUserId() ?: return
        runCatching { ProfileRemote.profileById(id) }.getOrNull()?.let {
            db.profileDao().upsert(it.toRow().copy(id = ME_ID))
        }
    }

    fun saveMe(displayName: String, newHandle: String, bio: String) {
        viewModelScope.launch {
            val cleanHandle = newHandle.trim().removePrefix("@")
            val existing = db.profileDao().observeAllOnce().firstOrNull { it.id == ME_ID }
            db.profileDao().upsert(
                ProfileRow(
                    id = ME_ID,
                    handle = cleanHandle,
                    displayName = displayName.trim(),
                    avatarUrl = existing?.avatarUrl,
                    bio = bio.trim().ifBlank { null },
                    kudos = existing?.kudos ?: 0,
                    friendsCount = existing?.friendsCount,
                    allTimeSec = null,
                    longestSec = null,
                )
            )
            if (Supabase.enabled) {
                ProfileRemote.currentUserId()?.let { id ->
                    runCatching { ProfileRemote.updateMe(id, displayName.trim(), cleanHandle, bio.trim()) }
                }
            }
        }
    }

    fun setRelationship(r: Relationship) {
        _relationship.value = r
        val h = handle ?: return
        if (!Supabase.enabled) return
        viewModelScope.launch {
            runCatching {
                ProfileRemote.profileByHandle(h)?.let { ProfileRemote.setRelationship(it, r) }
            }
        }
    }

    fun nudge() {
        val h = handle ?: return
        viewModelScope.launch { social.nudge(h) }
    }

    suspend fun signOut() {
        if (Supabase.enabled) runCatching { ProfileRemote.signOut() }
    }

    companion object {
        /** Your own row in the profiles cache. Friends are keyed by their server id. */
        const val ME_ID = "me"
        const val OFFLINE_PROFILE = "Friends' profiles load from the cloud, and this build isn't connected."
        const val OFFLINE_SESSIONS = "Their sessions load from the cloud, and this build isn't connected."
        const val UNREACHABLE = "Couldn't reach Latent. Pull this page up again in a bit."
    }
}

private suspend fun com.blatant.latent.data.local.ProfileDao.observeAllOnce(): List<ProfileRow> =
    observeAll().first()

private fun ProfileRow.toProfile() = FriendProfile(
    id = id, handle = handle, displayName = displayName, avatarUrl = avatarUrl, bio = bio,
    kudos = kudos, friendsCount = friendsCount, allTimeSec = allTimeSec, longestSec = longestSec,
)

private fun FriendProfile.toRow() = ProfileRow(
    id = id, handle = handle, displayName = displayName, avatarUrl = avatarUrl, bio = bio,
    kudos = kudos, friendsCount = friendsCount, allTimeSec = allTimeSec, longestSec = longestSec,
)
