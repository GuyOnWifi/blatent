package com.blatant.latent.feature.auth

import android.util.Patterns
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blatant.latent.BuildConfig
import com.blatant.latent.R
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.data.remote.Supabase
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import io.github.jan.supabase.auth.OtpType
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.Google
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.auth.providers.builtin.IDToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * One place to ask for a sign-in. Any "Sign in" button calls [show]; the single
 * [AuthSheetHost] in the app shell draws the full-screen flow (Welcome back,
 * then the email page). Kept named AuthSheet* so existing call sites stay put.
 */
object AuthPrompt {
    private val _visible = MutableStateFlow(false)
    val visible = _visible
    private val _recovering = MutableStateFlow(false)
    /** True from the tap on the reset-email link until a new password is saved. */
    val recovering = _recovering
    fun show() { _visible.value = true }
    fun hide() { _visible.value = false; _recovering.value = false }
    fun startRecovery() { _recovering.value = true; _visible.value = true }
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

private enum class AuthPage { Options, Email }

/** Full-screen auth flow, matching iOS: Welcome back first, email on its own page. */
@Composable
fun AuthSheetHost() {
    val visible by AuthPrompt.visible.collectAsState()
    val signedIn = rememberSignedIn()
    val recovering by AuthPrompt.recovering.collectAsState()
    // The recovery link signs you in; keep the flow up for the new-password step.
    LaunchedEffect(signedIn, recovering) { if (signedIn == true && !recovering) AuthPrompt.hide() }
    if (!visible || !Supabase.enabled) return

    // Recreated whenever the flow opens, so it always starts on Welcome back.
    var page by remember { mutableStateOf(AuthPage.Options) }
    Dialog(
        onDismissRequest = {
            when {
                !recovering && page == AuthPage.Email -> page = AuthPage.Options
                else -> AuthPrompt.hide()
            }
        },
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(Modifier.fillMaxSize().background(LatentColors.Ink)) {
            when {
                recovering -> NewPasswordContent()
                page == AuthPage.Options -> WelcomeBackContent(
                    onBack = { AuthPrompt.hide() },
                    onEmail = { page = AuthPage.Email },
                )
                else -> EmailContent(onBack = { page = AuthPage.Options })
            }
        }
    }
}

/** Shared chrome: back chevron, centered Latent wordmark, centered scrolling body. */
@Composable
private fun AuthScreenShell(
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(LatentColors.Ink)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Box(Modifier.fillMaxWidth().height(56.dp)) {
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 8.dp)
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClickLabel = "Back", onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.AutoMirrored.Rounded.ArrowBack,
                    "Back",
                    Modifier.size(22.dp),
                    tint = LatentColors.Paper,
                )
            }
            Image(
                painterResource(R.drawable.wordmark),
                contentDescription = "Latent.",
                modifier = Modifier.align(Alignment.Center).height(34.dp),
            )
        }
        Box(
            Modifier.weight(1f).fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                content = content,
            )
        }
    }
}

/** "Welcome back": Apple, Google, email, and the Terms line. */
@Composable
private fun WelcomeBackContent(onBack: () -> Unit, onEmail: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    AuthScreenShell(onBack) {
        Text(
            "Welcome back",
            style = LatentTypography.sansSemibold.copy(fontSize = 32.sp, lineHeight = 38.sp),
            color = LatentColors.Paper,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(28.dp))
        AuthOption(
            label = "Continue with Apple",
            background = LatentColors.Paper,
            foreground = LatentColors.Ink,
            enabled = !busy,
            onClick = {
                // No Apple Services ID/client secret in this build: say so instead of
                // launching a browser path that can never complete.
                message = "Apple sign-in isn't available on Android yet. Use Google or email instead."
            },
            icon = { Icon(AppleLogo, null, Modifier.size(22.dp), tint = LatentColors.Ink) },
        )
        Spacer(Modifier.height(12.dp))
        AuthOption(
            label = "Continue with Google",
            background = LatentColors.Control,
            foreground = LatentColors.Paper,
            bordered = true,
            enabled = !busy,
            onClick = {
                if (BuildConfig.GOOGLE_WEB_CLIENT_ID.isBlank()) {
                    message = "Google sign-in isn't set up in this build. Use email instead."
                } else {
                    busy = true
                    message = null
                    scope.launch {
                        try {
                            signInWithGoogle(context)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            message = friendly(e)
                        }
                        busy = false
                    }
                }
            },
            icon = {
                Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                    Text(
                        "G",
                        style = LatentTypography.sansSemibold.copy(fontSize = 19.sp),
                        color = LatentColors.Paper,
                    )
                }
            },
        )
        Spacer(Modifier.height(12.dp))
        AuthOption(
            label = "Continue with email",
            background = LatentColors.Control,
            foreground = LatentColors.Paper,
            bordered = true,
            enabled = !busy,
            onClick = { message = null; onEmail() },
            icon = {
                Icon(Icons.Rounded.Email, null, Modifier.size(22.dp), tint = LatentColors.Paper)
            },
        )
        message?.let {
            Spacer(Modifier.height(14.dp))
            Text(
                it,
                style = LatentTypography.sans.copy(fontSize = 13.sp),
                color = LatentColors.Text2,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(24.dp))
        TermsAgreement()
    }
}

/** The email path: a full page titled "Sign in", with sign-up kept reachable. */
@Composable
private fun EmailContent(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf(Mode.SignIn) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var awaitingCode by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    val emailOk = Patterns.EMAIL_ADDRESS.matcher(email.trim()).matches()
    val ready = emailOk && password.length >= 6

    fun run(block: suspend () -> String?) {
        busy = true
        message = null
        scope.launch {
            message = try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { friendly(e) }
            busy = false
        }
    }

    AuthScreenShell(onBack) {
        if (awaitingCode) {
            Text(
                "Check your email",
                style = LatentTypography.sansSemibold.copy(fontSize = 30.sp, lineHeight = 36.sp),
                color = LatentColors.Paper,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                "We sent an 8-digit code to ${email.trim()}. Enter it to finish.",
                style = LatentTypography.sans.copy(fontSize = 15.sp, lineHeight = 21.sp),
                color = LatentColors.Text2,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(20.dp))
            Field(code, { code = it.filter(Char::isDigit).take(8); message = null }, "00000000",
                KeyboardType.NumberPassword, ImeAction.Done)
            Spacer(Modifier.height(20.dp))
            Action("Verify", code.length >= 6, busy) {
                run {
                    Supabase.client.auth.verifyEmailOtp(OtpType.Email.SIGNUP, email.trim(), code)
                    null
                }
            }
            Link("Send a new code") {
                run {
                    Supabase.client.auth.resendEmail(OtpType.Email.SIGNUP, email.trim())
                    "New code sent."
                }
            }
            Link("Back") { awaitingCode = false; code = ""; message = null }
            message?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, style = LatentTypography.sans.copy(fontSize = 13.sp), color = LatentColors.Text2)
            }
            Spacer(Modifier.height(16.dp))
            TermsAgreement()
        } else {
            Text(
                if (mode == Mode.SignIn) "Sign in" else "Create account",
                style = LatentTypography.sansSemibold.copy(fontSize = 30.sp, lineHeight = 36.sp),
                color = LatentColors.Paper,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(28.dp))
            Field(email, { email = it; message = null }, "Email", KeyboardType.Email, ImeAction.Next)
            Spacer(Modifier.height(12.dp))
            Field(
                password,
                { password = it; message = null },
                if (mode == Mode.SignUp) "Password (6+ characters)" else "Password",
                KeyboardType.Password,
                ImeAction.Done,
                secret = true,
            )
            Spacer(Modifier.height(20.dp))
            Action(if (mode == Mode.SignUp) "Create account" else "Sign in", ready, busy) {
                run {
                    val e = email.trim()
                    if (mode == Mode.SignUp) {
                        Supabase.client.auth.signUpWith(Email) { this.email = e; this.password = password }
                        // Latent confirms new accounts by emailed code; a session only exists after verifying it.
                        if (Supabase.client.auth.currentSessionOrNull() == null) {
                            awaitingCode = true
                        }
                    } else {
                        try {
                            Supabase.client.auth.signInWith(Email) { this.email = e; this.password = password }
                        } catch (ex: Exception) {
                            if (ex.message?.contains("not confirmed", ignoreCase = true) == true) {
                                Supabase.client.auth.resendEmail(OtpType.Email.SIGNUP, e)
                                awaitingCode = true
                            } else throw ex
                        }
                    }
                    null
                }
            }
            if (mode == Mode.SignIn) {
                // For accounts with no password (made with Apple or Google on iPhone).
                Link("Forgot password?") {
                    if (!emailOk) {
                        message = "Enter your email first."
                        return@Link
                    }
                    run {
                        Supabase.client.auth.resetPasswordForEmail(email.trim(), redirectUrl = Supabase.AUTH_REDIRECT)
                        "Check your email for a link to set a new password."
                    }
                }
            }
            message?.let {
                Spacer(Modifier.height(4.dp))
                Text(
                    it,
                    style = LatentTypography.sans.copy(fontSize = 13.sp),
                    color = LatentColors.Text2,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.height(12.dp))
            TermsAgreement()
            Spacer(Modifier.height(8.dp))
            Link(if (mode == Mode.SignIn) "New to Latent? Create account" else "Already have an account? Sign in") {
                mode = if (mode == Mode.SignIn) Mode.SignUp else Mode.SignIn
                message = null
            }
        }
    }
}

/** "Set a new password": runs under the session the recovery link created. */
@Composable
private fun NewPasswordContent() {
    val scope = rememberCoroutineScope()
    val signedIn = rememberSignedIn()
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    AuthScreenShell(onBack = { AuthPrompt.hide() }) {
        Text(
            "Set a new password",
            style = LatentTypography.sansSemibold.copy(fontSize = 28.sp, lineHeight = 34.sp),
            color = LatentColors.Paper,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Field(password, { password = it; message = null }, "New password (6+ characters)",
            KeyboardType.Password, ImeAction.Done, secret = true)
        Spacer(Modifier.height(20.dp))
        Action("Save password", password.length >= 6 && signedIn == true, busy) {
            busy = true
            message = null
            scope.launch {
                try {
                    Supabase.client.auth.updateUser { this.password = password }
                    AuthPrompt.hide() // stays signed in
                } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    message = friendly(e)
                }
                busy = false
            }
        }
        message?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, style = LatentTypography.sans.copy(fontSize = 13.sp), color = LatentColors.Text2)
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun AuthOption(
    label: String,
    background: Color,
    foreground: Color,
    bordered: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(28.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(shape)
            .background(background)
            .then(if (bordered) Modifier.border(1.dp, LatentColors.Border, shape) else Modifier)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (enabled) 1f else 0.55f),
    ) {
        Box(Modifier.align(Alignment.CenterStart).padding(start = 22.dp)) { icon() }
        Text(
            label,
            Modifier.align(Alignment.Center).padding(horizontal = 48.dp),
            style = LatentTypography.sansSemibold.copy(fontSize = 16.sp),
            color = foreground,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun TermsAgreement() {
    val uri = LocalUriHandler.current
    val linkStyle = LatentTypography.sans.copy(fontSize = 13.sp, lineHeight = 18.sp)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            "By continuing, you agree to our",
            style = linkStyle,
            color = LatentColors.Text2,
            textAlign = TextAlign.Center,
        )
        Row(
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Terms",
                style = linkStyle,
                color = LatentColors.Paper,
                textDecoration = TextDecoration.Underline,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { runCatching { uri.openUri("https://trylatent.co/terms") } }
                    .padding(horizontal = 4.dp, vertical = 4.dp),
            )
            Text("and", style = linkStyle, color = LatentColors.Text2)
            Text(
                "Privacy Policy",
                style = linkStyle,
                color = LatentColors.Paper,
                textDecoration = TextDecoration.Underline,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { runCatching { uri.openUri("https://trylatent.co/privacy") } }
                    .padding(horizontal = 4.dp, vertical = 4.dp),
            )
        }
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
        m.contains("cancel", true) || m.contains("no credential", true) -> "Google sign-in didn't finish."
        m.contains("rate limit", true) -> "Too many tries. Wait a minute and try again."
        m.isBlank() -> "Couldn't reach Latent. Try again."
        else -> m.lineSequence().first().take(140)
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
        shape = RoundedCornerShape(16.dp),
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
    val active = enabled && !busy
    Box(
        Modifier
            .fillMaxWidth().height(52.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(if (enabled) LatentColors.Accent else LatentColors.Control)
            .clickable(enabled = active, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = LatentColors.OnAccent, strokeWidth = 2.dp)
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

/** Apple mark (simple-icons path, 24×24) for the white "Continue with Apple" button. */
private val AppleLogo: ImageVector by lazy {
    ImageVector.Builder(
        name = "Apple",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(17.05f, 20.28f)
            curveToRelative(-0.98f, 0.95f, -2.05f, 0.8f, -3.08f, 0.35f)
            curveToRelative(-1.09f, -0.46f, -2.09f, -0.48f, -3.24f, 0f)
            curveToRelative(-1.44f, 0.62f, -2.2f, 0.44f, -3.06f, -0.35f)
            curveTo(2.79f, 15.25f, 3.51f, 7.59f, 9.05f, 7.31f)
            curveToRelative(1.35f, 0.07f, 2.29f, 0.74f, 3.08f, 0.8f)
            curveToRelative(1.18f, -0.24f, 2.31f, -0.93f, 3.57f, -0.84f)
            curveToRelative(1.51f, 0.12f, 2.65f, 0.72f, 3.4f, 1.8f)
            curveToRelative(-3.12f, 1.87f, -2.38f, 5.98f, 0.48f, 7.13f)
            curveToRelative(-0.57f, 1.5f, -1.31f, 2.99f, -2.54f, 4.09f)
            close()
            moveTo(12.03f, 7.25f)
            curveToRelative(-0.15f, -2.23f, 1.66f, -4.07f, 3.74f, -4.25f)
            curveToRelative(0.29f, 2.58f, -2.34f, 4.5f, -3.74f, 4.25f)
            close()
        }
    }.build()
}
