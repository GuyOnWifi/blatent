package com.blatant.latent.analytics

import android.content.Context
import android.os.Build
import android.util.Log
import com.blatant.latent.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.util.Locale
import java.util.UUID

/**
 * Fatal crashes to Sentry, without the Sentry SDK.
 *
 * A crash is one envelope: a JSON header, an item header, then the event. We
 * post it on the crashing thread with short timeouts (the process is about to
 * die anyway), then forward to whatever handler was installed before us so the
 * platform still logs and finishes the crash.
 *
 * DSN shape: `https://<publicKey>@<host>/<projectId>`, envelope at
 * `https://<host>/api/<projectId>/envelope/`.
 */
object CrashReporter {

    private const val TAG = "CrashReporter"
    private const val CLIENT = "latent-android/1.0.0"

    private var dsn: Dsn? = null

    fun install(context: Context) {
        dsn = runCatching { parse(BuildConfig.SENTRY_DSN) }.getOrNull()
        val config = dsn ?: run {
            if (BuildConfig.SENTRY_DSN.isNotBlank()) {
                Log.w(TAG, "Sentry DSN is malformed; crashes stay local")
            }
            return
        }
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            // Bound the wait: the user is already staring at a dying app.
            runCatching { post(appContext, config, thread, error) }
                .onFailure { Log.w(TAG, "crash upload failed", it) }
            previous?.uncaughtException(thread, error)
        }
    }

    private fun post(context: Context, dsn: Dsn, thread: Thread, error: Throwable) {
        val eventId = UUID.randomUUID().toString().replace("-", "")
        val now = Instant.now().toString()
        val event = event(eventId, now, context, thread, error)

        val header = JSONObject().apply {
            put("event_id", eventId)
            put("sent_at", now)
        }.toString()
        val eventJson = event.toString()
        val envelope = buildString {
            append(header).append('\n')
            append(JSONObject().apply {
                put("type", "event")
                put("length", eventJson.toByteArray().size)
            }.toString()).append('\n')
            append(eventJson).append('\n')
        }

        val connection = (URL(dsn.endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 3_000
            readTimeout = 3_000
            doOutput = true
            setRequestProperty("Content-Type", "application/x-sentry-envelope")
            setRequestProperty(
                "X-Sentry-Auth",
                "Sentry sentry_version=7, sentry_client=$CLIENT, sentry_key=${dsn.publicKey}",
            )
        }
        try {
            connection.outputStream.use { it.write(envelope.toByteArray()) }
            val code = connection.responseCode
            if (code !in 200..299) Log.w(TAG, "Sentry answered $code")
        } finally {
            connection.disconnect()
        }
    }

    private fun event(
        eventId: String,
        timestamp: String,
        context: Context,
        thread: Thread,
        error: Throwable,
    ): JSONObject = JSONObject().apply {
        put("event_id", eventId)
        put("timestamp", timestamp)
        put("platform", "java")
        put("level", "fatal")
        put("logger", "latent")
        put("release", "com.blatant.latent@${BuildConfig.VERSION_NAME}+${BuildConfig.VERSION_CODE}")
        put("environment", if (BuildConfig.DEBUG) "debug" else "production")
        put("sdk", JSONObject().apply {
            put("name", "latent-android")
            put("version", BuildConfig.VERSION_NAME)
        })
        put("exception", JSONObject().apply {
            put("values", JSONArray().put(JSONObject().apply {
                put("type", error.javaClass.name)
                put("value", error.message ?: error.javaClass.simpleName)
                put("mechanism", JSONObject().apply {
                    put("type", "uncaught")
                    put("handled", false)
                })
                put("stacktrace", JSONObject().apply {
                    put("frames", frames(error.stackTrace))
                })
            }))
        })
        put("threads", JSONObject().apply {
            put("values", JSONArray().put(JSONObject().apply {
                put("id", thread.id)
                put("name", thread.name)
                put("current", true)
                put("crashed", true)
                put("stacktrace", JSONObject().apply {
                    put("frames", frames(thread.stackTrace))
                })
            }))
        })
        put("contexts", JSONObject().apply {
            put("device", JSONObject().apply {
                put("name", Build.MODEL)
                put("family", Build.MANUFACTURER)
                put("model", Build.MODEL)
                put("arch", System.getProperty("os.arch") ?: "unknown")
            })
            put("os", JSONObject().apply {
                put("name", "Android")
                put("version", Build.VERSION.RELEASE)
                put("build", Build.ID)
                put("kernel_version", System.getProperty("os.version"))
            })
            put("app", JSONObject().apply {
                put("app_identifier", context.packageName)
                put("app_version", BuildConfig.VERSION_NAME)
                put("app_build", BuildConfig.VERSION_CODE.toString())
            })
        })
        put("tags", JSONObject().apply {
            put("device", Build.MODEL)
            put("os", "Android ${Build.VERSION.RELEASE}")
        })
    }

    /** Sentry wants oldest frame first; Java's stack traces run newest first. */
    private fun frames(trace: Array<StackTraceElement>): JSONArray = JSONArray().apply {
        trace.reversed().forEach { frame ->
            put(JSONObject().apply {
                put("filename", frame.fileName ?: frame.className)
                put("function", "${frame.className}.${frame.methodName}")
                if (frame.lineNumber > 0) put("lineno", frame.lineNumber)
                put("in_app", frame.className.startsWith("com.blatant.latent"))
            })
        }
    }

    private data class Dsn(val endpoint: String, val publicKey: String)

    private fun parse(raw: String): Dsn {
        require(raw.isNotBlank()) { "blank DSN" }
        val url = URL(raw)
        val key = url.userInfo?.substringBefore(':')?.takeIf { it.isNotBlank() }
            ?: error("DSN has no public key")
        val project = url.path.trim('/').substringAfterLast('/').takeIf { it.isNotBlank() }
            ?: error("DSN has no project id")
        val port = if (url.port > 0) ":${url.port}" else ""
        return Dsn(
            endpoint = String.format(Locale.US, "%s://%s%s/api/%s/envelope/", url.protocol, url.host, port, project),
            publicKey = key,
        )
    }
}
