package com.blatant.latent.feature.tags

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTagPalette
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.core.readableOn
import com.blatant.latent.core.ui.BackChevron
import com.blatant.latent.core.ui.NativeIcons
import com.blatant.latent.data.TagRepository
import com.blatant.latent.data.TagStyles
import com.blatant.latent.data.TagSync
import com.blatant.latent.data.TagType
import kotlinx.coroutines.launch

private sealed interface EditorTarget {
    data object None : EditorTarget
    data object New : EditorTarget
    data class Edit(val tag: TagType) : EditorTarget
}

/** The native "Tags" picker sheet: Edit left, Done right, rows and "+ New tag". */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TagsSheet(
    selectedTag: String?,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = LatentColors.Surface,
        contentColor = LatentColors.Paper,
    ) {
        TagsContent(
            selectedTag = selectedTag,
            onSelect = { picked ->
                onSelect(picked)
                onDismiss()
            },
            onDone = onDismiss,
            showTitle = true,
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(bottom = 8.dp),
        )
    }
}

/** The same tags list as a full Settings pane (no modal, no own "Tags" title). */
@Composable
fun TagsSettingsPane() {
    TagsContent(
        selectedTag = null,
        onSelect = {},
        onDone = null,
        showTitle = false,
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding(),
    )
}

@Composable
internal fun TagsContent(
    selectedTag: String?,
    onSelect: (String?) -> Unit,
    onDone: (() -> Unit)?,
    showTitle: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tags by TagRepository.tags.collectAsState()
    var editMode by remember { mutableStateOf(false) }
    var editor by remember { mutableStateOf<EditorTarget>(EditorTarget.None) }
    var pendingDelete by remember { mutableStateOf<TagType?>(null) }

    LaunchedEffect(Unit) { TagRepository.load() }

    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    AnimatedContent(
        targetState = editor,
        modifier = modifier,
        transitionSpec = {
            if (targetState != EditorTarget.None) {
                (slideInHorizontally(tween(280)) { it } + fadeIn(tween(220))) togetherWith
                    (slideOutHorizontally(tween(280)) { -it / 4 } + fadeOut(tween(160)))
            } else {
                (slideInHorizontally(tween(280)) { -it / 4 } + fadeIn(tween(220))) togetherWith
                    (slideOutHorizontally(tween(280)) { it } + fadeOut(tween(160)))
            }
        },
        label = "tagEditor",
    ) { target ->
        when (target) {
            EditorTarget.None -> TagListPane(
                tags = tags,
                selectedTag = selectedTag,
                showTitle = showTitle,
                editMode = editMode,
                onEditMode = { editMode = it },
                onDone = {
                    editMode = false
                    onDone?.invoke()
                },
                onSelect = onSelect,
                onEdit = { editor = EditorTarget.Edit(it) },
                onNew = { editor = EditorTarget.New },
                onDelete = { pendingDelete = it },
                onReorder = { ordered ->
                    scope.launch {
                        if (!TagRepository.reorderTags(ordered)) toast("Couldn't move tag")
                    }
                },
            )
            EditorTarget.New -> TagEditorPane(
                original = null,
                allTags = tags,
                onBack = { editor = EditorTarget.None },
                onSaved = { editor = EditorTarget.None },
                onDelete = { pendingDelete = it },
            )
            is EditorTarget.Edit -> TagEditorPane(
                original = target.tag,
                allTags = tags,
                onBack = { editor = EditorTarget.None },
                onSaved = { editor = EditorTarget.None },
                onDelete = { pendingDelete = it },
            )
        }
    }

    pendingDelete?.let { tag ->
        DeleteTagDialog(
            tag = tag,
            onDismiss = { pendingDelete = null },
            onConfirm = {
                pendingDelete = null
                scope.launch {
                    if (TagRepository.deleteTag(tag)) {
                        if (selectedTag.equals(tag.label, ignoreCase = true)) onSelect(null)
                        if ((editor as? EditorTarget.Edit)?.tag?.label.equals(tag.label, ignoreCase = true)) {
                            editor = EditorTarget.None
                        }
                    } else {
                        toast("Couldn't delete tag")
                    }
                }
            },
        )
    }
}

@Composable
private fun TagListPane(
    tags: List<TagType>,
    selectedTag: String?,
    showTitle: Boolean,
    editMode: Boolean,
    onEditMode: (Boolean) -> Unit,
    onDone: () -> Unit,
    onSelect: (String?) -> Unit,
    onEdit: (TagType) -> Unit,
    onNew: () -> Unit,
    onDelete: (TagType) -> Unit,
    onReorder: (List<TagType>) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var ordered by remember { mutableStateOf(tags) }
    LaunchedEffect(tags) { ordered = tags }
    var dragLabel by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val rowHeightPx = with(LocalDensity.current) { 56.dp.toPx() }

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (editMode) "Done" else "Edit",
                Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = ordered.isNotEmpty(), role = Role.Button) { onEditMode(!editMode) }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                style = LatentTypography.sansSemibold,
                color = if (ordered.isNotEmpty()) LatentColors.Accent else LatentColors.Text3,
            )
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                if (showTitle) {
                    Text(
                        "Tags",
                        style = LatentTypography.serif.copy(fontSize = 26.sp),
                        color = LatentColors.Paper,
                    )
                }
            }
            Text(
                "Done",
                Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(role = Role.Button, onClick = onDone)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                style = LatentTypography.sansSemibold,
                color = LatentColors.Accent,
            )
        }
        Spacer(Modifier.height(4.dp))

        if (ordered.isEmpty()) {
            Text(
                "No tags yet.",
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                style = LatentTypography.sans,
                color = LatentColors.Text3,
                textAlign = TextAlign.Center,
            )
        }

        ordered.forEach { tag ->
            key(tag.label) {
                val dragging = dragLabel == tag.label
                val selected = selectedTag != null && tag.label.equals(selectedTag, ignoreCase = true)
                val dragModifier = if (editMode) {
                    Modifier.pointerInput(editMode, tag.label) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                dragLabel = tag.label
                                dragOffset = 0f
                            },
                            onDragEnd = {
                                dragLabel = null
                                dragOffset = 0f
                                val final = ordered
                                scope.launch { onReorder(final) }
                            },
                            onDragCancel = {
                                dragLabel = null
                                dragOffset = 0f
                                ordered = tags
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                if (dragLabel != tag.label) return@detectDragGesturesAfterLongPress
                                dragOffset += dragAmount.y
                                val index = ordered.indexOfFirst { it.label == tag.label }
                                if (index < 0) return@detectDragGesturesAfterLongPress
                                if (dragOffset > rowHeightPx * 0.55f && index < ordered.lastIndex) {
                                    ordered = ordered.toMutableList().also {
                                        val moved = it.removeAt(index)
                                        it.add(index + 1, moved)
                                    }
                                    dragOffset -= rowHeightPx
                                } else if (dragOffset < -rowHeightPx * 0.55f && index > 0) {
                                    ordered = ordered.toMutableList().also {
                                        val moved = it.removeAt(index)
                                        it.add(index - 1, moved)
                                    }
                                    dragOffset += rowHeightPx
                                }
                            },
                        )
                    }
                } else Modifier

                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .zIndex(if (dragging) 1f else 0f)
                        .graphicsLayer { translationY = if (dragging) dragOffset else 0f }
                        .then(dragModifier)
                        .clickable(role = Role.Button) {
                            if (editMode) onEdit(tag)
                            else onSelect(if (selected) null else tag.label)
                        }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (editMode) {
                        Box(
                            Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(if (tag.isCatchAll) LatentColors.Control else LatentColors.Recording)
                                .clickable(enabled = !tag.isCatchAll, role = Role.Button) { onDelete(tag) },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (!tag.isCatchAll) {
                                Icon(
                                    NativeIcons.Close,
                                    "Delete ${tag.label}",
                                    tint = LatentColors.Paper,
                                    modifier = Modifier.size(13.dp),
                                )
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                    }
                    Box(
                        Modifier
                            .size(11.dp)
                            .clip(CircleShape)
                            .background(Color(tag.argb)),
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        tag.label,
                        Modifier.weight(1f),
                        style = LatentTypography.sansSemibold,
                        color = LatentColors.Paper,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (tag.isPrivate) {
                        Spacer(Modifier.width(8.dp))
                        Icon(
                            NativeIcons.Lock,
                            "Private",
                            tint = LatentColors.Text3,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                    if (selected) {
                        Spacer(Modifier.width(8.dp))
                        Icon(
                            NativeIcons.Check,
                            "Selected",
                            tint = LatentColors.Accent,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    if (editMode) {
                        Spacer(Modifier.width(10.dp))
                        DragHandle(Modifier.size(width = 18.dp, height = 14.dp))
                    }
                }
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .clickable(role = Role.Button, onClick = onNew)
                .padding(horizontal = 16.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(NativeIcons.Plus, null, tint = LatentColors.Accent, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(8.dp))
            Text("New tag", style = LatentTypography.sansSemibold, color = LatentColors.Accent)
        }

        if (editMode && ordered.isNotEmpty()) {
            Text(
                "Hold a tag to move it.",
                Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = 14.dp, start = 16.dp, end = 16.dp),
                style = LatentTypography.sans.copy(fontSize = 13.sp),
                color = LatentColors.Text3,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun DragHandle(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = 1.6.dp.toPx()
        val ys = listOf(size.height * 0.2f, size.height * 0.5f, size.height * 0.8f)
        ys.forEach { y ->
            drawLine(
                LatentColors.Text3,
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagEditorPane(
    original: TagType?,
    allTags: List<TagType>,
    onBack: () -> Unit,
    onSaved: () -> Unit,
    onDelete: (TagType) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyLabel = original?.label
    var name by remember(keyLabel) { mutableStateOf(original?.label.orEmpty()) }
    var color by remember(keyLabel) {
        mutableStateOf(
            original?.color?.let(TagSync::wireColor)
                ?: TagSync.PALETTE[allTags.size % TagSync.PALETTE.size]
        )
    }
    var isPrivate by remember(keyLabel) { mutableStateOf(original?.isPrivate ?: false) }
    var pickerSeed by remember(keyLabel) { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    val clean = TagSync.cleanLabel(name)
    val clash = clean.isNotEmpty() && allTags.any { tag ->
        !tag.label.equals(original?.label, ignoreCase = true) && tag.label.equals(clean, ignoreCase = true)
    }
    val canSave = clean.isNotEmpty() && !clash && !saving
    val previewColor = Color(TagStyles.colorArgb(color) ?: LatentTagPalette.forTag(clean).value.toInt())

    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    Column(
        Modifier
            .fillMaxWidth()
            .imePadding()
            .verticalScroll(rememberScrollState()),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BackChevron(onClick = onBack)
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text(
                    if (original == null) "New tag" else "Edit tag",
                    style = LatentTypography.serif.copy(fontSize = 26.sp),
                    color = LatentColors.Paper,
                )
            }
            Text(
                "Save",
                Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = canSave, role = Role.Button) {
                        saving = true
                        scope.launch {
                            val ok = if (original == null) {
                                TagRepository.createTag(clean, color, isPrivate)
                            } else {
                                TagRepository.updateTag(original, clean, color, isPrivate)
                            }
                            saving = false
                            if (ok) onSaved() else toast("Couldn't save tag")
                        }
                    }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                style = LatentTypography.sansSemibold,
                color = if (canSave) LatentColors.Accent else LatentColors.Text3,
            )
        }

        Spacer(Modifier.height(12.dp))

        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.Center,
        ) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(previewColor)
                    .padding(horizontal = 16.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isPrivate) {
                    Icon(
                        NativeIcons.Lock,
                        null,
                        tint = readableOn(previewColor).copy(alpha = 0.85f),
                        modifier = Modifier.size(13.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                }
                Text(
                    clean.ifEmpty { "Tag name" },
                    style = LatentTypography.sansSemibold.copy(fontSize = 14.sp),
                    color = readableOn(previewColor),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Spacer(Modifier.height(20.dp))

        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(32) },
            label = { Text("Name") },
            singleLine = true,
            isError = clash,
            supportingText = if (clash) {
                { Text("You already have that tag") }
            } else null,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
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
            textStyle = LatentTypography.sans.copy(fontSize = 15.sp),
        )

        Spacer(Modifier.height(16.dp))
        Text(
            "Colour",
            Modifier.padding(horizontal = 20.dp),
            style = LatentTypography.sansSemibold.copy(fontSize = 14.sp),
            color = LatentColors.Text2,
        )
        Spacer(Modifier.height(10.dp))
        FlowRow(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val swatchNames = listOf(
                "muted gold", "terracotta", "mauve", "slate blue", "sage green",
            )
            TagSync.PALETTE.forEachIndexed { index, swatch ->
                val selectedSwatch = TagSync.wireColor(swatch) == TagSync.wireColor(color)
                val swatchName = swatchNames.getOrElse(index) { swatch }
                val c = Color(TagStyles.colorArgb(swatch) ?: 0xFF6E8CA8.toInt())
                Box(
                    Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .border(
                            width = if (selectedSwatch) 2.dp else 1.dp,
                            color = if (selectedSwatch) LatentColors.Paper else LatentColors.Border,
                            shape = CircleShape,
                        )
                        .padding(3.dp)
                        .clip(CircleShape)
                        .background(c)
                        .clickable(role = Role.RadioButton, onClickLabel = swatchName) { color = swatch },
                    contentAlignment = Alignment.Center,
                ) {
                    if (selectedSwatch) {
                        Icon(
                            NativeIcons.Check,
                            "$swatchName selected",
                            tint = readableOn(c),
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }
            }

            val customSelected = TagSync.PALETTE.none {
                TagSync.wireColor(it) == TagSync.wireColor(color)
            }
            val customColor = Color(
                TagStyles.colorArgb(color) ?: LatentTagPalette.forTag(clean).value.toInt()
            )
            Box(
                Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .border(
                        width = if (customSelected) 2.dp else 1.dp,
                        color = if (customSelected) LatentColors.Paper else LatentColors.Border,
                        shape = CircleShape,
                    )
                    .padding(3.dp)
                    .clip(CircleShape)
                    .semantics { contentDescription = "Custom colour" }
                    .clickable(role = Role.Button) { pickerSeed = color },
                contentAlignment = Alignment.Center,
            ) {
                Canvas(
                    Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                ) {
                    drawCircle(
                        brush = Brush.sweepGradient(
                            listOf(
                                Color(0xFFF2555A),
                                Color(0xFFE8C95F),
                                Color(0xFF8FAE72),
                                Color(0xFF4F9D9D),
                                Color(0xFF6E8CA8),
                                Color(0xFF8A6FB8),
                                Color(0xFFC4677E),
                                Color(0xFFF2555A),
                            )
                        )
                    )
                }
                if (customSelected) {
                    Box(
                        Modifier
                            .size(19.dp)
                            .clip(CircleShape)
                            .background(customColor),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            NativeIcons.Check,
                            "Custom colour selected",
                            tint = readableOn(customColor),
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(20.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(LatentColors.Control)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                if (isPrivate) NativeIcons.Lock else NativeIcons.Globe,
                null,
                tint = if (isPrivate) LatentColors.Accent else LatentColors.Text2,
                modifier = Modifier.size(19.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Visibility", style = LatentTypography.sansSemibold, color = LatentColors.Paper)
                Text(
                    if (isPrivate) "Private" else "Public",
                    style = LatentTypography.sans.copy(fontSize = 13.sp),
                    color = LatentColors.Text2,
                )
            }
            Switch(
                checked = isPrivate,
                onCheckedChange = { isPrivate = it },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = LatentColors.OnAccent,
                    checkedTrackColor = LatentColors.Accent,
                    uncheckedThumbColor = LatentColors.Paper,
                    uncheckedTrackColor = LatentColors.Text3,
                ),
            )
        }

        if (original != null) {
            Spacer(Modifier.height(22.dp))
            if (original.isCatchAll) {
                Text(
                    "The \"Other\" tag cannot be deleted.",
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 6.dp),
                    style = LatentTypography.sans.copy(fontSize = 13.sp),
                    color = LatentColors.Text3,
                    textAlign = TextAlign.Center,
                )
            } else {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(role = Role.Button) { onDelete(original) }
                        .padding(vertical = 13.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(NativeIcons.Trash, null, tint = LatentColors.Recording, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Delete tag", style = LatentTypography.sansSemibold, color = LatentColors.Recording)
                }
            }
        }
        Spacer(Modifier.height(20.dp))
    }

    val seed = pickerSeed
    if (seed != null) {
        CustomColorDialog(
            initialColor = seed,
            onPreview = { color = it },
            onDismiss = {
                color = seed
                pickerSeed = null
            },
            onConfirm = { picked ->
                color = picked
                pickerSeed = null
            },
        )
    }
}

@Composable
private fun CustomColorDialog(
    initialColor: String,
    onPreview: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val initialHsv = remember(initialColor) { TagSync.wireColorToHsv(initialColor) }
    var hue by remember(initialColor) { mutableFloatStateOf(initialHsv.hue) }
    var saturation by remember(initialColor) { mutableFloatStateOf(initialHsv.saturation) }
    var value by remember(initialColor) { mutableFloatStateOf(initialHsv.value) }

    val currentHex = TagSync.hsvToWireColor(TagSync.Hsv(hue, saturation, value))
    val currentColor = Color(TagStyles.colorArgb(currentHex) ?: 0xFF6E8CA8.toInt())

    fun update(nextHue: Float = hue, nextSaturation: Float = saturation, nextValue: Float = value) {
        hue = nextHue
        saturation = nextSaturation
        value = nextValue
        onPreview(TagSync.hsvToWireColor(TagSync.Hsv(nextHue, nextSaturation, nextValue)))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = LatentColors.Surface,
        title = {
            Text(
                "Custom colour",
                style = LatentTypography.serif.copy(fontSize = 24.sp),
                color = LatentColors.Paper,
            )
        },
        text = {
            Column {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(currentColor)
                            .border(1.dp, LatentColors.Border, CircleShape),
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        "#${currentHex.uppercase()}",
                        style = LatentTypography.mono,
                        color = LatentColors.Text2,
                    )
                }
                Spacer(Modifier.height(14.dp))
                Text("Hue", style = LatentTypography.sansSemibold.copy(fontSize = 13.sp), color = LatentColors.Text2)
                Slider(
                    value = hue,
                    onValueChange = { update(nextHue = it) },
                    valueRange = 0f..360f,
                    colors = pickerSliderColors(),
                )
                Text("Saturation", style = LatentTypography.sansSemibold.copy(fontSize = 13.sp), color = LatentColors.Text2)
                Slider(
                    value = saturation,
                    onValueChange = { update(nextSaturation = it) },
                    valueRange = 0f..1f,
                    colors = pickerSliderColors(),
                )
                Text("Brightness", style = LatentTypography.sansSemibold.copy(fontSize = 13.sp), color = LatentColors.Text2)
                Slider(
                    value = value,
                    onValueChange = { update(nextValue = it) },
                    valueRange = 0f..1f,
                    colors = pickerSliderColors(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(currentHex) }) {
                Text("Use", color = LatentColors.Accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = LatentColors.Text2)
            }
        },
    )
}

@Composable
private fun pickerSliderColors() = SliderDefaults.colors(
    thumbColor = LatentColors.Accent,
    activeTrackColor = LatentColors.Accent,
    inactiveTrackColor = LatentColors.Control,
)

@Composable
private fun DeleteTagDialog(
    tag: TagType,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = LatentColors.Surface,
        title = {
            Text(
                "Delete ${tag.label}?",
                style = LatentTypography.serif.copy(fontSize = 24.sp),
            )
        },
        text = {
            Text(
                "Sessions logged under it move to \"Other\". Their time is kept.",
                style = LatentTypography.sans,
                color = LatentColors.Text2,
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text("Delete", color = LatentColors.Recording) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = LatentColors.Text2) }
        },
    )
}
