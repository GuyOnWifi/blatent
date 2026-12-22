package com.blatant.latent.feature.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.blatant.latent.data.FriendProfile
import com.blatant.latent.data.Session
import com.blatant.latent.data.SessionRepository
import com.blatant.latent.data.SocialRepository
import com.blatant.latent.data.StatsRepository
import com.blatant.latent.data.TagStyles
import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.data.local.ProfileRow
import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.feature.friends.FriendsRepository
import com.blatant.latent.feature.friends.Person
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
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
    val streakWeek: StreakWeek? = null,
    val sessions: List<Session> = emptyList(),
    val loading: Boolean = true,
    /** False when we have no profile row at all (not found, or never reached the server). */
    val hasProfile: Boolean = true,
    /**
     * Sessions recorded while signed out that are sitting on this phone only.
     * Non-zero only for your own page while an account is signed in: they are
     * never shown or uploaded until claimed.
     */
    val unownedCount: Int = 0,
    /** Set when a friend's page can't be filled: says why, honestly. */
    val emptyReason: String? = null,
    /** The backend's authoritative weekly streak when it answered. */
    val streakWeeks: Int? = null,
    /** Posts someone else tagged this person in, when the backend provides them. */
    val taggedSessions: List<Session> = emptyList(),
    /** Server tag colours and chip order; empty keeps the local palette/order. */
    val tagStyles: TagStyles = TagStyles.Empty,
    /** profiles.created_at (epoch seconds): the oldest week/month the stats stepper reaches. */
    val createdAtSec: Long? = null,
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
    private val _tagStyles = MutableStateFlow(TagStyles.Empty)
    private val _taggedSessions = MutableStateFlow<List<Session>>(emptyList())

    val state: StateFlow<ProfileUi> =
        (if (handle == null) mine() else friend(handle))
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ProfileUi(handle == null, handle ?: ""))

    init {
        if (handle == null) {
            // Re-hydrate whenever the signed-in account changes: signing back in
            // used to leave the header blank until a cold start, because this ran
            // exactly once, at construction.
            viewModelScope.launch {
                Supabase.userId.collect { owner ->
                    if (owner != null) {
                        // Never paint the previous account's tagged posts while the
                        // new owner's authorized candidates are being resolved.
                        _taggedSessions.value = emptyList()
                        viewModelScope.launch {
                            _tagStyles.value = ProfileRemote.tagStyles(owner)
                        }
                        refreshMe()
                        // sign-in / opening your profile: pull your cloud history
                        // (also re-signs poster links, which expire in 15 min)
                        runCatching { sessionRepo.syncOwnHistory() }
                        refreshMyTagged(owner)
                    } else {
                        _tagStyles.value = TagStyles.Empty
                        _taggedSessions.value = emptyList()
                    }
                }
            }
        }
    }

    private fun mine(): Flow<ProfileUi> {
        val base = combine(
            sessionRepo.sessions,
            db.profileDao().observeAll().map { rows -> rows.firstOrNull { it.id == ME_ID } },
            com.blatant.latent.data.Prefs.tagRules,
            sessionRepo.unownedCount,
            Supabase.userId,
        ) { sessions, me, rules, unowned, owner ->
            ProfileUi(
                isMe = true,
                // Blank until the "me" row lands: the header says "your profile",
                // never the placeholder "@you".
                handle = me?.handle?.takeIf { it.isNotBlank() } ?: "",
                displayName = me?.displayName?.takeIf { it.isNotBlank() } ?: "You",
                avatarUrl = me?.avatarUrl,
                bio = me?.bio,
                createdAtSec = me?.createdAtSec,
                // kudos you've collected, summed off your own sessions
                kudos = sessions.sumOf { it.kudosCount },
                friendsCount = me?.friendsCount,
                allTimeSec = stats.allTimeOf(sessions, rules),
                longestSec = stats.longestSession(sessions),
                sessions = sessions,
                loading = false,
                // only offer the claim while there is an account to claim them into
                unownedCount = if (owner != null) unowned else 0,
                streakWeeks = stats.streakWeeks(sessions),
                streakWeek = StreakWeek.of(sessions),
            )
        }
        // Your colours first, then anything else TagColors knows (cached, so they
        // paint before tag_styles_v3 answers); _tagStyles bumps after a refetch.
        return combine(
            base,
            com.blatant.latent.data.TagColors.styles,
            _tagStyles,
            _taggedSessions,
        ) { ui, styles, _, tagged ->
            ui.copy(tagStyles = styles, taggedSessions = tagged)
        }
    }

    /** Feed sessions the signed-in account is already authorized to see. */
    private suspend fun authorizedFeedSessions(): List<Session> = try {
        SocialRepository.shared.feed().first { it.loaded }.items.map { it.session }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        emptyList()
    }

    /**
     * Your own tagged tab. Candidates are only your local sessions plus the
     * authorized feed; `list_session_with_v4` is asked about those known ids.
     */
    private suspend fun refreshMyTagged(owner: String) {
        if (!Supabase.enabled) {
            _taggedSessions.value = emptyList()
            return
        }
        val me = try {
            db.profileDao().observeAll().first().firstOrNull { it.id == ME_ID }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        val local = try {
            sessionRepo.sessions.first()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            emptyList()
        }
        val feed = authorizedFeedSessions()
        val tagged = try {
            ProfileRemote.taggedSessions(owner, me?.handle, local + feed)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            emptyList()
        }
        if (ProfileRemote.currentUserId() == owner) _taggedSessions.value = tagged
    }

    private fun friend(h: String) = flow {
        val handle = h.trim().removePrefix("@")
        val cached = db.profileDao().byHandle(handle)?.toProfile()
        // search_people may return a stranger whose profiles-table row RLS hides
        // from a direct select. Keep the identity that search already gave us so
        // opening a known result does not turn an empty table read into "not found".
        val known = if (cached == null) FriendsRepository.knownPerson(handle)?.toFriendProfile() else null
        if (cached != null) emit(
            friendUi(cached, emptyList(), loading = Supabase.enabled,
                tagStyles = com.blatant.latent.data.TagColors.forOwner(cached.id))
        ) else if (known != null) emit(
            friendUi(known, emptyList(), loading = Supabase.enabled)
        )

        if (!Supabase.enabled) {
            val local = cached ?: known
            emit(
                local?.let { friendUi(it, emptyList(), loading = false).copy(emptyReason = OFFLINE_SESSIONS) }
                    ?: ProfileUi(isMe = false, handle = handle, loading = false, emptyReason = OFFLINE_PROFILE)
            )
            return@flow
        }

        val result: Result<LoadedProfile> = try {
            val remote = ProfileRemote.profileByHandle(handle)
            val profile = remote ?: known
            val sessions = profile?.let { ProfileRemote.sharedSessions(it.id) } ?: emptyList()
            val tagged = if (profile != null) {
                val feed = authorizedFeedSessions()
                try {
                    ProfileRemote.taggedSessions(profile.id, profile.handle, sessions + feed)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    emptyList()
                }
            } else emptyList()
            val streak = profile?.let { ProfileRemote.streakWeeks(it.id) }
            val styles = profile?.let {
                ProfileRemote.tagStyles(it.id)
                // friend_session_stats_v3's work_type_color fills subjects tag_styles_v3 missed.
                ProfileRemote.friendStatsColors(it.id)
            } ?: TagStyles.Empty
            Result.success(LoadedProfile(remote, profile, sessions, tagged, streak, styles))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }
        val loaded = result.getOrNull()
        val profile = loaded?.profile?.let { p ->
            if (p.createdAtSec == null && cached?.createdAtSec != null) p.copy(createdAtSec = cached.createdAtSec) else p
        }
        val sessions = loaded?.sessions.orEmpty()
        val tagged = loaded?.taggedSessions.orEmpty()
        val streak = loaded?.streak
        val styles = loaded?.styles ?: TagStyles.Empty
        when {
            profile != null -> {
                // Only persist a full profiles-table row; a search-result fallback
                // stays in memory so it isn't mistaken for a cached friend later.
                if (loaded?.remote != null) db.profileDao().upsert(profile.toRow())
                emit(
                    friendUi(
                        profile, sessions, loading = false, streakWeeks = streak,
                        tagStyles = styles, taggedSessions = tagged,
                    ),
                )
            }
            cached != null -> emit(
                friendUi(cached, emptyList(), loading = false)
                    .copy(emptyReason = if (result.isFailure) UNREACHABLE else null)
            )
            known != null -> emit(
                friendUi(known, emptyList(), loading = false)
                    .copy(emptyReason = if (result.isFailure) UNREACHABLE else null)
            )
            else -> emit(
                ProfileUi(
                    isMe = false, handle = handle, loading = false, hasProfile = false,
                    // An empty profiles-table read can mean RLS hid a non-friend,
                    // not that the handle doesn't exist; don't assert "no one".
                    emptyReason = if (result.isFailure) UNREACHABLE else NOT_AVAILABLE,
                )
            )
        }
    }

    private data class LoadedProfile(
        val remote: FriendProfile?,
        val profile: FriendProfile?,
        val sessions: List<Session>,
        val taggedSessions: List<Session>,
        val streak: Int?,
        val styles: TagStyles,
    )

    /** Profile-level numbers win when the server has them; otherwise count what we can see. */
    private fun friendUi(
        p: FriendProfile,
        sessions: List<Session>,
        loading: Boolean,
        streakWeeks: Int? = null,
        tagStyles: TagStyles = TagStyles.Empty,
        taggedSessions: List<Session> = emptyList(),
    ) = ProfileUi(
        isMe = false,
        handle = p.handle,
        displayName = p.displayName,
        avatarUrl = p.avatarUrl,
        bio = p.bio,
        createdAtSec = p.createdAtSec,
        kudos = sessions.sumOf { it.kudosCount }.takeIf { it > 0 } ?: p.kudos,
        friendsCount = p.friendsCount,
        allTimeSec = p.allTimeSec ?: stats.totalOf(sessions),
        longestSec = p.longestSec ?: stats.longestSession(sessions),
        streakWeek = StreakWeek.of(sessions),
        sessions = sessions,
        loading = loading,
        streakWeeks = streakWeeks ?: stats.streakWeeks(sessions),
        // Resolved from authorized feed/session candidates with list_session_with_v4.
        taggedSessions = taggedSessions,
        tagStyles = tagStyles,
    )

    /** Pull your own profile row down from Supabase when signed in, so the header isn't "You". */
    private suspend fun refreshMe() = refreshMyProfileRow()

    fun saveMe(displayName: String, newHandle: String, bio: String) {
        viewModelScope.launch { saveMyProfile(displayName, newHandle, bio) }
    }

    /** Null when the nudge went out, otherwise the server's answer in plain words. */
    suspend fun nudge(message: String = ""): String? = handle?.let { social.nudge(it, message) }

    /**
     * Takes the sessions recorded while signed out and gives them to the
     * account that is signed in now, then uploads them. Only ever called from
     * an explicit tap: nothing is adopted behind the person's back.
     */
    fun claimUnowned() {
        viewModelScope.launch {
            if (sessionRepo.claimUnowned() > 0) sessionRepo.pushDirty()
        }
    }

    suspend fun signOut() {
        com.blatant.latent.feature.auth.signOutAndClear()
    }

    companion object {
        /** Your own row in the profiles cache. Friends are keyed by their server id. */
        const val ME_ID = "me"
        const val OFFLINE_PROFILE = "Friends' profiles load from the cloud, and this build isn't connected."
        const val OFFLINE_SESSIONS = "Their sessions load from the cloud, and this build isn't connected."
        const val UNREACHABLE = "Couldn't reach Latent. Pull this page up again in a bit."
        const val NOT_AVAILABLE = "This profile isn't available to view."
    }
}

/**
 * Pulls your own profile row down from Supabase into the Room "me" row, so the
 * header isn't "You". Shared by the profile page and the launch prewarm.
 */
suspend fun refreshMyProfileRow() {
    if (!Supabase.enabled) return
    val db = AppDatabase.instance
    val id = ProfileRemote.currentUserId() ?: return
    runCatching { ProfileRemote.profileById(id) }.getOrNull()?.let {
        // Keep the cached created_at if this answer somehow lacks it, so the
        // stats stepper never briefly loses its floor.
        val cachedCreated = db.profileDao().observeAllOnce()
            .firstOrNull { r -> r.id == ProfileViewModel.ME_ID }?.createdAtSec
        db.profileDao().upsert(
            it.toRow().copy(id = ProfileViewModel.ME_ID, createdAtSec = it.createdAtSec ?: cachedCreated)
        )
    }
}

/**
 * Saves your name, handle and bio to the local "me" row and, when signed in, pushes
 * them to the server. Shared by the profile page and Settings › Edit profile.
 */
suspend fun saveMyProfile(displayName: String, newHandle: String, bio: String) {
    val db = AppDatabase.instance
    val cleanHandle = newHandle.trim().removePrefix("@")
    val existing = db.profileDao().observeAllOnce().firstOrNull { it.id == ProfileViewModel.ME_ID }
    db.profileDao().upsert(
        ProfileRow(
            id = ProfileViewModel.ME_ID,
            handle = cleanHandle,
            displayName = displayName.trim(),
            avatarUrl = existing?.avatarUrl,
            bio = bio.trim().ifBlank { null },
            kudos = existing?.kudos ?: 0,
            friendsCount = existing?.friendsCount,
            allTimeSec = null,
            longestSec = null,
            createdAtSec = existing?.createdAtSec,
        )
    )
    if (Supabase.enabled) {
        ProfileRemote.currentUserId()?.let { id ->
            runCatching { ProfileRemote.updateMe(id, displayName.trim(), cleanHandle, bio.trim()) }
        }
    }
}

private suspend fun com.blatant.latent.data.local.ProfileDao.observeAllOnce(): List<ProfileRow> =
    observeAll().first()

private fun ProfileRow.toProfile() = FriendProfile(
    id = id, handle = handle, displayName = displayName, avatarUrl = avatarUrl, bio = bio,
    kudos = kudos, friendsCount = friendsCount, allTimeSec = allTimeSec, longestSec = longestSec,
    createdAtSec = createdAtSec,
)

private fun Person.toFriendProfile() = FriendProfile(
    id = id, handle = handle, displayName = displayName.ifBlank { handle }, avatarUrl = avatarUrl,
)

private fun FriendProfile.toRow() = ProfileRow(
    id = id, handle = handle, displayName = displayName, avatarUrl = avatarUrl, bio = bio,
    kudos = kudos, friendsCount = friendsCount, allTimeSec = allTimeSec, longestSec = longestSec,
    createdAtSec = createdAtSec,
)
