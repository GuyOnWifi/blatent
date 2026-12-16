package com.blatant.latent.feature.nudge

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.blatant.latent.core.LatentColors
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

@Composable
fun NudgeGateDialog(onDismiss: () -> Unit, onStart: () -> Unit) {
    // Dialog's window dims the screen behind it, like the native alert.
    Dialog(onDismissRequest = onDismiss) {
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) { detectTapGestures(onTap = { onDismiss() }) },
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .padding(horizontal = 28.dp)
                    .widthIn(max = 320.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(26.dp))
                    .background(LatentColors.Surface)
                    .border(1.dp, LatentColors.Border, RoundedCornerShape(26.dp))
                    .pointerInput(Unit) { detectTapGestures { } }
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    "Log a session first",
                    style = LatentTypography.sansSemibold.copy(fontSize = 17.sp, lineHeight = 22.sp),
                    color = LatentColors.Paper,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Log 25 minutes today to nudge your friends.",
                    style = LatentTypography.sans.copy(fontSize = 15.sp, lineHeight = 21.sp),
                    color = LatentColors.Text2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(18.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GateButton("Not now", accent = false, modifier = Modifier.weight(1f), onClick = onDismiss)
                    GateButton("Start a session", accent = true, modifier = Modifier.weight(1f), onClick = onStart)
                }
            }
        }
    }
}

@Composable
private fun GateButton(label: String, accent: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .height(48.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (accent) LatentColors.Accent else LatentColors.Control)
            .border(1.dp, if (accent) LatentColors.Accent else LatentColors.Border, RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = LatentTypography.sansSemibold.copy(fontSize = 15.sp),
            color = if (accent) LatentColors.OnAccent else LatentColors.Paper,
            maxLines = 1,
        )
    }
}
