package com.blatant.latent.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap

/**
 * Session clips and their posters live in an object store whose bucket name the
 * backend never tells us — the iPhone app knows it, and no probe from outside
 * found it (Supabase storage hides it, Firebase's public path 404s). So we ask
 * the plausible homes in order — Firebase Storage first, then Supabase storage
 * buckets, public then authenticated — and keep the first that answers 200.
 * The winner is memoised per key, so the chain runs once per object per launch.
 */
object MediaUrls {

    private val client = OkHttpClient()
    private val cache = ConcurrentHashMap<String, String?>()
    private val locks = ConcurrentHashMap<String, Mutex>()

    /** Bucket names worth trying, most-likely first. */
    private val buckets = listOf(
        "clips", "videos", "media", "timelapses", "user-media", "session-clips", "avatars",
    )

    /** The URL that serves [key], or null while no home answers. */
    suspend fun resolve(key: String?): String? {
        key ?: return null
        cache[key]?.let { return it }
        val mutex = locks.getOrPut(key) { Mutex() }
        return mutex.withLock {
            cache[key]?.let { return@withLock it }
            val found = withContext(Dispatchers.IO) { firstOk(key) }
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