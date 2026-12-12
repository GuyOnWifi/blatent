package com.blatant.latent

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.blatant.latent.core.LatentTheme
import com.blatant.latent.ui.LatentRoot

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Ink canvas everywhere: light status/nav icons regardless of system theme.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        com.blatant.latent.ui.DeepLinks.submit(intent?.dataString)
        setContent {
            LatentTheme {
                LatentRoot()
            }
        }
    }

    /** A notification tap while we're already running: the graph never sees it. */
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        com.blatant.latent.ui.DeepLinks.submit(intent.dataString)
    }
}