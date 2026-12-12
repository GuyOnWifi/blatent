package com.blatant.latent.data.remote

import android.util.Log
import io.github.jan.supabase.logging.LogLevel
import io.github.jan.supabase.logging.SupabaseLoggingProcessor

/**
 * supabase-kt reports every expected realtime failure at ERROR. The social
 * screens deliberately fall back to a 30 second poll when the project has no
 * realtime socket, the device is offline or RLS says no, so those lines are
 * noise on logcat, not crashes worth an E.
 *
 * This processor keeps the library's real errors as errors and steps the known
 * expected ones down to W, so `logcat *:E` stays meaningful.
 */
internal class QuietLogging(private val floor: LogLevel) : SupabaseLoggingProcessor {

    override fun isEnabled(level: LogLevel): Boolean = level >= floor

    override fun processLog(level: LogLevel, tag: String, throwable: Throwable?, message: String) {
        val effective = if (level == LogLevel.ERROR && isExpectedNoise(message)) LogLevel.WARNING else level
        when (effective) {
            LogLevel.DEBUG -> Log.d(tag, message, throwable)
            LogLevel.INFO -> Log.i(tag, message, throwable)
            LogLevel.WARNING -> Log.w(tag, message, throwable)
            LogLevel.ERROR -> Log.e(tag, message, throwable)
            LogLevel.NONE -> Unit
        }
    }

    private fun isExpectedNoise(message: String): Boolean =
        EXPECTED_NOISE.any { message.startsWith(it) }

    private companion object {
        /**
         * Prefixes taken from supabase-kt 3.9's realtime module. Each one is a
         * path our [com.blatant.latent.data.SocialRepository] already handles by
         * falling back to polling.
         */
        val EXPECTED_NOISE = listOf(
            "Not connected to websocket while trying to subscribe",
            "Error while trying to connect to realtime websocket",
            "Error while listening for messages",
            "Heartbeat timeout",
            "Failed to update auth token for channel",
            "Failed to unsubscribe from channel",
            "Failed to track presence",
            "Failed to untrack presence",
        )
    }
}
