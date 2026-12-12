package com.blatant.latent.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Session clips and their posters live in an object store whose bucket name the
 * backend never tells us — the iPhone app knows it, and no probe from outside
 * found it (Supabase storage hides it, Firebase's public path 404s). So we ask
 * the plausible homes in order — Firebase Storage first, then Supabase storage
 * buckets, public then authenticated — and keep the first that answers 200.
 *
 * Two things keep this off the critical path. The winner is memoised per key, and
 * once a whole chain misses we stop asking for a while: a feed of twenty clips
 * with an unreachable store would otherwise cost three hundred failing requests
 * on every refresh. One miss = one chain per [COOLDOWN_MS], which is what makes
 * the gradient poster fall back instantly instead of after a stutter.
 */
object MediaUrls {

    private val client = OkHttpClient()
    private val cache = ConcurrentHashMap<String, String?>()
    private val locks = ConcurrentHashMap<String, Mutex>()

    /** Epoch ms before which we won't probe again after a full-chain miss. */
    private val quietUntil = AtomicLong(0)

    private const val COOLDOWN_MS = 10 * 60 * 1000L

    /** Bucket names worth trying, most-likely first. */
    private val buckets = listOf(
        "clips", "videos", "media", "timelapses", "user-media", "session-clips", "avatars",
    )

    /** The URL that serves [key], or null while no home answers. */
    suspend fun resolve(key: String?): String? {
        key ?: return null
        cache[key]?.let { return it }
        if (System.currentTimeMillis() < quietUntil.get()) return null
        val mutex = locks.getOrPut(key) { Mutex() }
        return mutex.withLock {
            cache[key]?.let { return@withLock it }
            if (System.currentTimeMillis() < quietUntil.get()) return@withLock null
            val found = withContext(Dispatchers.IO) { firstOk(key) }
            if (found == null) {
                // Nothing answered: stop probing, but try again later in case the
                // store comes back or a future build learns the bucket name.
                quietUntil.set(System.currentTimeMillis() + COOLDOWN_MS)
            } else {
                quietUntil.set(0)
            }
            cache[key] = found
            found
        }
    }

    private fun firstOk(key: String): String? {
        val encoded = java.net.URLEncoder.encode(key, "UTF-8").replace("+", "%20")
        val candidates = buildList {
            add("https://firebasestorage.googleapis.com/v0/b/latent-4afe5.firebasestorage.app/o/$encoded?alt=media")
            for (b in buckets) add("https://api.trylatent.co/storage/v1/object/public/$b/$key")
            for (b in buckets) add("https://api.trylatent.co/storage/v1/object/$b/$key")
        }
        for (url in candidates) {
            val ok = runCatching {
                client.newCall(Request.Builder().url(url).build()).execute().use { it.code == 200 }
            }.getOrDefault(false)
            if (ok) return url
        }
        return null
    }
}
