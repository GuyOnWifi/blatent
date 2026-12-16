package com.blatant.latent.feature.friends

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blatant.latent.core.LatentColors
import com.blatant.latent.core.LatentTypography
import com.blatant.latent.core.qr.QrCode
import com.blatant.latent.core.qr.QrDecoder
import com.blatant.latent.core.qr.QrEcl
import com.blatant.latent.core.ui.AccentPeriodText
import com.blatant.latent.data.InviteRepository
import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.feature.home.Avatar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Invite links as QR payloads: https://trylatent.co/i/<code>. A link opened
 * from outside (phone camera, browser) parks its code in [pending] so the
 * Friends page can run the same add-friend flow as an in-app scan.
 */
object InviteLinks {

    private val pattern = Regex(
        """^\s*(?:https?://)?(?:www\.)?trylatent\.co/i/([A-Za-z0-9]{4,16})/?(?:[?#].*)?\s*$""",
        RegexOption.IGNORE_CASE,
    )

    /** The invite code inside a scanned link, upper-cased, or null when it isn't one of ours. */
    fun codeFrom(text: String?): String? = text?.let { pattern.find(it) }?.groupValues?.get(1)?.uppercase()

    private val _pending = MutableStateFlow<String?>(null)
    val pending: StateFlow<String?> = _pending.asStateFlow()

    fun submit(code: String) { _pending.value = code }

    /** Reads and clears the parked code. */
    fun take(): String? = _pending.value?.also { _pending.value = null }
}

private enum class QrTab { MyCode, Scan }

/**
 * The Friends page QR sheet: drag handle, a "My code" / "Scan" switch, your
 * invite as a QR on a cream card (with the "L." mark over the middle), or a
 * live camera that reads a friend's code. [onScanned] gets the invite code.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FriendsQrSheet(
    onDismiss: () -> Unit,
    onShareLink: () -> Unit,
    onScanned: (code: String) -> Unit,
) {
    var tabName by rememberSaveable { mutableStateOf(QrTab.MyCode.name) }
    val tab = QrTab.valueOf(tabName)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = LatentColors.Surface,
        contentColor = LatentColors.Paper,
        scrimColor = com.blatant.latent.feature.profile.SheetScrim,
        dragHandle = { BottomSheetDefaults.DragHandle(color = LatentColors.Text3) },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            TabSwitch(tab) { tabName = it.name }
            Spacer(Modifier.height(20.dp))
            when (tab) {
                QrTab.MyCode -> MyCodePane(onShareLink)
                QrTab.Scan -> ScanPane(onScanned)
            }
        }
    }
}

@Composable
private fun TabSwitch(selected: QrTab, onSelect: (QrTab) -> Unit) {
    Row(
        Modifier
            .width(260.dp)
            .clip(RoundedCornerShape(50))
            .background(LatentColors.Control)
            .padding(4.dp),
    ) {
        for ((t, label) in listOf(QrTab.MyCode to "My code", QrTab.Scan to "Scan")) {
            val on = t == selected
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(50))
                    .background(if (on) LatentColors.Accent else LatentColors.Control)
                    .clickable(role = Role.Tab, onClickLabel = label) { onSelect(t) }
                    .semantics { this.selected = on }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = LatentTypography.sansSemibold.copy(fontSize = 14.sp),
                    color = if (on) LatentColors.OnAccent else LatentColors.Text2,
                )
            }
        }
    }
}

// ------------------------------------------------------------------ My code

@Composable
private fun MyCodePane(onShareLink: () -> Unit) {
    val link by produceState<String?>(null) {
        value = InviteRepository.currentCode()?.let(InviteRepository::linkFor) ?: FAILED
    }
    val me by remember {
        AppDatabase.instance.profileDao().observeAll().map { rows -> rows.firstOrNull { it.id == "me" } }
    }.collectAsStateWithLifecycle(initialValue = null)
    val ready = link != null && link != FAILED

    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(RoundedCornerShape(28.dp))
            .background(LatentColors.Paper)
            .padding(26.dp)
            .semantics { contentDescription = if (ready) "Your Latent code, $link" else "Your Latent code" },
        contentAlignment = Alignment.Center,
    ) {
        when {
            ready -> QrImage(link!!)
            link == FAILED -> Text(
                "Couldn't load your invite code. Check your connection and try again.",
                style = LatentTypography.sans.copy(fontSize = 14.sp),
                color = LatentColors.Ink,
                textAlign = TextAlign.Center,
            )
            else -> Text("Loading…", style = LatentTypography.sans.copy(fontSize = 14.sp), color = LatentColors.Text3)
        }
    }

    Spacer(Modifier.height(18.dp))
    val name = me?.displayName?.takeIf { it.isNotBlank() } ?: me?.handle.orEmpty()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Avatar(me?.avatarUrl, name.ifBlank { "?" }, 48.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                name.ifBlank { "You" },
                style = LatentTypography.sansSemibold.copy(fontSize = 17.sp),
                color = LatentColors.Paper,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            me?.handle?.takeIf { it.isNotBlank() }?.let {
                Text(
                    "@$it",
                    style = LatentTypography.sans.copy(fontSize = 14.sp),
                    color = LatentColors.Text3,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    Spacer(Modifier.height(14.dp))
    Text(
        "Friends can scan this in Latent, or with their phone's camera, to add you.",
        Modifier.fillMaxWidth(),
        style = LatentTypography.sans.copy(fontSize = 14.sp, lineHeight = 20.sp),
        color = LatentColors.Text2,
    )
    Spacer(Modifier.height(18.dp))
    WideButton("Share link", primary = true, enabled = ready, onClick = onShareLink) {
        Icon(Icons.Rounded.IosShare, null, Modifier.size(18.dp), tint = LatentColors.OnAccent)
    }
}

private const val FAILED = "\u0000failed"

/** The invite QR, dark on the card, with the "L." mark covering the middle (level H absorbs it). */
@Composable
private fun QrImage(text: String) {
    val qr = remember(text) { QrCode.encode(text, QrEcl.H) }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val n = qr.size
            val cell = size.minDimension / n
            val left = (size.width - cell * n) / 2f
            val top = (size.height - cell * n) / 2f
            // Overdraw by a hair so neighbouring modules don't show seams.
            val s = Size(cell + 0.6f, cell + 0.6f)
            for (y in 0 until n) for (x in 0 until n) {
                if (qr.isDark(x, y)) drawRect(LatentColors.Ink, Offset(left + x * cell, top + y * cell), s)
            }
        }
        Box(
            Modifier
                .fillMaxSize(0.22f)
                .clip(RoundedCornerShape(12.dp))
                .background(LatentColors.Paper),
            contentAlignment = Alignment.Center,
        ) {
            AccentPeriodText(
                "L.",
                style = LatentTypography.serif.copy(fontSize = 30.sp, lineHeight = 30.sp),
                color = LatentColors.Ink,
            )
        }
    }
}

// --------------------------------------------------------------------- Scan

@Composable
private fun ScanPane(onScanned: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var granted by remember { mutableStateOf(hasCamera(context)) }
    var asked by rememberSaveable { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var decoding by remember { mutableStateOf(false) }
    val onScannedNow by rememberUpdatedState(onScanned)

    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        asked = true
    }
    LaunchedEffect(Unit) {
        if (!granted && !asked) runCatching { askCamera.launch(Manifest.permission.CAMERA) }
    }

    /** True when [text] was ours and has been handed on; otherwise says why not. */
    fun handle(text: String): Boolean {
        val code = InviteLinks.codeFrom(text)
        if (code == null) {
            message = "That code isn't a Latent invite."
            return false
        }
        onScannedNow(code)
        return true
    }

    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        decoding = true
        message = null
        scope.launch {
            val text = withContext(Dispatchers.Default) { decodePhoto(context, uri) }
            decoding = false
            if (text == null) message = "Couldn't find a code in that photo." else handle(text)
        }
    }

    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(0.86f)
            .clip(RoundedCornerShape(28.dp))
            .background(LatentColors.Ink),
        contentAlignment = Alignment.Center,
    ) {
        if (granted) {
            CameraScanner(
                onText = { text -> handle(text) },
                onError = { message = it },
            )
        } else {
            Text(
                "Allow camera access to scan, or choose a photo of a code.",
                Modifier
                    .padding(28.dp)
                    .clickable { runCatching { askCamera.launch(Manifest.permission.CAMERA) } },
                style = LatentTypography.sans.copy(fontSize = 15.sp, lineHeight = 21.sp),
                color = LatentColors.Text2,
                textAlign = TextAlign.Center,
            )
        }
        CornerBrackets(Modifier.fillMaxSize().padding(26.dp))
    }
    Spacer(Modifier.height(16.dp))
    Text(
        message ?: "Point your camera at a friend's Latent code.",
        Modifier.fillMaxWidth(),
        style = LatentTypography.sans.copy(fontSize = 15.sp, lineHeight = 21.sp),
        color = if (message != null) LatentColors.Paper else LatentColors.Text2,
        textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(18.dp))
    WideButton(
        if (decoding) "Reading photo…" else "Choose a photo",
        primary = false,
        enabled = !decoding,
        onClick = {
            val req = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            if (runCatching { pickPhoto.launch(req) }.isFailure) message = "Couldn't open your photos."
        },
    ) {
        Icon(Icons.Rounded.PhotoLibrary, null, Modifier.size(18.dp), tint = LatentColors.Paper)
    }
}

private fun hasCamera(context: Context) =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

/** Four rounded corner brackets marking where the code should sit. */
@Composable
private fun CornerBrackets(modifier: Modifier) {
    Canvas(modifier) {
        val len = size.minDimension * 0.16f
        val r = size.minDimension * 0.06f
        val stroke = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
        val w = size.width
        val h = size.height
        fun corner(x: Float, y: Float, sx: Float, sy: Float) {
            val p = Path().apply {
                moveTo(x, y + sy * len)
                lineTo(x, y + sy * r)
                quadraticTo(x, y, x + sx * r, y)
                lineTo(x + sx * len, y)
            }
            drawPath(p, LatentColors.Paper, style = stroke)
        }
        corner(0f, 0f, 1f, 1f)
        corner(w, 0f, -1f, 1f)
        corner(0f, h, 1f, -1f)
        corner(w, h, -1f, -1f)
    }
}

/**
 * Back camera preview plus an analyzer that decodes each frame's luma off the
 * main thread. [onText] returns true once a result was accepted, which stops
 * the analyzer; a rejected code is not reported again until a different one shows up.
 */
@Composable
private fun CameraScanner(onText: (String) -> Boolean, onError: (String) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val onTextNow by rememberUpdatedState(onText)
    val onErrorNow by rememberUpdatedState(onError)
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    AndroidView({ previewView }, Modifier.fillMaxSize())

    DisposableEffect(owner) {
        val executor = Executors.newSingleThreadExecutor()
        val done = AtomicBoolean(false)
        val lastRejected = java.util.concurrent.atomic.AtomicReference<String?>(null)
        var provider: ProcessCameraProvider? = null
        val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            android.util.Size(1280, 720),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER,
                        ),
                    )
                    .build(),
            )
            .build()
        val main = ContextCompat.getMainExecutor(context)
        analysis.setAnalyzer(executor) { image ->
            val text = if (done.get()) null else runCatching { decodeFrame(image) }.getOrNull()
            image.close()
            if (text != null && text != lastRejected.get()) {
                main.execute {
                    if (done.get()) return@execute
                    if (onTextNow(text)) done.set(true) else lastRejected.set(text)
                }
            }
        }
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            val p = runCatching { future.get() }.getOrNull()
            if (p == null) {
                onErrorNow("Couldn't open the camera. You can still choose a photo.")
                return@addListener
            }
            provider = p
            val bound = runCatching {
                p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            }.isSuccess
            if (!bound) onErrorNow("The camera is busy. You can still choose a photo.")
        }, main)
        onDispose {
            done.set(true)
            runCatching { provider?.unbind(preview, analysis) }
            analysis.clearAnalyzer()
            executor.shutdown()
        }
    }
}

/** The Y plane, halved when the frame is large (codes stay several pixels per module). */
private fun decodeFrame(image: ImageProxy): String? {
    val plane = image.planes[0]
    val buf = plane.buffer
    val rowStride = plane.rowStride
    val pixelStride = plane.pixelStride
    val w = image.width
    val h = image.height
    val half = w > 960
    val ow = if (half) w / 2 else w
    val oh = if (half) h / 2 else h
    val out = ByteArray(ow * oh)
    val row = ByteArray(rowStride)
    if (half) {
        val row2 = ByteArray(rowStride)
        for (y in 0 until oh) {
            buf.position(2 * y * rowStride)
            buf.get(row, 0, minOf(rowStride, buf.remaining()))
            buf.position((2 * y + 1) * rowStride)
            buf.get(row2, 0, minOf(rowStride, buf.remaining()))
            for (x in 0 until ow) {
                val i = 2 * x * pixelStride
                val j = i + pixelStride
                val s = (row[i].toInt() and 0xFF) + (row[j].toInt() and 0xFF) +
                    (row2[i].toInt() and 0xFF) + (row2[j].toInt() and 0xFF)
                out[y * ow + x] = (s / 4).toByte()
            }
        }
    } else {
        for (y in 0 until oh) {
            buf.position(y * rowStride)
            buf.get(row, 0, minOf(rowStride, buf.remaining()))
            for (x in 0 until ow) out[y * ow + x] = row[x * pixelStride]
        }
    }
    return QrDecoder.decode(out, ow, oh)
}

/** Decodes a picked photo at a couple of sizes; big phone photos are scaled down first. */
private fun decodePhoto(context: Context, uri: Uri): String? {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    runCatching { resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    for (target in intArrayOf(1600, 800)) {
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= target) sample *= 2
        val bmp = runCatching {
            resolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            }
        }.getOrNull() ?: continue
        val scaled = scaleDown(bmp, target)
        val px = IntArray(scaled.width * scaled.height)
        scaled.getPixels(px, 0, scaled.width, 0, 0, scaled.width, scaled.height)
        val text = QrDecoder.decodeArgb(px, scaled.width, scaled.height)
        if (scaled !== bmp) scaled.recycle()
        bmp.recycle()
        if (text != null) return text
    }
    return null
}

private fun scaleDown(bmp: Bitmap, target: Int): Bitmap {
    val longest = maxOf(bmp.width, bmp.height)
    if (longest <= target) return bmp
    val f = target.toFloat() / longest
    return Bitmap.createScaledBitmap(bmp, (bmp.width * f).toInt().coerceAtLeast(1), (bmp.height * f).toInt().coerceAtLeast(1), true)
}

@Composable
private fun WideButton(
    label: String,
    primary: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(50))
            .background(if (primary) LatentColors.Accent else LatentColors.Control)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick)
            .padding(vertical = 15.dp)
            .semantics { role = Role.Button },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon()
        Spacer(Modifier.width(8.dp))
        Text(
            label,
            style = LatentTypography.sansSemibold.copy(fontSize = 15.sp),
            color = if (primary) LatentColors.OnAccent else LatentColors.Paper,
        )
    }
}
