package com.blatant.latent.feature.edit

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import com.blatant.latent.data.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer

/**
 * Rotation persistence for the review/edit flow.
 *
 * Rotating does not re-encode and never writes over the camera's original mp4:
 * the clip is remuxed into a fresh sibling under filesDir/edits with an MP4
 * orientation hint (MediaMuxer.setOrientationHint), which ExoPlayer, the poster
 * extractor, MediaUploads and VideoExporter all honor. A small sidecar records
 * the chosen angle until the Save session row is updated to the rotated file.
 */
internal object VideoEdits {

    private const val TAG = "VideoEdits"
    private const val MAX_SAMPLE_BYTES = 8 * 1024 * 1024

    data class PendingRotation(
        val degrees: Int,
        val sourcePath: String,
        val outputPath: String?,
    )

    fun normalizeRotation(degrees: Int): Int {
        val wrapped = ((degrees % 360) + 360) % 360
        return (((wrapped + 45) / 90) % 4) * 90
    }

    fun nextRotation(degrees: Int): Int = normalizeRotation(degrees + 90)

    /** Session ids are the prefix of `<id>.mp4` / `<id>.partN.mp4`. */
    fun sessionIdForClip(path: String): String {
        val name = File(path).name
        return name.substringBefore('.').takeIf { it.isNotBlank() }
            ?: "clip-${path.hashCode()}"
    }

    private fun editsDir(context: Context): File =
        File(context.filesDir, "edits").apply { mkdirs() }

    private fun pendingFile(context: Context, sessionId: String): File =
        File(editsDir(context), "${VideoCoverFrames.safeKey(sessionId)}.rotation")

    private fun sourceStamp(file: File): String = "${file.lastModified()}-${file.length()}"

    suspend fun rotateForPreview(
        context: Context,
        sourcePath: String,
        degrees: Int,
    ): String? = withContext(Dispatchers.IO) {
        val normalized = normalizeRotation(degrees)
        if (normalized == 0) return@withContext null
        val source = File(sourcePath)
        if (!source.exists() || source.length() <= 0L) return@withContext null
        val id = sessionIdForClip(sourcePath)
        val out = File(editsDir(context), "${VideoCoverFrames.safeKey(id)}-${sourceStamp(source)}-r$normalized.mp4")
        if (out.exists() && out.length() > 0L) return@withContext out.absolutePath
        if (!remuxWithRotation(source, out, normalized)) return@withContext null
        out.absolutePath
    }

    /** Records the rotation chosen in review/edit for the Save session row to apply. */
    fun savePendingRotation(
        context: Context,
        sourcePath: String,
        degrees: Int,
        outputPath: String?,
    ) {
        val normalized = normalizeRotation(degrees)
        val id = sessionIdForClip(sourcePath)
        val file = pendingFile(context, id)
        if (normalized == 0) {
            runCatching { file.delete() }
            return
        }
        runCatching {
            file.writeText(
                listOf(
                    normalized.toString(),
                    sourcePath,
                    outputPath.orEmpty(),
                ).joinToString("\n")
            )
        }
    }

    fun clearPendingRotationForClip(context: Context, clipPath: String) {
        val id = sessionIdForClip(clipPath)
        runCatching { pendingFile(context, id).delete() }
    }

    fun clearPendingRotation(context: Context, sessionId: String) {
        runCatching { pendingFile(context, sessionId).delete() }
    }

    fun readPendingRotation(context: Context, sessionId: String): PendingRotation? {
        val file = pendingFile(context, sessionId)
        val lines = runCatching { file.readLines() }.getOrNull() ?: return null
        val degrees = lines.getOrNull(0)?.trim()?.toIntOrNull() ?: return null
        val source = lines.getOrNull(1)?.takeIf { it.isNotBlank() } ?: return null
        val output = lines.getOrNull(2)?.takeIf { it.isNotBlank() }
        return PendingRotation(degrees, source, output)
    }

    /**
     * Applies a pending rotation to the freshly saved session row: points
     * videoLocalPath at the rotated derivative and writes a new poster for it.
     * Returns null when there is nothing to apply (or the row already points at
     * the derivative). The caller saves the returned row, then clears the sidecar.
     */
    suspend fun applyPendingToSession(context: Context, session: Session): Session? =
        withContext(Dispatchers.IO) {
            val pending = readPendingRotation(context, session.id) ?: return@withContext null
            val degrees = normalizeRotation(pending.degrees)
            if (degrees == 0) {
                clearPendingRotation(context, session.id)
                return@withContext null
            }
            val currentPath = session.videoLocalPath
            val pendingOutput = pending.outputPath?.let(::File)
            if (currentPath != null && pendingOutput != null &&
                File(currentPath).absolutePath == pendingOutput.absolutePath
            ) {
                clearPendingRotation(context, session.id)
                return@withContext null
            }
            val source = currentPath?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
                ?: return@withContext null
            if (pending.sourcePath.isNotBlank() &&
                File(pending.sourcePath).absolutePath != source.absolutePath
            ) {
                // The clip was replaced since the pending rotation was staged.
                clearPendingRotation(context, session.id)
                return@withContext null
            }
            var out = pendingOutput?.takeIf { it.exists() && it.length() > 0L }
            if (out == null) {
                val candidate = File(
                    editsDir(context),
                    "${VideoCoverFrames.safeKey(session.id)}-${sourceStamp(source)}-r$degrees.mp4",
                )
                if (!remuxWithRotation(source, candidate, degrees)) return@withContext null
                out = candidate
            }
            val poster = VideoCoverFrames.savePosterForVideo(context, session.id, out.absolutePath)
            session.copy(
                videoLocalPath = out.absolutePath,
                thumbnailLocalPath = poster ?: session.thumbnailLocalPath,
                thumbnailRemoteUrl = if (poster != null) null else session.thumbnailRemoteUrl,
            )
        }

    /**
     * Copies every video/audio sample into a new mp4 with [addedDegrees] on top
     * of the source track's existing rotation hint. Pure remux: no decode/encode.
     */
    internal fun remuxWithRotation(source: File, out: File, addedDegrees: Int): Boolean {
        if (out.exists()) runCatching { out.delete() }
        out.parentFile?.mkdirs()
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var started = false
        var ok = false
        try {
            extractor.setDataSource(source.absolutePath)
            val selected = ArrayList<Pair<Int, MediaFormat>>()
            var videoFormat: MediaFormat? = null
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                val mime = format.getString(MediaFormat.KEY_MIME)
                if (mime?.startsWith("video/") == true || mime?.startsWith("audio/") == true) {
                    selected.add(index to format)
                    if (videoFormat == null && mime?.startsWith("video/") == true) videoFormat = format
                }
            }
            if (videoFormat == null) error("no video track in ${source.name}")

            val sourceRotation = if (videoFormat.containsKey(MediaFormat.KEY_ROTATION)) {
                runCatching { videoFormat.getInteger(MediaFormat.KEY_ROTATION) }.getOrDefault(0)
            } else 0
            val totalRotation = normalizeRotation(sourceRotation + addedDegrees)

            val m = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = m
            m.setOrientationHint(totalRotation)
            val outputTracks = IntArray(extractor.trackCount) { -1 }
            for ((inputIndex, format) in selected) {
                outputTracks[inputIndex] = m.addTrack(format)
                extractor.selectTrack(inputIndex)
            }
            m.start()
            started = true

            val buffer = ByteBuffer.allocate(MAX_SAMPLE_BYTES)
            val info = MediaCodec.BufferInfo()
            var written = 0L
            while (true) {
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                val inputTrack = extractor.sampleTrackIndex
                val outputTrack = outputTracks.getOrNull(inputTrack) ?: -1
                if (outputTrack >= 0) {
                    info.offset = 0
                    info.size = size
                    info.presentationTimeUs = extractor.sampleTime.coerceAtLeast(0L)
                    info.flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else {
                        0
                    }
                    m.writeSampleData(outputTrack, buffer, info)
                    written++
                }
                if (!extractor.advance()) break
            }
            if (written <= 0L) error("no samples copied")
            m.stop()
            started = false
            m.release()
            muxer = null
            ok = out.exists() && out.length() > 0L
        } catch (t: Throwable) {
            Log.w(TAG, "rotation remux failed for ${source.name}", t)
            ok = false
        } finally {
            if (started) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
            if (!ok) runCatching { out.delete() }
        }
        return ok
    }
}
