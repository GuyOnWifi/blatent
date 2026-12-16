package com.blatant.latent.feature.settings

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.data.local.ProfileRow
import com.blatant.latent.data.remote.Supabase
import com.blatant.latent.feature.profile.ProfileViewModel
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.flow.first

/**
 * The Edit profile page's form, hoisted so the shared Settings header can show
 * Save (enabled only once something differs from what was loaded).
 */
@Stable
internal class EditProfileState {
    var loaded by mutableStateOf(false)
        private set
    var saving by mutableStateOf(false)
    var name by mutableStateOf("")
    var handle by mutableStateOf("")
    var bio by mutableStateOf("")
    private var initialName by mutableStateOf("")
    private var initialHandle by mutableStateOf("")
    private var initialBio by mutableStateOf("")

    val changed: Boolean
        get() = loaded && (name != initialName || handle != initialHandle || bio != initialBio)

    val canSave: Boolean get() = changed && handle.isNotBlank() && !saving

    fun load(row: ProfileRow?) {
        if (loaded) return
        initialName = row?.displayName.orEmpty()
        initialHandle = row?.handle.orEmpty()
        initialBio = row?.bio.orEmpty()
        name = initialName
        handle = initialHandle
        bio = initialBio
        loaded = true
    }

    /** Opening the page again starts from what is saved, not from an abandoned edit. */
    fun reset() {
        loaded = false
        saving = false
    }

    fun markSaved() {
        initialName = name
        initialHandle = handle
        initialBio = bio
        saving = false
    }
}

private const val BIO_MAX = 120

@Composable
internal fun EditProfilePane(state: EditProfileState) {
    val context = LocalContext.current
    val me by produceState<ProfileRow?>(null) {
        AppDatabase.instance.profileDao().observeAll().collect { rows ->
            value = rows.firstOrNull { it.id == ProfileViewModel.ME_ID }
        }
    }
    LaunchedEffect(state.loaded) {
        if (!state.loaded) {
            val row = AppDatabase.instance.profileDao().observeAll().first()
                .firstOrNull { it.id == ProfileViewModel.ME_ID }
            state.load(row)
        }
    }
    val account = remember {
        if (!Supabase.enabled) null
        else runCatching { Supabase.client.auth.currentUserOrNull() }.getOrNull()
    }
    val email = account?.email?.takeIf { it.isNotBlank() }
    val phone = account?.phone?.takeIf { it.isNotBlank() }
    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Spacer(Modifier.height(8.dp))
        // Profile photo + Edit.
        Row(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EditAvatar(state.name.ifBlank { me?.displayName.orEmpty() }, state.handle, me?.avatarUrl)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "Profile photo",
                    style = LatentTypography.sansSemibold.copy(fontSize = 16.sp),
                    color = LatentColors.Paper,
                )
                Text(
                    "Shown on your profile and posts",
                    style = LatentTypography.sans.copy(fontSize = 13.sp, lineHeight = 17.sp),
                    color = LatentColors.Text2,
                )
            }
            Box(
                Modifier
                    .height(34.dp)
                    .clip(RoundedCornerShape(17.dp))
                    .background(LatentColors.Control)
                    .clickable(role = Role.Button, onClickLabel = "Edit profile photo") {
                        toast("Changing your photo from Android is coming soon.")
                    }
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("Edit", style = LatentTypography.sansSemibold.copy(fontSize = 14.sp), color = LatentColors.Paper)
            }
        }

        Spacer(Modifier.height(18.dp))
        Text(
            "PERSONAL DETAILS",
            style = LatentTypography.mono,
            color = LatentColors.Text3,
            modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
        )
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(LatentColors.Surface),
        ) {
            FieldRow(
                label = "Name",
                value = state.name,
                placeholder = "Your name",
                onChange = { state.name = it.take(50) },
                capitalization = KeyboardCapitalization.Words,
            )
            Hairline()
            FieldRow(
                label = "Username",
                value = state.handle,
                placeholder = "username",
                prefix = "@",
                onChange = { v ->
                    state.handle = v.filter { c -> c.isLetterOrDigit() || c == '_' || c == '.' }.lowercase().take(30)
                },
                keyboardType = KeyboardType.Ascii,
            )
            Hairline()
            FieldRow(
                label = "Bio",
                value = state.bio,
                placeholder = "Add a bio",
                onChange = { state.bio = it.take(BIO_MAX) },
                capitalization = KeyboardCapitalization.Sentences,
                singleLine = false,
            )
            Hairline()
            StaticRow(label = "Email", value = email ?: "Not set", dim = email == null)
            Hairline()
            StaticRow(
                label = "Phone",
                value = phone ?: "Add your number",
                dim = phone == null,
                chevron = true,
                onClick = { toast("Adding a phone number from Android is coming soon.") },
            )
        }
        if (state.loaded && state.handle.isBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                "Your username can't be empty.",
                style = LatentTypography.sans.copy(fontSize = 13.sp),
                color = LatentColors.Recording,
                modifier = Modifier.padding(start = 4.dp),
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun EditAvatar(name: String, handle: String, url: String?) {
    Box(
        Modifier
            .size(64.dp)
            .clip(CircleShape)
            .background(LatentColors.Paper),
        contentAlignment = Alignment.Center,
    ) {
        if (url != null) {
            AsyncImage(url, null, Modifier.size(64.dp), contentScale = ContentScale.Crop)
        } else {
            val letter = (name.trim().firstOrNull() ?: handle.firstOrNull() ?: 'L').uppercaseChar().toString()
            Text(letter, style = LatentTypography.sansSemibold.copy(fontSize = 26.sp), color = LatentColors.Ink)
        }
    }
}

private val LabelWidth = 96.dp
private val ValueStyle: TextStyle
    @Composable get() = LatentTypography.sans.copy(fontSize = 16.sp, lineHeight = 21.sp)

@Composable
private fun FieldRow(
    label: String,
    value: String,
    placeholder: String,
    onChange: (String) -> Unit,
    prefix: String? = null,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.None,
    keyboardType: KeyboardType = KeyboardType.Text,
    singleLine: Boolean = true,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
    ) {
        Text(
            label,
            Modifier.width(LabelWidth),
            style = LatentTypography.sansSemibold.copy(fontSize = 16.sp),
            color = LatentColors.Paper,
        )
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            if (prefix != null) {
                Text(prefix, style = ValueStyle, color = LatentColors.Text2)
            }
            Box(Modifier.weight(1f)) {
                if (value.isEmpty()) {
                    Text(placeholder, style = ValueStyle, color = LatentColors.Text3)
                }
                BasicTextField(
                    value = value,
                    onValueChange = onChange,
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = ValueStyle.copy(color = LatentColors.Paper),
                    singleLine = singleLine,
                    maxLines = if (singleLine) 1 else 4,
                    cursorBrush = SolidColor(LatentColors.Accent),
                    keyboardOptions = KeyboardOptions(
                        capitalization = capitalization,
                        keyboardType = keyboardType,
                        autoCorrectEnabled = keyboardType == KeyboardType.Text,
                        imeAction = if (singleLine) ImeAction.Next else ImeAction.Default,
                    ),
                )
            }
        }
    }
}

@Composable
private fun StaticRow(
    label: String,
    value: String,
    dim: Boolean,
    chevron: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(start = 16.dp, end = if (chevron) 10.dp else 16.dp, top = 14.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        Text(
            label,
            Modifier.width(LabelWidth),
            style = LatentTypography.sansSemibold.copy(fontSize = 16.sp),
            color = LatentColors.Paper,
        )
        Text(
            value,
            Modifier.weight(1f),
            style = ValueStyle,
            color = if (dim) LatentColors.Text3 else LatentColors.Text2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (chevron) {
            Icon(
                Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                null,
                tint = LatentColors.Text3,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun Hairline() {
    Box(
        Modifier
            .padding(start = 16.dp)
            .fillMaxWidth()
            .height(0.5.dp)
            .background(LatentColors.Border),
    )
}
