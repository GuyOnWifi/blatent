package com.blatant.latent.feature.edit

import android.content.ContentValues
import android.content.Context
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import com.blatant.latent.core.LatentColors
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

    /**
     * Puts the exported mp4 on the system clipboard as a content URI (the
     * Android equivalent of iOS's video pasteboard item). Returns false when
     * the clipboard service is unavailable.
     */
    fun copyToClipboard(context: Context, file: File): Boolean = runCatching {
        val uri = uriFor(context, file)
        val clip = ClipData("Latent video", arrayOf("video/mp4"), ClipData.Item(uri))
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(clip)
        true
    }.getOrDefault(false)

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
    val context = LocalContext.current
    // The REAL launcher icon of the app you're sharing to. These used to be painted
    // by hand in Canvas — an Instagram outline, a Spotify circle — which is why they
    // looked broken next to the real thing.
    val packageName = remember(target) { target.resolvedPackage(context) }
    val bitmap = remember(packageName) {
        packageName?.let { pkg ->
            runCatching {
                context.packageManager.getApplicationIcon(pkg)
                    .toBitmap(width = 152, height = 152)
                    .asImageBitmap()
            }.getOrNull()
        }
    }
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = null,
                modifier = Modifier.size(size).clip(RoundedCornerShape(size * 0.24f)),
                contentScale = ContentScale.Crop,
            )
        } else {
            // Only "More" reaches this: a neutral tile with a dotted glyph, because
            // there is no app behind it.
            Box(
                Modifier
                    .size(size)
                    .clip(RoundedCornerShape(size * 0.24f))
                    .background(LatentColors.Control),
                contentAlignment = Alignment.Center,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    repeat(3) {
                        Box(
                            Modifier
                                .size(size * 0.11f)
                                .clip(CircleShape)
                                .background(LatentColors.Text2)
                        )
                    }
                }
            }
        }
    }
}

/** Which installed app a target points at (Messages and Photos are resolved to the default app). */
internal fun ShareTarget.resolvedPackage(context: Context): String? {
    pkg?.let { return it }
    val pm = context.packageManager
    return when (this) {
        ShareTarget.Messages -> if (Build.VERSION.SDK_INT >= 19) {
            android.provider.Telephony.Sms.getDefaultSmsPackage(context)
        } else null
        ShareTarget.Photos -> {
            val intent = Intent(Intent.ACTION_VIEW).setType("image/*")
            runCatching { pm.resolveActivity(intent, 0)?.activityInfo?.packageName }.getOrNull()
                ?: runCatching { pm.resolveActivity(Intent(android.content.Intent.ACTION_PICK).setType("image/*"), 0)?.activityInfo?.packageName }.getOrNull()
        }
        else -> null
    }
}

private fun DrawScope.note(color: Color, dx: Float) {
    val s = size.minDimension
    val o = s * dx
    drawCircle(color, s * 0.12f, Offset(s * 0.42f + o, s * 0.66f + o), style = Stroke(s * 0.07f))
    drawLine(color, Offset(s * 0.54f + o, s * 0.66f + o), Offset(s * 0.54f + o, s * 0.2f + o), s * 0.07f)
    drawLine(color, Offset(s * 0.54f + o, s * 0.24f + o), Offset(s * 0.72f + o, s * 0.34f + o), s * 0.07f)
}
