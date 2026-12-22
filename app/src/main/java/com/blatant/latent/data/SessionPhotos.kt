package com.blatant.latent.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Extra photos attached to a session in Save session (camera or library).
 *
 * They reuse [PostMedia] as their representation and live as local `file://`
 * image slides in [Session.media]. The durable copy is the session row's
 * `photosJson` column, so a draft or process restart keeps them. Files are
 * copied into app-private storage before the row is touched, and uploads read
 * the same list from [com.blatant.latent.data.local.SessionRow.photosJson].
 *
 * Nothing here claims a photo is in the cloud: [com.blatant.latent.data.remote.MediaUploads]
 * uploads each one and keeps the local copy until the backend confirms its media row.
 */
object SessionPhotos {

    /** App-private directory under filesDir that holds attached photo files. */
    const val ROOT_DIR = "session-photos"

    /** Cache directory exposed through the existing FileProvider for TakePicture. */
    private const val CAMERA_DIR = "session-photo-camera"

    /** True for an image slide backed by a local file (not a remote media URL). */
    fun isLocalPhoto(media: PostMedia): Boolean =
        media.kind == PostMedia.Kind.Image && localFile(media) != null

    /** The local file behind a local photo slide, or null for a remote URL/other slide. */
    fun localFile(media: PostMedia): File? {
        if (media.kind != PostMedia.Kind.Image) return null
        val raw = media.url?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val rawPath = when {
            raw.startsWith("file://") -> raw.removePrefix("file://")
            raw.startsWith("/") -> raw
            else -> return null
        }
        val path = rawPath.takeIf { it.isNotBlank() } ?: return null
        return File(path)
    }

    /** The `file://` URL stored in a local slide's [PostMedia.url]. */
    fun fileUri(file: File): String = "file://" + file.absolutePath

    /**
     * JSON for the local image slides in [media]. Remote slides and the clip are
     * ignored, and an empty result is stored as null.
     */
    fun encodeLocalPhotos(media: List<PostMedia>): String? = encodePhotos(localPhotosOf(media))

    /** Reads the persisted local slides back in carousel order; malformed rows are skipped. */
    fun decodeLocalPhotos(json: String?): List<PostMedia> {
        if (json.isNullOrBlank()) return emptyList()
        val array = runCatching { Json.parseToJsonElement(json) as? JsonArray }.getOrNull()
            ?: return emptyList()
        return array.mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            val id = o.stringValue("id") ?: return@mapNotNull null
            val url = o.stringValue("url") ?: return@mapNotNull null
            val slide = PostMedia(
                id = id,
                kind = PostMedia.Kind.Image,
                url = url,
                position = o.intValue("position"),
                width = o.intValue("width")?.takeIf { it > 0 },
                height = o.intValue("height")?.takeIf { it > 0 },
            )
            slide.takeIf(::isLocalPhoto)
        }.distinctBy { it.id }.let { PostMedia.ordered(it) }
    }

    /** Local added photos on a session, in order (clip excluded). */
    fun localPhotosOf(media: List<PostMedia>): List<PostMedia> =
        PostMedia.ordered(media.filter(::isLocalPhoto))

    /** The next stable carousel position for an added photo (the clip sits at 0). */
    fun nextPosition(existing: List<PostMedia>): Int =
        ((existing.mapNotNull { it.position }.maxOrNull() ?: 0) + 1).coerceAtLeast(1)

    /**
     * Slides for a device-local session: empty when no extra photos were added
     * (callers keep their existing single-clip fallback), otherwise the clip
     * first followed by the local photos in position order.
     */
    fun localMediaSlides(
        sessionId: String,
        videoLocalPath: String?,
        videoRemoteUrl: String?,
        thumbnailRemoteUrl: String?,
        photos: List<PostMedia>,
    ): List<PostMedia> {
        val ordered = localPhotosOf(photos)
        if (ordered.isEmpty()) return emptyList()
        val out = ArrayList<PostMedia>(ordered.size + 1)
        if (!videoLocalPath.isNullOrBlank() || !videoRemoteUrl.isNullOrBlank()) {
            out += PostMedia(
                id = "local-video-$sessionId",
                kind = PostMedia.Kind.Video,
                url = videoRemoteUrl,
                thumbnailUrl = thumbnailRemoteUrl,
                position = 0,
            )
        }
        out += ordered
        return PostMedia.ordered(out)
    }

    /**
     * Adds any local photos the cloud media rows don't yet carry to a session's
     * slides. Matching is by stable position (and id), so a fully uploaded post
     * stays on the signed remote rows instead of duplicating them.
     */
    fun mergeLocalPhotos(session: Session, localPhotos: List<PostMedia>): List<PostMedia> {
        val local = localPhotosOf(localPhotos)
        if (local.isEmpty()) return session.media
        val remoteImages = session.media.filter { it.kind == PostMedia.Kind.Image }
        val remotePositions = remoteImages.mapNotNull { it.position }.toSet()
        val remoteIds = remoteImages.map { it.id }.toSet()
        val missing = local.filter { photo ->
            (photo.id.isBlank() || photo.id !in remoteIds) &&
                (photo.position == null || photo.position !in remotePositions)
        }
        if (missing.isEmpty()) return session.media
        if (session.media.isEmpty()) {
            return localMediaSlides(
                sessionId = session.id,
                videoLocalPath = session.videoLocalPath,
                videoRemoteUrl = session.videoRemoteUrl,
                thumbnailRemoteUrl = session.thumbnailRemoteUrl,
                photos = missing,
            )
        }
        return PostMedia.ordered(session.media + missing)
    }

    /** Deletes a photo's local file and its now-empty session directory. */
    fun deleteLocalFile(photo: PostMedia) {
        val file = localFile(photo) ?: return
        runCatching { file.delete() }
        val parent = file.parentFile
        if (parent?.parentFile?.name == ROOT_DIR && parent.list()?.isEmpty() == true) {
            runCatching { parent.delete() }
        }
    }

    /**
     * Copies a picked/captured image into app-private storage and returns its
     * local slide (position unset; the repository assigns the next order slot).
     * Content URIs work for both library picks and camera captures.
     */
    suspend fun importFromUri(context: Context, sessionId: String, source: Uri): Result<PostMedia> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(sessionId.isNotBlank()) { "Missing session id." }
                val mime = runCatching { context.contentResolver.getType(source) }.getOrNull()
                val extension = extensionFor(mime, source.lastPathSegment)
                val id = UUID.randomUUID().toString()
                val dir = sessionDir(context, sessionId).also { it.mkdirs() }
                val temp = File(dir, "$id.part")
                try {
                    val input = context.contentResolver.openInputStream(source)
                        ?: throw IOException("Couldn't open that photo.")
                    input.use { src ->
                        temp.outputStream().use { out -> src.copyTo(out) }
                    }
                    if (temp.length() <= 0L) throw IOException("That photo is empty.")
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(temp.absolutePath, bounds)
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                        throw IOException("That file isn't a readable image.")
                    }
                    var width = bounds.outWidth
                    var height = bounds.outHeight
                    val orientation = runCatching {
                        ExifInterface(temp.absolutePath).getAttributeInt(
                            ExifInterface.TAG_ORIENTATION,
                            ExifInterface.ORIENTATION_NORMAL,
                        )
                    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
                    if (orientation in 5..8) {
                        val swap = width
                        width = height
                        height = swap
                    }
                    val target = File(dir, "$id.$extension")
                    if (!temp.renameTo(target)) {
                        temp.copyTo(target, overwrite = true)
                        temp.delete()
                    }
                    // A camera capture target in our cache is consumed once copied.
                    when (source.scheme) {
                        "file" -> {
                            val original = source.path?.let(::File)
                            if (original != null) deleteIfCameraCapture(context, original)
                        }
                        "content" -> {
                            val stagedName = source.lastPathSegment
                            if (!stagedName.isNullOrBlank()) {
                                runCatching {
                                    val staged = File(File(context.cacheDir, CAMERA_DIR), stagedName)
                                    if (staged.exists()) staged.delete()
                                }
                            }
                        }
                    }
                    PostMedia(
                        id = id,
                        kind = PostMedia.Kind.Image,
                        url = fileUri(target),
                        position = null,
                        width = width,
                        height = height,
                    )
                } catch (t: Throwable) {
                    runCatching { temp.delete() }
                    throw t
                }
            }
        }

    /** Convenience for callers holding a File (e.g. a camera capture saved to disk). */
    suspend fun importFromFile(context: Context, sessionId: String, file: File): Result<PostMedia> =
        importFromUri(context, sessionId, Uri.fromFile(file))

    /** Imports a bitmap (e.g. from a TakePicturePreview-style camera flow) as a JPEG. */
    suspend fun importBitmap(context: Context, sessionId: String, bitmap: Bitmap): Result<PostMedia> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(sessionId.isNotBlank()) { "Missing session id." }
                require(bitmap.width > 0 && bitmap.height > 0) { "That photo is empty." }
                val id = UUID.randomUUID().toString()
                val dir = sessionDir(context, sessionId).also { it.mkdirs() }
                val temp = File(dir, "$id.part")
                try {
                    val wrote = temp.outputStream().use { out ->
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
                    }
                    if (!wrote || temp.length() <= 0L) throw IOException("Couldn't save that photo.")
                    val target = File(dir, "$id.jpg")
                    if (!temp.renameTo(target)) {
                        temp.copyTo(target, overwrite = true)
                        temp.delete()
                    }
                    PostMedia(
                        id = id,
                        kind = PostMedia.Kind.Image,
                        url = fileUri(target),
                        position = null,
                        width = bitmap.width,
                        height = bitmap.height,
                    )
                } catch (t: Throwable) {
                    runCatching { temp.delete() }
                    throw t
                }
            }
        }

    /**
     * A fresh cache file the Save session camera launcher can capture into with
     * [cameraCaptureUri] and then hand to SessionRepository.addPhoto/importFromFile.
     */
    fun cameraCaptureFile(context: Context, sessionId: String): File {
        val dir = File(context.cacheDir, CAMERA_DIR).also { it.mkdirs() }
        val file = File(dir, "${safeSegment(sessionId)}-${UUID.randomUUID()}.jpg")
        runCatching { file.createNewFile() }
        return file
    }

    /** Content URI authorised by the existing FileProvider for [cameraCaptureFile]. */
    fun cameraCaptureUri(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    private fun encodePhotos(local: List<PostMedia>): String? {
        val ordered = PostMedia.ordered(local).filter { !it.url.isNullOrBlank() }
        if (ordered.isEmpty()) return null
        return buildJsonArray {
            ordered.forEach { photo ->
                add(buildJsonObject {
                    put("id", photo.id)
                    put("kind", "image")
                    put("url", photo.url.orEmpty())
                    photo.position?.let { put("position", it) }
                    photo.width?.let { put("width", it) }
                    photo.height?.let { put("height", it) }
                })
            }
        }.toString()
    }

    private fun sessionDir(context: Context, sessionId: String): File =
        File(File(context.filesDir, ROOT_DIR), safeSegment(sessionId))

    private fun safeSegment(raw: String): String {
        val cleaned = raw.trim().map { ch ->
            if (ch.isLetterOrDigit() || ch == '-' || ch == '_' || ch == '.') ch else '_'
        }.joinToString("").trim('.')
        return cleaned.ifBlank { "session" }
    }

    private fun deleteIfCameraCapture(context: Context, file: File) {
        runCatching {
            val root = File(context.cacheDir, CAMERA_DIR).canonicalPath + File.separator
            if (file.canonicalPath.startsWith(root)) file.delete()
        }
    }

    private fun extensionFor(mime: String?, name: String?): String {
        val type = mime?.lowercase()?.substringBefore(';')?.trim().orEmpty()
        when (type) {
            "image/png" -> return "png"
            "image/webp" -> return "webp"
            "image/gif" -> return "gif"
            "image/heic" -> return "heic"
            "image/heif" -> return "heif"
            "image/jpeg", "image/jpg" -> return "jpg"
        }
        val ext = name?.substringBefore('?')?.substringAfterLast('.', "")?.lowercase().orEmpty()
        return when (ext) {
            "png", "webp", "gif", "heic", "heif" -> ext
            "jpeg", "jpg" -> "jpg"
            else -> "jpg"
        }
    }

    private fun JsonObject.stringValue(key: String): String? =
        (this[key] as? JsonPrimitive)
            ?.takeIf { it !is JsonNull }
            ?.content
            ?.takeIf { it.isNotBlank() }

    private fun JsonObject.intValue(key: String): Int? {
        val raw = stringValue(key) ?: return null
        return raw.toIntOrNull() ?: raw.toDoubleOrNull()?.toInt()
    }
}

/** The local added photos on a session, in carousel order. */
val Session.localPhotos: List<PostMedia>
    get() = SessionPhotos.localPhotosOf(media)

/** The app-private file behind a local photo slide, or null for a remote/other slide. */
fun PostMedia.localPhotoFile(): File? = SessionPhotos.localFile(this)
