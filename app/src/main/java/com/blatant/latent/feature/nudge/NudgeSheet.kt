package com.blatant.latent.feature.nudge

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTagPalette
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.core.formatDuration
import com.blatant.latent.data.NudgeClip
import com.blatant.latent.data.SocialRepository
import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.data.remote.runCatchingCancellable
import com.blatant.latent.feature.friends.FriendsRepository
import com.blatant.latent.feature.home.Avatar
import com.blatant.latent.feature.home.timeRange
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

/** Who a nudge is going to. [avatarUrl] feeds the confirmation's two avatars. */
data class NudgeTarget(
    val handle: String,
    val displayName: String,
    val avatarUrl: String? = null,
) {
    /** The first name in "Help <name> lock in". */
    val firstName: String
        get() = displayName.trim().removePrefix("@").substringBefore(' ').ifBlank { handle }
}

/** The message and recipient shown on the full-screen confirmation. */
data class NudgeConfirmation(
    val target: NudgeTarget,
    val message: String,
)

/** Everything the nudge sheet and its confirmation render. */
data class NudgeState(
    val target: NudgeTarget? = null,
    val clip: NudgeClip? = null,
    val clipLoading: Boolean = false,
    val clipLoaded: Boolean = false,
    val message: String = "",
    val sending: Boolean = false,
    val nudgingMany: Boolean = false,
    val error: String? = null,
    val status: String? = null,
    val confirmation: NudgeConfirmation? = null,
    val senderAvatarUrl: String? = null,
    val senderName: String = "You",
)

/**
 * Opens the nudge sheet from anywhere (Home's Live now row, a profile's bell,
 * Friends' hand, the study-group leaderboard). One host in the app shell draws
 * the sheet and its confirmation.
 */
object NudgeSheetPrompt {
    private val _target = MutableStateFlow<NudgeTarget?>(null)
    val target: StateFlow<NudgeTarget?> = _target.asStateFlow()

    fun show(target: NudgeTarget) {
        _target.value = target
    }

    fun hide() {
        _target.value = null
    }
}

/** The nudge composer: loads the sender's latest clip, sends, and confirms. */
class NudgeViewModel(
    private val repo: SocialRepository = SocialRepository.shared,
) : ViewModel() {

    private val _state = MutableStateFlow(NudgeState())
    val state: StateFlow<NudgeState> = _state.asStateFlow()

    private var clipJob: Job? = null

    init {
        viewModelScope.launch {
            runCatchingCancellable {
                AppDatabase.instance.profileDao().observeAll().collect { rows ->
                    val me = rows.firstOrNull { it.id == "me" }
                    _state.update {
                        it.copy(
                            senderAvatarUrl = me?.avatarUrl,
                            senderName = me?.displayName?.takeIf { name -> name.isNotBlank() } ?: "You",
                        )
                    }
                }
            }
        }
    }

    /** Prepares the sheet for [target], clearing the last nudge's state. */
    fun open(target: NudgeTarget) {
        clipJob?.cancel()
        _state.update {
            it.copy(
                target = target,
                clip = null,
                clipLoading = true,
                clipLoaded = false,
                message = "",
                sending = false,
                nudgingMany = false,
                error = null,
                status = null,
                confirmation = null,
            )
        }
        clipJob = viewModelScope.launch {
            val clip = runCatchingCancellable { repo.latestNudgeClip() }.getOrNull()
            _state.update { current ->
                if (current.target?.handle == target.handle) {
                    current.copy(clip = clip, clipLoading = false, clipLoaded = true)
                } else current
            }
        }
    }

    /** Closes the sheet and forgets the recipient. */
    fun reset() {
        clipJob?.cancel()
        clipJob = null
        _state.update {
            NudgeState(senderAvatarUrl = it.senderAvatarUrl, senderName = it.senderName)
        }
    }

    fun setMessage(value: String) {
        _state.update {
            it.copy(message = value.take(MAX_MESSAGE_LENGTH), error = null)
        }
    }

    /** Sends the typed/quick-start message to [NudgeState.target]. */
    fun send() {
        val current = _state.value
        val target = current.target ?: return
        val body = current.message.trim().take(MAX_MESSAGE_LENGTH)
        if (body.isEmpty() || current.sending || current.nudgingMany) return
        _state.update { it.copy(sending = true, error = null, status = null) }
        viewModelScope.launch {
            val clip = clipForSend()
            val why = runCatchingCancellable {
                repo.sendNudge(target.handle, body, clip?.mediaId)
            }.getOrElse { "Couldn't reach Latent. Try again." }
            if (why == null) {
                _state.update {
                    it.copy(
                        sending = false,
                        confirmation = NudgeConfirmation(target, body),
                    )
                }
            } else {
                _state.update { it.copy(sending = false, error = why) }
            }
        }
    }

    /** Existing "nudge many": everyone on your friends list who hasn't logged today. */
    fun nudgeMany() {
        val current = _state.value
        if (current.nudgingMany || current.sending) return
        _state.update { it.copy(nudgingMany = true, error = null, status = null) }
        viewModelScope.launch {
            if (!FriendsRepository.state.value.loaded) {
                runCatchingCancellable { FriendsRepository.refresh() }
            }
            val friends = FriendsRepository.state.value.friends
            val targets = friends.filter { it.loggedToday != true }
            if (targets.isEmpty()) {
                _state.update {
                    it.copy(
                        nudgingMany = false,
                        status = if (friends.isEmpty()) "No friends to nudge yet."
                        else "Everyone has logged today.",
                    )
                }
                return@launch
            }
            val clip = clipForSend()
            val body = _state.value.message.trim().take(MAX_MESSAGE_LENGTH)
                .ifBlank { SocialRepository.NUDGE_DEFAULT_MESSAGE }
            var ok = 0
            val failures = mutableListOf<String>()
            for (p in targets) {
                val why = runCatchingCancellable {
                    repo.sendNudge(p.handle, body, clip?.mediaId)
                }.getOrElse { "Couldn't reach Latent. Try again." }
                if (why == null) ok++ else failures += why
            }
            val summary = when {
                failures.isEmpty() ->
                    if (ok == 1) "Nudged 1 friend." else "Nudged $ok friends."
                ok == 0 -> failures.distinct().joinToString(" ")
                else -> "Nudged $ok · ${failures.first()}"
            }
            val failed = ok == 0 && failures.isNotEmpty()
            _state.update {
                it.copy(
                    nudgingMany = false,
                    status = if (failed) null else summary,
                    error = if (failed) summary else null,
                )
            }
        }
    }

    private suspend fun clipForSend(): NudgeClip? {
        val current = _state.value
        if (current.clipLoaded) return current.clip
        val clip = runCatchingCancellable { repo.latestNudgeClip() }.getOrNull()
        _state.update { it.copy(clip = clip, clipLoading = false, clipLoaded = true) }
        return clip
    }

    fun dismissConfirmation() {
        _state.update { it.copy(confirmation = null) }
    }

    companion object {
        const val MAX_MESSAGE_LENGTH = 100
    }
}

/** Hosts the nudge sheet (and its full-screen confirmation) above the app shell. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NudgeSheetHost() {
    val requested by NudgeSheetPrompt.target.collectAsStateWithLifecycle()
    val vm: NudgeViewModel = viewModel()
    val state by vm.state.collectAsStateWithLifecycle()

    LaunchedEffect(requested) {
        val target = requested
        if (target == null) vm.reset() else vm.open(target)
    }

    val active = state.target
    val req = requested
    if (req != null && active != null && active.handle == req.handle && state.confirmation == null) {
        ModalBottomSheet(
            onDismissRequest = { NudgeSheetPrompt.hide() },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = LatentColors.Ink,
            contentColor = LatentColors.Paper,
        ) {
            NudgeSheet(
                target = active,
                state = state,
                onMessageChange = vm::setMessage,
                onSend = vm::send,
                onNudgeMany = { NudgeGate.guard { vm.nudgeMany() } },
                onDismiss = { NudgeSheetPrompt.hide() },
            )
        }
    }

    state.confirmation?.let { confirmation ->
        NudgeConfirmationDialog(
            confirmation = confirmation,
            senderName = state.senderName,
            senderAvatarUrl = state.senderAvatarUrl,
            onClose = {
                vm.dismissConfirmation()
                NudgeSheetPrompt.hide()
            },
        )
    }
}

/** The composer sheet itself; reusable anywhere a ModalBottomSheet is already open. */
@Composable
fun NudgeSheet(
    target: NudgeTarget,
    state: NudgeState,
    onMessageChange: (String) -> Unit,
    onSend: () -> Unit,
    onNudgeMany: () -> Unit,
    onDismiss: () -> Unit,
) {
    val idle = !state.sending && !state.nudgingMany
    val canSend = state.message.trim().isNotEmpty() && idle
    Column(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(bottom = 18.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Help ${target.firstName} lock in",
                style = LatentTypography.serif.copy(fontSize = 32.sp, lineHeight = 38.sp),
                color = LatentColors.Paper,
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(12.dp))
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(LatentColors.Control)
                    .border(1.dp, LatentColors.Border, CircleShape)
                    .clickable(role = Role.Button, onClickLabel = "Close", onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Close, "Close", Modifier.size(20.dp), tint = LatentColors.Paper)
            }
        }

        Spacer(Modifier.height(18.dp))
        ClipPreview(
            clip = state.clip,
            loading = state.clipLoading,
            fallbackName = target.firstName,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )

        Spacer(Modifier.height(20.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "MESSAGE",
                style = LatentTypography.mono.copy(fontSize = 11.sp, letterSpacing = 1.5.sp),
                color = LatentColors.Text2,
            )
            Spacer(Modifier.weight(1f))
            Text(
                "${state.message.length}/${NudgeViewModel.MAX_MESSAGE_LENGTH}",
                style = LatentTypography.mono.copy(fontSize = 11.sp),
                color = LatentColors.Text2,
                modifier = Modifier.semantics { contentDescription = "${state.message.length} of ${NudgeViewModel.MAX_MESSAGE_LENGTH} characters" },
            )
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = state.message,
            onValueChange = onMessageChange,
            placeholder = { Text("Write a message", color = LatentColors.Text3) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp),
            enabled = idle,
            shape = RoundedCornerShape(16.dp),
            textStyle = LatentTypography.sans.copy(fontSize = 15.sp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = LatentColors.Accent,
                unfocusedBorderColor = LatentColors.Border,
                focusedContainerColor = LatentColors.Surface,
                unfocusedContainerColor = LatentColors.Surface,
                cursorColor = LatentColors.Accent,
                focusedTextColor = LatentColors.Paper,
                unfocusedTextColor = LatentColors.Paper,
                focusedPlaceholderColor = LatentColors.Text3,
                unfocusedPlaceholderColor = LatentColors.Text3,
            ),
        )

        Spacer(Modifier.height(16.dp))
        Text(
            "QUICK STARTS",
            style = LatentTypography.mono.copy(fontSize = 11.sp, letterSpacing = 1.5.sp),
            color = LatentColors.Text2,
        )
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            QuickStarts.forEach { quick ->
                val selected = state.message == quick
                Text(
                    quick,
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (selected) LatentColors.Accent else LatentColors.Control)
                        .border(
                            1.dp,
                            if (selected) LatentColors.Accent else LatentColors.Border,
                            RoundedCornerShape(50),
                        )
                        .clickable(enabled = idle, role = Role.Button) { onMessageChange(quick) }
                        .padding(horizontal = 16.dp, vertical = 11.dp),
                    style = LatentTypography.sans.copy(fontSize = 14.sp),
                    color = if (selected) LatentColors.OnAccent else LatentColors.Paper,
                    maxLines = 1,
                )
            }
        }

        state.error?.let { message ->
            Spacer(Modifier.height(12.dp))
            Text(
                message,
                style = LatentTypography.sans.copy(fontSize = 13.sp),
                color = LatentColors.Recording,
            )
        }
        state.status?.let { message ->
            Spacer(Modifier.height(12.dp))
            Text(
                message,
                style = LatentTypography.sans.copy(fontSize = 13.sp),
                color = LatentColors.Text2,
            )
        }

        Spacer(Modifier.height(18.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(54.dp)
                .clip(RoundedCornerShape(27.dp))
                .background(if (canSend) LatentColors.Accent else LatentColors.Control)
                .clickable(
                    enabled = canSend,
                    role = Role.Button,
                    onClickLabel = "Send nudge",
                    onClick = onSend,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (state.sending) {
                CircularProgressIndicator(
                    Modifier.size(20.dp),
                    color = LatentColors.OnAccent,
                    strokeWidth = 2.dp,
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.AutoMirrored.Rounded.Send,
                        null,
                        Modifier.size(17.dp),
                        tint = if (canSend) LatentColors.OnAccent else LatentColors.Text3,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Send nudge",
                        style = LatentTypography.sansSemibold.copy(fontSize = 15.sp),
                        color = if (canSend) LatentColors.OnAccent else LatentColors.Text3,
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(
            Modifier
                .align(Alignment.CenterHorizontally)
                .clip(RoundedCornerShape(12.dp))
                .clickable(enabled = idle, role = Role.Button, onClick = onNudgeMany)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (state.nudgingMany) {
                CircularProgressIndicator(
                    Modifier.size(14.dp),
                    color = LatentColors.Text2,
                    strokeWidth = 2.dp,
                )
            } else {
                Text("👋", style = LatentTypography.sans.copy(fontSize = 15.sp))
            }
            Spacer(Modifier.width(6.dp))
            Text(
                if (state.nudgingMany) "Nudging…" else "Nudge many",
                style = LatentTypography.sans.copy(fontSize = 15.sp),
                color = LatentColors.Paper,
            )
        }
    }
}

private val QuickStarts = listOf("Lock in", "You've got this", "Let's go")

private fun lerpColor(a: Color, b: Color, t: Float) = Color(
    red = a.red + (b.red - a.red) * t,
    green = a.green + (b.green - a.green) * t,
    blue = a.blue + (b.blue - a.blue) * t,
    alpha = 1f,
)

/** The sender's latest clip: poster up top, tag + duration + time range below. */
@Composable
private fun ClipPreview(
    clip: NudgeClip?,
    loading: Boolean,
    fallbackName: String,
    modifier: Modifier = Modifier,
) {
    val seed = clip?.tag?.takeIf { it.isNotBlank() } ?: fallbackName
    val seedTint = com.blatant.latent.core.tagColor(seed)
    val brush = remember(clip?.posterColors, seedTint) {
        val colors = clip?.posterColors.orEmpty()
        if (colors.size >= 2) {
            Brush.linearGradient(colors.take(6).map { Color(it) })
        } else {
            val tint = seedTint
            Brush.linearGradient(
                listOf(lerpColor(LatentColors.Control, tint, 0.35f), LatentColors.Surface)
            )
        }
    }
    Column(
        modifier
            .width(190.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Color.Black)
            .border(1.dp, LatentColors.Border, RoundedCornerShape(18.dp)),
    ) {
        Box(
            Modifier.fillMaxWidth().height(132.dp).background(brush),
            contentAlignment = Alignment.Center,
        ) {
            val model: Any? = clip?.thumbnailPath?.let(::File)?.takeIf { it.exists() }
                ?: clip?.thumbnailUrl
            when {
                model != null -> AsyncImage(
                    model = model,
                    contentDescription = "Your latest clip",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                loading -> CircularProgressIndicator(
                    Modifier.size(20.dp),
                    color = LatentColors.Paper,
                    strokeWidth = 2.dp,
                )
                else -> Text(
                    "No clip yet",
                    style = LatentTypography.sans.copy(fontSize = 13.sp),
                    color = LatentColors.Paper.copy(alpha = 0.72f),
                )
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp)) {
            val tag = clip?.tag?.takeIf { it.isNotBlank() }
            Text(
                (tag ?: if (loading) "YOUR CLIP" else "NO TAG").uppercase(Locale.US),
                style = LatentTypography.mono.copy(fontSize = 9.sp, letterSpacing = 1.4.sp),
                color = LatentColors.Text2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (clip != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    formatDuration(clip.durationSec),
                    style = LatentTypography.serif.copy(fontSize = 21.sp, lineHeight = 25.sp),
                    color = LatentColors.Paper,
                )
                val start = clip.startedAtSec
                if (start != null && clip.durationSec > 0) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        timeRange(start, clip.durationSec).uppercase(Locale.US),
                        style = LatentTypography.mono.copy(fontSize = 8.sp, letterSpacing = 0.6.sp),
                        color = LatentColors.Text3,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Spacer(Modifier.height(4.dp))
                Text(
                    if (loading) "Loading…" else "Send a nudge anyway",
                    style = LatentTypography.sans.copy(fontSize = 13.sp),
                    color = LatentColors.Text2,
                )
            }
        }
    }
}

/** Full-screen "sent": both faces, the message in a bubble, and Close. */
@Composable
private fun NudgeConfirmationDialog(
    confirmation: NudgeConfirmation,
    senderName: String,
    senderAvatarUrl: String?,
    onClose: () -> Unit,
) {
    val recipientName = confirmation.target.displayName.ifBlank { confirmation.target.handle }
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(LatentColors.Ink)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 28.dp),
        ) {
            Column(
                Modifier.fillMaxSize().padding(top = 64.dp, bottom = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Avatar(senderAvatarUrl, senderName, 64.dp)
                    Box(
                        Modifier
                            .padding(horizontal = 10.dp)
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(LatentColors.Control)
                            .border(1.dp, LatentColors.Border, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.Send,
                            null,
                            Modifier.size(14.dp),
                            tint = LatentColors.Accent,
                        )
                    }
                    Avatar(confirmation.target.avatarUrl, recipientName, 64.dp)
                }
                Spacer(Modifier.height(22.dp))
                Text(
                    "Nudge sent to ${confirmation.target.firstName}",
                    style = LatentTypography.serif.copy(fontSize = 26.sp, lineHeight = 32.sp),
                    color = LatentColors.Paper,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(22.dp))
                Box(
                    Modifier
                        .widthIn(max = 300.dp)
                        .clip(
                            RoundedCornerShape(
                                topStart = 22.dp,
                                topEnd = 22.dp,
                                bottomStart = 22.dp,
                                bottomEnd = 6.dp,
                            )
                        )
                        .background(LatentColors.Accent)
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                ) {
                    Text(
                        confirmation.message,
                        style = LatentTypography.sans.copy(fontSize = 16.sp, lineHeight = 22.sp),
                        color = LatentColors.OnAccent,
                    )
                }
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .clip(RoundedCornerShape(27.dp))
                        .background(LatentColors.Accent)
                        .clickable(role = Role.Button, onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "Close",
                        style = LatentTypography.sansSemibold.copy(fontSize = 16.sp),
                        color = LatentColors.OnAccent,
                    )
                }
            }
        }
    }
}
