package com.blatant.latent.data.remote

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Disk cache for session clips. They loop for as long as a card is on screen, and
 * ExoPlayer opens the file again on every loop, so without this each pass (and each
 * trip from feed to full screen) downloads the whole clip again.
 *
 * Clips only: song previews keep streaming. Local files bypass it. Clips are private,
 * so signing out empties it.
 */
@androidx.annotation.OptIn(UnstableApi::class)
object ClipCache {
    private const val MAX_BYTES = 128L * 1024 * 1024

    // SimpleCache allows one instance per directory per process.
    @Volatile private var cache: SimpleCache? = null

    private fun cache(context: Context): SimpleCache = cache ?: synchronized(this) {
        cache ?: SimpleCache(
            File(context.cacheDir, "clips"),
            LeastRecentlyUsedCacheEvictor(MAX_BYTES),
            StandaloneDatabaseProvider(context),
        ).also { cache = it }
    }

    /** Media sources for a player that shows session clips. Streams uncached if the cache can't open. */
    fun mediaSourceFactory(context: Context): DefaultMediaSourceFactory {
        val app = context.applicationContext
        val http = DefaultHttpDataSource.Factory()
        val remote: DataSource.Factory = runCatching {
            CacheDataSource.Factory()
                .setCache(cache(app))
                .setUpstreamDataSourceFactory(http)
                .setCacheKeyFactory(CacheKeyFactory { it.key ?: clipCacheKey(it.uri.toString()) })
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        }.getOrDefault(http)
        return DefaultMediaSourceFactory(DefaultDataSource.Factory(app, remote))
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        val c = cache ?: return@withContext
        c.keys.toList().forEach { key -> runCatching { c.removeResource(key) } }
    }
}

/**
 * Signed links are re-minted every ten minutes with a new signature for the same
 * object, so a signed URL is cached under its path. Any other URL keeps its query,
 * which may be what tells two files apart.
 */
internal fun clipCacheKey(url: String): String {
    val query = url.substringAfter('?', "")
    val signed = query.split('&').any { it.substringBefore('=').equals("X-Amz-Signature", ignoreCase = true) }
    return if (signed) url.substringBefore('?') else url
}
