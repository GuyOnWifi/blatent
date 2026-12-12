package com.blatant.latent.feature.auth

import android.util.Patterns
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import com.blatant.latent.BuildConfig
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.data.remote.Supabase
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.Google
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.auth.providers.builtin.IDToken
import io.github.jan.supabase.auth.providers.builtin.OTP
import io.github.jan.supabase.auth.OtpType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * One place to ask for a sign-in. Any "Sign in" button calls [show]; the single
 * [AuthSheetHost] in the app shell draws the sheet.
 */
object AuthPrompt {
    private val _visible = MutableStateFlow(false)
    val visible = _visible
    fun show() { _visible.value = true }
    fun hide() { _visible.value = false }
}

/**
 * true once signed in, false when signed out (or the build has no key), null
 * while the stored session is still loading, so screens don't flash "Sign in".
 */
@Composable
fun rememberSignedIn(): Boolean? {
    // Lifecycle-aware: a stopped screen stops watching the auth flow and picks the
    // current value straight back up on resume (sessionStatus is a StateFlow, so
    // re-subscribing replays instead of hanging in "checking").
    val id by remember { Supabase.userId }.collectAsStateWithLifecycle(initialValue = Unset)
    return if (id === Unset) null else id != null
}

private val Unset = Any()

private enum class Mode { SignIn, SignUp }

/** What the emailed code we're waiting for proves: a new account, or a password-less sign-in. */
private enum class CodeKind { SignUp, SignIn }

/** Hosts the sheet; closes itself the moment a session exists. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuthSheetHost() {
    val visible by AuthPrompt.visible.collectAsState()
    val signedIn = rememberSignedIn()
    LaunchedEffect(signedIn) { if (signedIn == true) AuthPrompt.hide() }
    if (!visible || !Supabase.enabled) return
    ModalBottomSheet(
        onDismissRequest = { AuthPrompt.hide() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = LatentColors.Surface,
        contentColor = LatentColors.Paper,
    ) {
        AuthSheetContent()
    }
}

@Composable
private fun AuthSheetContent() {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var mode by remember { mutableStateOf(Mode.SignUp) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var awaitingCode by remember { mutableStateOf(false) }
    // Which kind of code we're waiting on: a sign-up confirmation, or a
    // password-less sign-in. They verify against different OTP types.
    var codeKind by remember { mutableStateOf(CodeKind.SignUp) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    val emailOk = Patterns.EMAIL_ADDRESS.matcher(email.trim()).matches()
    val ready = emailOk && password.length >= 6 && !busy

    fun run(block: suspend () -> String?) {
        busy = true
        scope.launch {
            message = try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { friendly(e) }
            busy = false
        }
    }

    Column(
        Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 24.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            if (awaitingCode) "Check your email" else "Sign in to Latent",
            style = LatentTypography.serif.copy(fontSize = 28.sp),
            color = LatentColors.Paper,
        )

        if (awaitingCode) {
            Text(
                "We sent an 8-digit code to ${email.trim()}. Enter it to finish.",
                style = LatentTypography.sans,
                color = LatentColors.Text2,
            )
            Field(code, { code = it.filter(Char::isDigit).take(8); message = null }, "00000000",
                KeyboardType.NumberPassword, ImeAction.Done)
            Action("Verify", code.length >= 6 && !busy, busy) {
                run {
                    // The server picks the code's type from whether the account
                    // already existed: a new address gets a sign-up confirmation,
                    // an existing one a magic link. The client can't know which, so
                    // try the expected type first and fall back to the other.
                    val first = when (codeKind) {
                        CodeKind.SignUp -> OtpType.Email.SIGNUP
                        CodeKind.SignIn -> OtpType.Email.MAGIC_LINK
                    }
                    val second = when (codeKind) {
                        CodeKind.SignUp -> OtpType.Email.MAGIC_LINK
                        CodeKind.SignIn -> OtpType.Email.SIGNUP
                    }
                    try {
                        Supabase.client.auth.verifyEmailOtp(first, email.trim(), code)
                    } catch (e: Exception) {
                        if (Supabase.client.auth.currentSessionOrNull() != null) throw e
                        Supabase.client.auth.verifyEmailOtp(second, email.trim(), code)
                    }
                    null
                }
            }
            Link("Send a new code") {
                run {
                    when (codeKind) {
                        CodeKind.SignUp -> Supabase.client.auth.resendEmail(OtpType.Email.SIGNUP, email.trim())
                        CodeKind.SignIn -> Supabase.client.auth.signInWith(OTP) {
                            this.email = email.trim()
                            createUser = true
                        }
                    }
                    "New code sent."
                }
            }
            Link("Back") { awaitingCode = false; code = ""; message = null }
        } else {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(LatentColors.Control).padding(4.dp),
            ) {
                Tab("Create account", mode == Mode.SignUp, Modifier.weight(1f)) { mode = Mode.SignUp; message = null }
                Tab("Sign in", mode == Mode.SignIn, Modifier.weight(1f)) { mode = Mode.SignIn; message = null }
            }
            Field(email, { email = it; message = null }, "you@example.com", KeyboardType.Email, ImeAction.Next)
            Field(password, { password = it; message = null }, "Password (6+ characters)",
                KeyboardType.Password, ImeAction.Done, secret = true)
            Action(if (mode == Mode.SignUp) "Create account" else "Sign in", ready, busy) {
                run {
                    val e = email.trim()
                    if (mode == Mode.SignUp) {
                        Supabase.client.auth.signUpWith(Email) { this.email = e; this.password = password }
                        // Latent confirms by emailed code; a session only exists after verifying it.
                        if (Supabase.client.auth.currentSessionOrNull() == null) {
                            codeKind = CodeKind.SignUp
                            awaitingCode = true
                        }
                    } else {
                        try {
                            Supabase.client.auth.signInWith(Email) { this.email = e; this.password = password }
                        } catch (ex: Exception) {
                            if (ex.message?.contains("not confirmed", ignoreCase = true) == true) {
                                Supabase.client.auth.resendEmail(OtpType.Email.SIGNUP, e)
                                codeKind = CodeKind.SignUp
                                awaitingCode = true
                            } else throw ex
                        }
                    }
                    null
                }
            }
            // The iPhone app signs you in with an emailed code and no password at
            // all — and creates the account from that same code when the address is
            // new. Ask for one here too; it works for every account, password or not.
            Link("Email me a code instead") {
                if (!emailOk) {
                    message = "Enter your email first."
                    return@Link
                }
                run {
                    val e = email.trim()
                    Supabase.client.auth.signInWith(OTP) {
                        this.email = e
                        createUser = true
                    }
                    codeKind = CodeKind.SignIn
                    awaitingCode = true
                    null
                }
            }
            if (BuildConfig.GOOGLE_WEB_CLIENT_ID.isNotBlank()) {
                Box(
                    Modifier
                        .fillMaxWidth().height(48.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(LatentColors.Control)
                        .clickable(enabled = !busy) {
                            run { signInWithGoogle(context); null }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Continue with Google", style = LatentTypography.sansSemibold, color = LatentColors.Paper)
                }
            }
        }

        message?.let { Text(it, style = LatentTypography.sans.copy(fontSize = 13.sp), color = LatentColors.Text2) }
        Spacer(Modifier.height(16.dp))
    }
}

/** Credential Manager → Google ID token → Supabase. Needs a web client id Latent's project trusts. */
private suspend fun signInWithGoogle(context: android.content.Context) {
    val option = GetSignInWithGoogleOption.Builder(BuildConfig.GOOGLE_WEB_CLIENT_ID).build()
    val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
    val result = CredentialManager.create(context).getCredential(context, request)
    val token = GoogleIdTokenCredential.createFrom(result.credential.data).idToken
    Supabase.client.auth.signInWith(IDToken) {
        idToken = token
        provider = Google
    }
}

private fun friendly(e: Exception): String {
    val m = e.message.orEmpty()
    return when {
        m.contains("invalid login", true) -> "That email and password don't match."
        m.contains("already registered", true) || m.contains("already been registered", true) ->
            "That email already has an account. Try signing in."
        m.contains("expired", true) || m.contains("invalid", true) && m.contains("token", true) ->
            "That code didn't work. Check it or ask for a new one."
        m.contains("rate limit", true) -> "Too many tries. Wait a minute and try again."
        m.isBlank() -> "Couldn't reach Latent. Try again."
        else -> m.lineSequence().first().take(140)
    }
}

@Composable
private fun Tab(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) LatentColors.Paper else LatentColors.Control)
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = LatentTypography.sansSemibold.copy(fontSize = 14.sp),
            color = if (selected) LatentColors.Ink else LatentColors.Text2,
        )
    }
}

@Composable
private fun Field(
    value: String,
    onChange: (String) -> Unit,
    hint: String,
    type: KeyboardType,
    ime: ImeAction,
    secret: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        placeholder = { Text(hint, color = LatentColors.Text3) },
        singleLine = true,
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = type, imeAction = ime),
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = LatentColors.Accent,
            unfocusedBorderColor = LatentColors.Border,
            focusedContainerColor = LatentColors.Control,
            unfocusedContainerColor = LatentColors.Control,
            cursorColor = LatentColors.Accent,
            focusedTextColor = LatentColors.Paper,
            unfocusedTextColor = LatentColors.Paper,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}

/** The butter action: the one thing this sheet wants you to press. */
@Composable
private fun Action(label: String, enabled: Boolean, busy: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth().height(50.dp)
            .clip(RoundedCornerShape(25.dp))
            .background(if (enabled) LatentColors.Accent else LatentColors.Control)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (busy) CircularProgressIndicator(Modifier.height(18.dp), color = LatentColors.OnAccent, strokeWidth = 2.dp)
        else Text(
            label,
            style = LatentTypography.sansSemibold.copy(fontSize = 16.sp),
            color = if (enabled) LatentColors.OnAccent else LatentColors.Text3,
        )
    }
}

@Composable
private fun Link(label: String, onClick: () -> Unit) {
    Text(
        label,
        style = LatentTypography.sans.copy(fontSize = 14.sp),
        color = LatentColors.Text2,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 8.dp),
    )
}
