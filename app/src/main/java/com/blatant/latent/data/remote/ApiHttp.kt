package com.blatant.latent.data.remote

import com.blatant.latent.BuildConfig
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * One shared HTTP client for the hand-written calls around the Supabase Ktor
 * client (signed media URLs, bounded kudos queries, uploads). Sharing the
 * connection pool means the first TLS handshake to api.trylatent.co is paid
 * once and every later call reuses the same HTTP/2 connection.
 */
internal object ApiHttp {

    val client: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(15, TimeUnit.SECONDS)
        .build()

    /** Opens the TCP/TLS/HTTP2 connection to the backend before it is needed. */
    fun prewarm() {
        runCatching {
            val request = Request.Builder()
                .url(BuildConfig.SUPABASE_URL.trimEnd('/') + "/rest/v1/")
                .header("apikey", BuildConfig.SUPABASE_ANON_KEY)
                .head()
                .build()
            client.newCall(request).execute().use { }
        }
    }
}
