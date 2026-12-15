package com.blatant.latent.analytics

import android.content.Context
import android.util.Log
import com.blatant.latent.BuildConfig
import com.blatant.latent.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Product events, straight to PostHog's capture endpoint.
 *
 * The iOS app ships the PostHog SDK; we only need `POST /capture/`, one small
 * JSON body per event, so there is no SDK here: a single daemon thread and a
 * fire-and-forget HTTP call. Events are the camel-free snake_case names the
 * iPhone build uses (`invite_shared`, `nudge_sent`, ...) so both platforms
 * land in the same insights.
 *
 * `distinct_id` is a per-install anonymous id. When a Supabase user is signed
 * in we could alias it, but this port keeps the id anonymous and lets PostHog
 * stitch sessions by install, exactly like a signed-out iOS install.
 */
object Analytics {

    private const val PREFS = "latent.analytics"
    private const val INSTALL_ID = "install_id"
    private const val TAG = "Analytics"

    private val queue = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "latent-analytics").apply { isDaemon = true }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private lateinit var appContext: Context
    private lateinit var distinctId: String

    /**
     * Settings › Privacy › Share usage data. Default on; when off, capture()
     * returns before queueing anything. CrashReporter is deliberately not
     * gated: crash reports stay on.
     */
    @Volatile
    private var sharingEnabled: Boolean = true

    fun setUsageSharingEnabled(enabled: Boolean) {
        sharingEnabled = enabled
    }

    fun init(context: Context) {
        appContext = context.applicationContext
        val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        distinctId = prefs.getString(INSTALL_ID, null) ?: run {
            val fresh = "anon_" + UUID.randomUUID()
            prefs.edit().putString(INSTALL_ID, fresh).apply()
            fresh
        }
        // Read the stored choice before any screen can capture, then follow it.
        runCatching {
            sharingEnabled = runBlocking { Prefs.usageSharing.first() }
            scope.launch {
                Prefs.usageSharing.collect { setUsageSharingEnabled(it) }
            }
        }
    }

    /** Queues [event] with [properties]; never blocks the caller and never throws. */
    fun capture(event: String, properties: Map<String, Any?> = emptyMap()) {
        if (!sharingEnabled) return
        if (BuildConfig.POSTHOG_API_KEY.isBlank() || !::appContext.isInitialized) return
        val body = runCatching {
            JSONObject().apply {
                put("api_key", BuildConfig.POSTHOG_API_KEY)
                put("event", event)
                put("distinct_id", distinctId)
                put("timestamp", Instant.now().toString())
                put("properties", JSONObject().apply {
                    put("\$lib", "latent-android")
                    put("app_version", BuildConfig.VERSION_NAME)
                    put("platform", "android")
                    properties.forEach { (key, value) -> if (value != null) put(key, value) }
                })
            }.toString()
        }.getOrNull() ?: return

        queue.execute {
            runCatching { post(body) }
                .onFailure { Log.w(TAG, "capture $event failed", it) }
        }
    }

    private fun post(body: String) {
        val url = URL(BuildConfig.POSTHOG_HOST.trimEnd('/') + "/capture/")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 8_000
            readTimeout = 8_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
        }
        try {
            connection.outputStream.use { it.write(body.toByteArray()) }
            val code = connection.responseCode
            if (code !in 200..299) {
                Log.w(TAG, "PostHog answered $code for capture")
            }
        } finally {
            connection.disconnect()
        }
    }
}
