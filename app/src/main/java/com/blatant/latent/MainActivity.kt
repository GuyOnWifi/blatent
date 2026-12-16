package com.blatant.latent

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.remember
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import com.blatant.latent.core.LatentTheme
import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.feature.auth.AuthPrompt
import com.blatant.latent.ui.LatentRoot
import io.github.jan.supabase.auth.handleDeeplinks

class MainActivity : ComponentActivity() {
    private var nav: NavHostController? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        // Ink canvas everywhere: light status/nav icons regardless of system theme.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        // Portrait everywhere; Record alone flips to reverse portrait (and turns
        // its glyphs) while a session is actively recording.
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        setContent {
            LatentTheme {
                val controller = rememberNavController()
                // Captured once for onNewIntent; the same instance the NavHost uses.
                remember(controller) { nav = controller }
                LatentRoot(controller)
            }
        }
        handleAuthLink(intent)
        // Invite links have no NavHost deep link (they need a lookup first), so a
        // cold start hands them to the same queue a warm one uses.
        if (savedInstanceState == null &&
            com.blatant.latent.feature.friends.InviteLinks.codeFrom(intent?.dataString) != null
        ) {
            com.blatant.latent.ui.DeepLinks.submit(intent?.dataString)
        }
    }

    // singleTop: a link that arrives while the app is alive lands on this instance
    // instead of stacking a second MainActivity with its own NavHost.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // Same path as a cold start: LatentRoot waits for the graph, then navigates.
        com.blatant.latent.ui.DeepLinks.submit(intent.dataString)
        handleAuthLink(intent)
    }

    /** The reset email's link: import its session and open the Set a new password step. */
    private fun handleAuthLink(intent: Intent?) {
        val uri = intent?.dataString
        if (intent == null || !Supabase.enabled || !Supabase.isRecoveryLink(uri)) return
        AuthPrompt.startRecovery()
        Supabase.client.handleDeeplinks(intent) { }
    }
}
