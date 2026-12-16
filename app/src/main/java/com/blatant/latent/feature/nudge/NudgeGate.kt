package com.blatant.latent.feature.nudge

import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.data.Session
import com.blatant.latent.data.SessionRepository
import com.blatant.latent.data.StatsRepository
import com.blatant.latent.data.local.AppDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn

/**
 * Native nudge gate: nudging a friend needs your own 25 minutes logged today.
 * Every place that offers a nudge goes through [guard]; when you haven't logged
 * yet it raises the "Log a session first" dialog instead of nudging.
 */
object NudgeGate {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Your sessions on this account; null until Room first answers. */
    private val sessions: StateFlow<List<Session>?> by lazy {
        SessionRepository(AppDatabase.instance).sessions
            .stateIn(scope, SharingStarted.Eagerly, null)
    }

    private val _visible = MutableStateFlow(false)
    val visible: StateFlow<Boolean> = _visible.asStateFlow()

    /**
     * Whether today's logged time clears the bar. Read fresh on every call so the
     * answer rolls over at local midnight. Unknown (still loading) lets the nudge
     * through rather than blocking on a slow first read.
     */
    fun canNudge(): Boolean {
        val list = runCatching { sessions.value }.getOrNull() ?: return true
        return StatsRepository.canNudge(list)
    }

    /** Runs [action] when you may nudge; otherwise shows the gate dialog. */
    fun guard(action: () -> Unit) {
        if (canNudge()) action() else _visible.value = true
    }

    /** Starts reading sessions early so the first tap already has an answer. */
    fun warm() {
        runCatching { sessions }
    }

    fun hide() {
        _visible.value = false
    }
}

/** Hosts the "Log a session first" dialog above the app shell. */
@Composable
fun NudgeGateHost(onStartSession: () -> Unit) {
    val visible by NudgeGate.visible.collectAsState()
    if (!visible) return
    NudgeGateDialog(
        onDismiss = { NudgeGate.hide() },
        onStart = {
            NudgeGate.hide()
            onStartSession()
        },
    )
}

/** Corner radius of the glass card; shared by the Compose clip and the window blur region. */
private val GateCorner = 32.dp

@Composable
fun NudgeGateDialog(onDismiss: () -> Unit, onStart: () -> Unit) {
    // The dialog window wraps just the card, so on Android 12+ the window's
    // background blur frosts only the card's area and the feed shows through it.
    // Tapping outside the card still dismisses (platform outside-touch).
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val view = LocalView.current
        val density = LocalDensity.current
        val window = (view.parent as? DialogWindowProvider)?.window
        var blurOn by remember { mutableStateOf(false) }
        DisposableEffect(window) {
            var cleanup: () -> Unit = {}
            if (window != null) {
                window.setLayout(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT)
                window.setGravity(Gravity.CENTER)
                // Light scrim: the post behind stays visible.
                window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                window.setDimAmount(0.28f)
                val radiusPx = with(density) { GateCorner.toPx() }
                // Transparent, but its rounded outline is what clips the blur region.
                window.setBackgroundDrawable(
                    GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = radiusPx
                        setColor(android.graphics.Color.TRANSPARENT)
                    },
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val wm = view.context.getSystemService(WindowManager::class.java)
                    val blurPx = with(density) { 28.dp.roundToPx() }
                    val apply = { enabled: Boolean ->
                        blurOn = enabled
                        window.setBackgroundBlurRadius(if (enabled) blurPx else 0)
                    }
                    if (wm != null) {
                        val listener = java.util.function.Consumer<Boolean> { apply(it) }
                        wm.addCrossWindowBlurEnabledListener(listener)
                        apply(wm.isCrossWindowBlurEnabled)
                        cleanup = { wm.removeCrossWindowBlurEnabledListener(listener) }
                    }
                }
            }
            onDispose { cleanup() }
        }

        val shape = RoundedCornerShape(GateCorner)
        val screenW = LocalConfiguration.current.screenWidthDp.dp
        // Frosted when the platform blurs behind us; a denser grey glass otherwise
        // so the copy stays readable without the blur.
        val tint = if (blurOn) GlassTint else GlassTintNoBlur
        Column(
            Modifier
                .width(minOf(screenW - 56.dp, 340.dp))
                .clip(shape)
                .background(tint)
                .border(0.75.dp, GlassEdge, shape)
                .padding(horizontal = 22.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.Start,
        ) {
            Text(
                "Log a session first",
                style = LatentTypography.sansSemibold.copy(fontSize = 18.sp, lineHeight = 23.sp),
                color = Color.White,
                textAlign = TextAlign.Start,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Log 25 minutes today to nudge your friends.",
                style = LatentTypography.sans.copy(fontSize = 15.sp, lineHeight = 21.sp),
                color = Color.White.copy(alpha = 0.72f),
                textAlign = TextAlign.Start,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GateButton("Not now", modifier = Modifier.weight(1f), onClick = onDismiss)
                GateButton("Start a session", modifier = Modifier.weight(1f), onClick = onStart)
            }
        }
    }
}

private val GlassTint = Color(0xFF2C2C30).copy(alpha = 0.55f)
private val GlassTintNoBlur = Color(0xFF26262A).copy(alpha = 0.92f)
private val GlassEdge = Color.White.copy(alpha = 0.16f)
private val PillGlass = Color.White.copy(alpha = 0.14f)

/** Both actions are the same translucent grey pill with white text. */
@Composable
private fun GateButton(label: String, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .height(48.dp)
            .clip(RoundedCornerShape(50))
            .background(PillGlass)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = LatentTypography.sansSemibold.copy(fontSize = 15.sp),
            color = Color.White,
            maxLines = 1,
        )
    }
}
