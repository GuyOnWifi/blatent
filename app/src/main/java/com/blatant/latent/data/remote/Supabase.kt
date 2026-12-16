package com.blatant.latent.data.remote

import com.blatant.latent.BuildConfig
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.storage.Storage
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.SignOutScope
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.auth.status.SessionStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The shared backend. api.trylatent.co is a Supabase proxy: the same database the
 * iPhone app writes to, so an Android session lands in a friend's feed either way.
 *
 * When [Supabase.enabled] is false (no anon key configured) the app still works
 * end to end on-device; social surfaces show a friendly empty state.
 */
object Supabase {

    const val AUTH_SCHEME = "latent"
    const val AUTH_HOST = "auth"
    const val AUTH_REDIRECT = "$AUTH_SCHEME://$AUTH_HOST"

    /** True for the link in a password-recovery email (implicit or PKCE flow). */
    fun isRecoveryLink(uri: String?): Boolean =
        uri != null && uri.startsWith(AUTH_REDIRECT) && (uri.contains("type=recovery") || uri.contains("code="))

    val enabled: Boolean = BuildConfig.SUPABASE_ANON_KEY.isNotBlank()

    /**
     * Who is signed in: the user id, or null when signed out. Stays silent while
     * the stored session is still loading, so a screen can tell "checking" (no
     * emission yet) from "signed out" (null).
     */
    val userId: Flow<String?> by lazy {
        if (!enabled) flowOf(null)
        else client.auth.sessionStatus
            .filter { it !is SessionStatus.Initializing }
            .map { (it as? SessionStatus.Authenticated)?.session?.user?.id }
            .distinctUntilChanged()
    }

    /**
     * The user id to stamp on a locally written row, or null when nobody is
     * signed in. Waits briefly for the stored session to load, so a session
     * recorded in the first second after launch isn't mistaken for a signed-out
     * one; a genuinely signed-out device answers immediately.
     */
    suspend fun currentOwnerId(timeoutMs: Long = 2_000L): String? =
        withTimeoutOrNull(timeoutMs) { userId.first() }

    /**
     * Native sign-out order: POST /auth/v1/logout?scope=local (end this device's
     * session only), then rpc/invite_gate_enabled. Both are best-effort: the local
     * session is cleared even when offline so signing out never gets stuck.
     */
    suspend fun signOutLocal() {
        if (!enabled) return
        val loggedOut = runCatching {
            withNetworkTimeout(3_000L) { client.auth.signOut(SignOutScope.LOCAL) }
        }
        if (loggedOut.isFailure) runCatching { client.auth.clearSession() }
        runCatching {
            withNetworkTimeout(3_000L) { client.postgrest.rpc("invite_gate_enabled") }
        }
    }

    val client: SupabaseClient by lazy {
        createSupabaseClient(
            supabaseUrl = BuildConfig.SUPABASE_URL,
            supabaseKey = BuildConfig.SUPABASE_ANON_KEY,
        ) {
            // Realtime's expected failures are downgraded by QuietLogging; INFO
            // chatter from postgrest/auth is not worth a logcat line in release.
            defaultLogLevel = io.github.jan.supabase.logging.LogLevel.WARNING
            defaultLoggingFactory = { level -> QuietLogging(level) }
            install(Auth) {
                // latent://auth is the redirect the reset email returns to.
                scheme = AUTH_SCHEME
                host = AUTH_HOST
            }
            install(Postgrest)
            install(Realtime)
            install(Storage)
        }
    }
}