package com.blatant.latent.data.remote

import com.blatant.latent.BuildConfig
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.storage.Storage
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.status.SessionStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * The shared backend. api.trylatent.co is a Supabase proxy: the same database the
 * iPhone app writes to, so an Android session lands in a friend's feed either way.
 *
 * When [Supabase.enabled] is false (no anon key configured) the app still works
 * end to end on-device; social surfaces show a friendly empty state.
 */
object Supabase {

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

    val client: SupabaseClient by lazy {
        createSupabaseClient(
            supabaseUrl = BuildConfig.SUPABASE_URL,
            supabaseKey = BuildConfig.SUPABASE_ANON_KEY,
        ) {
            install(Auth)
            install(Postgrest)
            install(Realtime)
            install(Storage)
        }
    }
}