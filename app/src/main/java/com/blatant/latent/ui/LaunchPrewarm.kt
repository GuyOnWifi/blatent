package com.blatant.latent.ui

import android.content.Context
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.blatant.latent.data.SessionRepository
import com.blatant.latent.data.SocialRepository
import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.feature.activity.ActivityRepository
import com.blatant.latent.feature.friends.FriendsRepository
import com.blatant.latent.feature.home.cardSlides
import com.blatant.latent.feature.messages.MessagesRepository
import com.blatant.latent.feature.profile.refreshMyProfileRow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Cold-start warm-up: once the splash has handed over to Record (camera bound
 * underneath it), fill every other tab's data in the background so switching to
 * Home or Profile paints immediately. Runs once per process, on a small slice of
 * the IO pool so it can never crowd the main thread or the camera's executors.
 */
object LaunchPrewarm {

    /** Let the camera preview settle before any background work starts. */
    private const val START_DELAY_MS = 350L

    /** Give a slow auth restore this long to report the signed-in user. */
    private const val AUTH_WAIT_MS = 6_000L

    /** Feed posters worth fetching ahead: what the first screen or two of Home shows. */
    private const val PREFETCH_POSTERS = 6

    @OptIn(ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(2))
    private val started = AtomicBoolean(false)

    fun start(context: Context) {
        if (!started.compareAndSet(false, true)) return
        val app = context.applicationContext
        scope.launch {
            delay(START_DELAY_MS)
            // Profile's local half (Room): open the DB and run the sessions query
            // so the grid and stats are already in SQLite's page cache.
            launch { runCatching { SessionRepository(AppDatabase.instance).sessions.first() } }
            if (!Supabase.enabled) return@launch
            val owner = withTimeoutOrNull(AUTH_WAIT_MS) {
                Supabase.userId.filterNotNull().first()
            } ?: return@launch
            launch { runCatching { prewarmHome(app, owner) } }
            launch { runCatching { FriendsRepository.refresh() } }
            launch { runCatching { ActivityRepository.refresh() } }
            launch { runCatching { MessagesRepository.refresh() } }
            launch { runCatching { refreshMyProfileRow() } }
        }
    }

    /** Feed + live caches, then the top posters and faces into Coil's caches. */
    private suspend fun prewarmHome(context: Context, owner: String) {
        val social = SocialRepository.shared
        social.prewarm(owner)
        val loader = SingletonImageLoader.get(context)
        val feed = social.peekFeed()?.items.orEmpty()
        val avatars = buildSet {
            social.peekLive()?.users?.forEach { it.avatarUrl?.let(::add) }
            feed.take(PREFETCH_POSTERS * 2).forEach { it.author.avatarUrl?.let(::add) }
        }.filter { it.isNotBlank() }
        for (url in avatars) {
            loader.enqueue(ImageRequest.Builder(context).data(url).build())
        }
        // Same keys the feed card uses, so Home hits the disk cache.
        for (item in feed.take(PREFETCH_POSTERS)) {
            val slide = cardSlides(item.session, localThumb = null).firstOrNull() ?: continue
            val poster = slide.poster ?: continue
            loader.enqueue(
                ImageRequest.Builder(context)
                    .data(poster)
                    .memoryCacheKey(slide.key)
                    .diskCacheKey(slide.key)
                    .memoryCachePolicy(CachePolicy.DISABLED)
                    .build(),
            )
        }
    }
}
