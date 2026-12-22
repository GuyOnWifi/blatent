package com.blatant.latent.feature.edit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.media.MediaMetadataRetriever
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Frame extraction/decoding helpers for the cover picker and rotated-video
 * posters. Every file written here is a new app-owned JPEG under filesDir/covers;
 * camera-roll originals and existing session media are never overwritten.
 */
internal object VideoCoverFrames {

    const val DEFAULT_FRAME_COUNT = 16
    private const val MAX_EDGE = 1440

    suspend fun durationMs(path: String): Long = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(path)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.takeIf { it > 0L }
                ?: 0L
        } catch (_: Throwable) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    /** Small, evenly spaced frames across the clip for the sliding timeline. */
    suspend fun framesForStrip(
        path: String,
        durationMs: Long,
        count: Int = DEFAULT_FRAME_COUNT,
    ): List<Bitmap?> = withContext(Dispatchers.IO) {
        if (durationMs <= 0L || count <= 0) return@withContext emptyList()
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(path)
            val meta = readMeta(retriever)
            val durationUs = durationMs * 1000L
            // Keep every timestamp inside the clip; asking for a frame exactly
            // at the clip's duration can miss on some devices, and falling back
            // to 0 would show the first frame at the right edge of the strip.
            val lastUs = (durationUs - 1L).coerceAtLeast(0L)
            (0 until count).map { index ->
                val timeUs = if (count == 1) 0L else lastUs * index / (count - 1)
                val raw = runCatching {
                    retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }.getOrNull() ?: runCatching {
                    retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                }.getOrNull() ?: runCatching {
                    retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }.getOrNull()
                raw
                    ?.let { normalizeRotation(it, meta.rotation, meta.width, meta.height) }
                    ?.let { scaleDown(it, 280) }
            }
        } catch (_: Throwable) {
            emptyList()
        } finally {
            runCatching { retriever.release() }
        }
    }

    /** One frame at [timeUs] for the live preview / final cover. */
    suspend fun frameAt(path: String, timeUs: Long, maxEdge: Int = MAX_EDGE): Bitmap? =
        withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(path)
                val meta = readMeta(retriever)
                val durationUs = retriever
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()
                    ?.takeIf { it > 0L }
                    ?.let { it * 1000L }
                val safeTime = if (durationUs != null) {
                    timeUs.coerceIn(0L, (durationUs - 1L).coerceAtLeast(0L))
                } else {
                    timeUs.coerceAtLeast(0L)
                }
                val raw = runCatching {
                    retriever.getFrameAtTime(safeTime, MediaMetadataRetriever.OPTION_CLOSEST)
                }.getOrNull() ?: runCatching {
                    retriever.getFrameAtTime(safeTime, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }.getOrNull() ?: runCatching {
                    retriever.getFrameAtTime(0L)
                }.getOrNull() ?: return@withContext null
                scaleDown(normalizeRotation(raw, meta.rotation, meta.width, meta.height), maxEdge)
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { retriever.release() }
            }
        }

    /** Decodes a camera-roll photo (applying EXIF orientation on API 28+) scaled for a cover. */
    suspend fun decodePickedImage(context: Context, uri: Uri, maxEdge: Int = MAX_EDGE): Bitmap? =
        withContext(Dispatchers.IO) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val source = ImageDecoder.createSource(context.contentResolver, uri)
                    val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                        val longest = max(info.size.width, info.size.height)
                        if (longest > maxEdge) {
                            val sample = ceil(longest / maxEdge.toFloat()).toInt().coerceAtLeast(1)
                            decoder.setTargetSampleSize(sample)
                        }
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    }
                    scaleDown(decoded, maxEdge)
                } else {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    context.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, bounds)
                    }
                    val longest = max(bounds.outWidth, bounds.outHeight)
                    var sample = 1
                    if (longest > 0) {
                        while (longest / (sample * 2) >= maxEdge) sample *= 2
                    }
                    val options = BitmapFactory.Options().apply { inSampleSize = sample }
                    val decoded = context.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, options)
                    } ?: return@runCatching null
                    scaleDown(decoded, maxEdge)
                }
            }.getOrNull()
        }

    /**
     * Writes [bitmap] as a brand-new JPEG under filesDir/covers. Never replaces an
     * existing cover/poster path, so the original camera-roll/session media stays intact.
     */
    fun saveJpeg(
        context: Context,
        sessionId: String,
        bitmap: Bitmap,
        prefix: String,
    ): String? = runCatching {
        val dir = File(context.filesDir, "covers").apply { mkdirs() }
        val safeId = safeKey(sessionId)
        var file = File(dir, "$safeId-$prefix-${System.currentTimeMillis()}.jpg")
        var suffix = 1
        while (file.exists()) {
            file = File(dir, "$safeId-$prefix-${System.currentTimeMillis()}-${suffix++}.jpg")
        }
        file.outputStream().use { out ->
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)) error("jpeg encode failed")
        }
        if (file.length() <= 0L) {
            file.delete()
            return@runCatching null
        }
        file.absolutePath
    }.getOrNull()

    /** A fresh rotated poster for a clip whose persisted orientation changed. */
    suspend fun savePosterForVideo(
        context: Context,
        sessionId: String,
        videoPath: String,
    ): String? = withContext(Dispatchers.IO) {
        val frame = frameAt(videoPath, 1_000_000L / 2L, MAX_EDGE)
            ?: frameAt(videoPath, 0L, MAX_EDGE)
            ?: return@withContext null
        try {
            saveJpeg(context, sessionId, frame, "poster")
        } finally {
            runCatching { frame.recycle() }
        }
    }

    data class MediaMeta(val width: Int, val height: Int, val rotation: Int)

    private fun readMeta(retriever: MediaMetadataRetriever): MediaMeta = MediaMeta(
        width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0,
        height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0,
        rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0,
    )

    /**
     * MediaMetadataRetriever returns a coded-orientation frame on most devices and
     * a display-orientation one on some. When the frame's landscape/portrait shape
     * already matches the rotated display shape we leave it alone; otherwise turn it.
     */
    internal fun normalizeRotation(
        bitmap: Bitmap,
        rotationDegrees: Int,
        metaWidth: Int,
        metaHeight: Int,
    ): Bitmap {
        val rotation = VideoEdits.normalizeRotation(rotationDegrees)
        if (rotation == 0) return bitmap
        if ((rotation == 90 || rotation == 270) && metaWidth > 0 && metaHeight > 0) {
            val rawLandscape = metaWidth > metaHeight
            val displayLandscape = !rawLandscape
            val bitmapLandscape = bitmap.width > bitmap.height
            if (bitmapLandscape == displayLandscape) return bitmap
        }
        val turned = runCatching {
            val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrNull() ?: return bitmap
        if (turned !== bitmap) runCatching { bitmap.recycle() }
        return turned
    }

    fun scaleDown(bitmap: Bitmap, maxEdge: Int): Bitmap {
        val longest = max(bitmap.width, bitmap.height)
        if (longest <= maxEdge || longest <= 0) return bitmap
        val scale = maxEdge.toFloat() / longest
        val w = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
        val h = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
        val scaled = runCatching { Bitmap.createScaledBitmap(bitmap, w, h, true) }.getOrNull()
            ?: return bitmap
        if (scaled !== bitmap) runCatching { bitmap.recycle() }
        return scaled
    }

    fun safeKey(id: String): String {
        val cleaned = id.map { ch ->
            if (ch.isLetterOrDigit() || ch == '-' || ch == '_') ch else '_'
        }.joinToString("")
        return cleaned.takeIf { it.isNotBlank() } ?: "session"
    }
}
