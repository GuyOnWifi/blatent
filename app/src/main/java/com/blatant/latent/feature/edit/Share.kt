package com.blatant.latent.feature.edit

import android.content.ContentValues
import android.content.Context
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Where a finished story can go. Each target knows its app package, if it has
 * one. The list mirrors the apps the iPhone build queries (WhatsApp, Spotify,
 * Instagram, Snapchat), plus the Android basics; [More] is the system sheet.
 */
enum class ShareTarget(val label: String, val pkg: String?) {
    Instagram("Instagram", "com.instagram.android"),
    TikTok("TikTok", "com.zhiliaoapp.musically"),
    Snapchat("Snapchat", "com.snapchat.android"),
    WhatsApp("WhatsApp", "com.whatsapp"),
    Spotify("Spotify", "com.spotify.music"),
    Messages("Messages", null),
    Photos("Photos", null),
    More("More", null);

    companion object {
        /** Targets worth showing: app-backed ones only when that app is installed. */
        fun available(context: Context): List<ShareTarget> {
            val pm = context.packageManager
            return entries.filter { t ->
                t.pkg == null || runCatching {
                    if (Build.VERSION.SDK_INT >= 33) {
                        pm.getPackageInfo(t.pkg, android.content.pm.PackageManager.PackageInfoFlags.of(0))
                    } else {
                        @Suppress("DEPRECATION") pm.getPackageInfo(t.pkg, 0)
                    }
                }.isSuccess
            }
        }
    }
}

object Sharing {

    fun uriFor(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    /**
     * Hands the mp4 to another app. Aims straight at the target package when it is
     * installed; otherwise falls back to the system chooser so nothing dead-ends.
     */
    fun send(context: Context, file: File, target: ShareTarget) {
        if (target == ShareTarget.More) return chooser(context, file)
        val uri = uriFor(context, file)
        val base = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        if (target == ShareTarget.Messages) {
            Intent(Intent.ACTION_SEND).apply {
                type = "video/mp4"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri("", uri)
                addCategory(Intent.CATEGORY_APP_MESSAGING)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }.let { msg ->
                if (msg.resolveActivity(context.packageManager) != null) {
                    context.startActivity(Intent.createChooser(msg, "Share to Messages").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    return
                }
            }
        }
        val direct = target.pkg?.let { Intent(base).setPackage(it) }
        val intent = if (direct != null && direct.resolveActivity(context.packageManager) != null) {
            direct
        } else {
            Intent.createChooser(base, "Share your session")
        }
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** The check button has no single destination: plain system chooser. */
    fun chooser(context: Context, file: File) {
        val uri = uriFor(context, file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Share your session").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Copies the export into the shared Movies/Latent collection. */
    suspend fun saveToPhotos(context: Context, file: File): Uri? = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "Latent-${System.currentTimeMillis()}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Latent")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        }
        val resolver = context.contentResolver
        val collection = if (Build.VERSION.SDK_INT >= 29) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }
        val uri = resolver.insert(collection, values) ?: return@withContext null
        resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
        if (Build.VERSION.SDK_INT >= 29) {
            resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
        }
        uri
    }
}

/**
 * Brand-ish app glyphs, drawn rather than shipped: a rounded tile in each app's
 * color family with a simple mark. Close enough to read at 36dp, nothing
 * trademark-shaped enough to need an asset.
 */
@Composable
fun ShareGlyph(target: ShareTarget, size: Dp = 38.dp) {
    Canvas(Modifier.size(size)) {
        val r = CornerRadius(this.size.minDimension * 0.24f)
        when (target) {
            ShareTarget.Instagram -> {
                drawRoundRect(
                    Brush.linearGradient(
                        listOf(Color(0xFFFEDA75), Color(0xFFFA7E1E), Color(0xFFD62976), Color(0xFF962FBF), Color(0xFF4F5BD5)),
                        start = Offset(0f, this.size.height), end = Offset(this.size.width, 0f),
                    ),
                    cornerRadius = r,
                )
                val s = this.size.minDimension
                drawRoundRect(
                    Color.White, topLeft = Offset(s * 0.22f, s * 0.22f), size = Size(s * 0.56f, s * 0.56f),
                    cornerRadius = CornerRadius(s * 0.17f), style = Stroke(s * 0.075f),
                )
                drawCircle(Color.White, s * 0.13f, center, style = Stroke(s * 0.075f))
                drawCircle(Color.White, s * 0.035f, Offset(s * 0.66f, s * 0.34f))
            }
            ShareTarget.TikTok -> {
                drawRoundRect(Color.Black, cornerRadius = r)
                note(Color(0xFF25F4EE), -0.03f)
                note(Color(0xFFFE2C55), 0.03f)
                note(Color.White, 0f)
            }
            ShareTarget.Snapchat -> {
                drawRoundRect(Color(0xFFFFFC00), cornerRadius = r)
                val s = this.size.minDimension
                val ghost = Path().apply {
                    moveTo(s * 0.5f, s * 0.2f)
                    cubicTo(s * 0.72f, s * 0.2f, s * 0.7f, s * 0.42f, s * 0.7f, s * 0.5f)
                    lineTo(s * 0.8f, s * 0.6f)
                    lineTo(s * 0.7f, s * 0.66f)
                    lineTo(s * 0.74f, s * 0.76f)
                    lineTo(s * 0.26f, s * 0.76f)
                    lineTo(s * 0.3f, s * 0.66f)
                    lineTo(s * 0.2f, s * 0.6f)
                    lineTo(s * 0.3f, s * 0.5f)
                    cubicTo(s * 0.3f, s * 0.42f, s * 0.28f, s * 0.2f, s * 0.5f, s * 0.2f)
                    close()
                }
                drawPath(ghost, Color.White)
                drawPath(ghost, Color.Black, style = Stroke(s * 0.035f))
            }
            ShareTarget.Messages -> {
                drawRoundRect(Color(0xFF34C759), cornerRadius = r)
                val s = this.size.minDimension
                drawOval(Color.White, topLeft = Offset(s * 0.18f, s * 0.24f), size = Size(s * 0.64f, s * 0.48f))
                val tail = Path().apply {
                    moveTo(s * 0.3f, s * 0.62f); lineTo(s * 0.22f, s * 0.8f); lineTo(s * 0.44f, s * 0.68f); close()
                }
                drawPath(tail, Color.White)
            }
            ShareTarget.WhatsApp -> {
                drawRoundRect(Color(0xFF25D366), cornerRadius = r)
                val s = this.size.minDimension
                drawCircle(Color.White, s * 0.27f, center, style = Stroke(s * 0.07f))
                val tail = Path().apply {
                    moveTo(s * 0.27f, s * 0.6f); lineTo(s * 0.22f, s * 0.8f); lineTo(s * 0.42f, s * 0.74f); close()
                }
                drawPath(tail, Color.White)
                drawCircle(Color.White, s * 0.07f, Offset(s * 0.43f, s * 0.44f))
                drawCircle(Color.White, s * 0.07f, Offset(s * 0.57f, s * 0.58f))
            }
            ShareTarget.Spotify -> {
                drawRoundRect(Color(0xFF121212), cornerRadius = r)
                val s = this.size.minDimension
                drawCircle(Color(0xFF1ED760), s * 0.32f, center)
                listOf(0.38f to 0.075f, 0.5f to 0.06f, 0.61f to 0.05f).forEachIndexed { i, (y, w) ->
                    val inset = s * (0.3f + i * 0.04f)
                    drawArc(
                        Color(0xFF121212), startAngle = 200f, sweepAngle = 140f, useCenter = false,
                        topLeft = Offset(inset, s * y), size = Size(s - inset * 2, s * 0.3f),
                        style = Stroke(s * w, cap = androidx.compose.ui.graphics.StrokeCap.Round),
                    )
                }
            }
            ShareTarget.More -> {
                drawRoundRect(Color(0xFF22201D), cornerRadius = r)
                val s = this.size.minDimension
                listOf(0.3f, 0.5f, 0.7f).forEach { x -> drawCircle(Color(0xFFF7F3EA), s * 0.055f, Offset(s * x, s * 0.5f)) }
            }
            ShareTarget.Photos -> {
                drawRoundRect(Color.White, cornerRadius = r)
                val petals = listOf(
                    0xFFF5A623, 0xFFF8E71C, 0xFF7ED321, 0xFF50E3C2,
                    0xFF4A90E2, 0xFF9013FE, 0xFFD0021B, 0xFFF56A00,
                )
                val s = this.size.minDimension
                petals.forEachIndexed { i, c ->
                    rotate(i * 45f) {
                        drawRoundRect(
                            Color(c).copy(alpha = 0.85f),
                            topLeft = Offset(center.x - s * 0.08f, center.y - s * 0.36f),
                            size = Size(s * 0.16f, s * 0.3f),
                            cornerRadius = CornerRadius(s * 0.08f),
                        )
                    }
                }
            }
        }
    }
}

private fun DrawScope.note(color: Color, dx: Float) {
    val s = size.minDimension
    val o = s * dx
    drawCircle(color, s * 0.12f, Offset(s * 0.42f + o, s * 0.66f + o), style = Stroke(s * 0.07f))
    drawLine(color, Offset(s * 0.54f + o, s * 0.66f + o), Offset(s * 0.54f + o, s * 0.2f + o), s * 0.07f)
    drawLine(color, Offset(s * 0.54f + o, s * 0.24f + o), Offset(s * 0.72f + o, s * 0.34f + o), s * 0.07f)
}
