package com.blatant.latent.data.remote

import com.blatant.latent.BuildConfig
import io.github.jan.supabase.auth.auth
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/**
 * Session clips and their posters live in an object store whose bucket name the
 * backend never tells us — the iPhone app knows it, and no probe from outside
 * found it (Supabase storage hides it, Firebase's public path 404s). So we ask
 * the plausible homes in order — Firebase Storage first, then Supabase storage
 * buckets, public then authenticated — and keep the first that answers 200.
 * The winner is memoised per key, so the chain runs once per object per launch.
 *
 * A key of the shape `<owner_uuid>/remote/<base64url>` is a pointer we wrote
 * ourselves: the media table's CHECK only accepts keys under the owner's folder,
 * so an absolute URL can't sit there directly. Those decode straight to the URL
 * the clip was actually uploaded to (see [MediaUploads]) and skip the probes.
 */
object MediaUrls {

    private val client get() = ApiHttp.client
    private val cache = ConcurrentHashMap<String, String?>()
    private val locks = ConcurrentHashMap<String, Mutex>()

    /** Bucket names worth trying, most-likely first. */
    private val buckets = listOf(
        "clips", "videos", "media", "timelapses", "user-media", "session-clips", "avatars",
    )

    private const val REMOTE_SEGMENT = "remote"

    /** The storage_key for a clip we uploaded elsewhere, shaped to pass the media CHECK. */
    fun remoteKey(ownerId: String, url: String): String {
        val b64 = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(url.toByteArray(Charsets.UTF_8))
        return "$ownerId/$REMOTE_SEGMENT/$b64"
    }

    /** The absolute URL a [remoteKey] points at, or null for a normal storage key. */
    fun remoteTarget(key: String): String? {
        val parts = key.split('/')
        if (parts.size != 3 || parts[1] != REMOTE_SEGMENT) return null
        val raw = parts[2]
        val padded = raw + "=".repeat((4 - raw.length % 4) % 4)
        val url = runCatching {
            String(Base64.getUrlDecoder().decode(padded), Charsets.UTF_8)
        }.getOrNull() ?: return null
        return url.takeIf { it.startsWith("https://") || it.startsWith("http://") }
    }

    /** Signed URLs for one media row: the clip (or image) and its poster. */
    data class Signed(val playback: String?, val thumbnail: String?)

    private val signedCache = ConcurrentHashMap<String, Pair<Long, Signed>>()
    private const val SIGNED_TTL_MS = 10 * 60 * 1000L  // links live 15 min; refresh at 10

    /**
     * Asks the backend's `media-playback-url` edge function for signed R2 URLs.
     *
     * This is the real source of every clip: the browser-facing storage is Cloudflare
     * R2 (bucket `latent-media`, private), and the edge function mints 15-minute
     * presigned GETs for the media ids the feed already carries. The old
     * bucket-guessing chain could never have found it — the bucket is private and
     * the URL only exists after this signed call.
     */
    suspend fun signed(mediaIds: Collection<String>): Map<String, Signed> = withContext(Dispatchers.IO) {
        val tStart = System.currentTimeMillis()
        val now = System.currentTimeMillis()
        val out = HashMap<String, Signed>()
        val missing = ArrayList<String>()
        for (id in mediaIds.distinct().filter { it.isNotBlank() }) {
            val hit = signedCache[id]
            if (hit != null && now - hit.first < SIGNED_TTL_MS) out[id] = hit.second else missing += id
        }
        android.util.Log.i("StartupProf", "signed(): total=${mediaIds.size} missing=${missing.size} cacheHits=${out.size} resolve=${System.currentTimeMillis()-tStart}ms")
        if (missing.isEmpty()) return@withContext out
        val token = runCatching { Supabase.client.auth.currentSessionOrNull()?.accessToken }.getOrNull()
        if (token == null) {
            android.util.Log.w("MediaUrls", "signed(): no access token")
            return@withContext out
        }
        // The function rejects more than 50 media ids per call ("media_ids exceeds 50"),
        // so a full feed of 51+ rows is batched. A 400 on the whole set would have
        // dropped every poster on screen.
        val parsed = coroutineScope {
            missing.chunked(50).map { batch ->
                async(Dispatchers.IO) {
                    val body = buildString {
                        append("{\"media_ids\":[")
                        append(batch.joinToString(",") { "\"" + it.replace("\"", "") + "\"" })
                        append("]}")
                    }.toRequestBody("application/json".toMediaType())
                    val request = Request.Builder()
                        .url(BuildConfig.SUPABASE_URL.trimEnd('/') + "/functions/v1/media-playback-url")
                        .header("apikey", BuildConfig.SUPABASE_ANON_KEY)
                        .header("Authorization", "Bearer " + token)
                        .post(body)
                        .build()
                    runCatching {
                        client.newCall(request).execute().use { resp ->
                            val text = resp.body?.string().orEmpty()
                            android.util.Log.i("MediaUrls", "signed(): HTTP ${resp.code} for ${batch.size} ids")
                            if (!resp.isSuccessful) return@use emptyList<Pair<String, Signed>>()
                            val items = Json.parseToJsonElement(text).jsonObject["items"] as? JsonArray
                                ?: return@use emptyList()
                            items.mapNotNull { el ->
                                val o = el.jsonObject
                                val id = (o["media_id"] as? JsonPrimitive)?.content
                                    ?: return@mapNotNull null
                                id to Signed(
                                    playback = (o["playback_url"] as? JsonPrimitive)?.contentOrNull,
                                    thumbnail = (o["thumbnail_url"] as? JsonPrimitive)?.contentOrNull,
                                )
                            }
                        }
                    }.onFailure { android.util.Log.w("MediaUrls", "signed() batch failed", it) }
                        .getOrDefault(emptyList())
                }
            }.awaitAll().flatten()
        }
        val stamp = System.currentTimeMillis()
        android.util.Log.i("StartupProf", "signed(): network total=${stamp-tStart}ms parsed=${parsed.size}")
        for ((id, urls) in parsed) {
            signedCache[id] = stamp to urls
            out[id] = urls
        }
        out
    }

    /** The URL that serves [key], or null while no home answers. */
    suspend fun resolve(key: String?): String? {
        key ?: return null
        cache[key]?.let { return it }
        val mutex = locks.getOrPut(key) { Mutex() }
        return mutex.withLock {
            cache[key]?.let { return@withLock it }
            val found = remoteTarget(key) ?: withContext(Dispatchers.IO) { firstOk(key) }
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
