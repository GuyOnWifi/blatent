package com.blatant.latent.feature.edit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.util.Log
import android.view.Surface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import kotlin.coroutines.coroutineContext

/** What the exporter produced, and whether the stickers made it into the pixels. */
data class ExportResult(val file: File, val burnedOverlays: Boolean)

/**
 * Turns a session timelapse plus a [StorySpec] into a 1080×1920 H.264 story.
 *
 * The pipeline, frame by frame:
 *   MediaExtractor → MediaCodec decoder (YUV Image) → Bitmap → Canvas
 *   (center-crop to 9:16, overlays, trim window, speed resampling)
 *   → encoder input Surface → MediaCodec H.264 → MediaMuxer.
 *
 * Decoded frames are read with `getOutputImage` rather than an ImageReader
 * surface: same YUV_420_888 Image, but no second thread and no format
 * negotiation that some vendor decoders refuse.
 *
 * Speed is honest resampling, not a container trick: we walk target output
 * times at 30fps and pick the first source frame at or past each one, so 8×
 * really drops seven frames in eight.
 *
 * A session recorded with the camera off has no video; it still exports, as
 * five seconds of the clock running over ink.
 *
 * If the codec path throws, we fall back to copying the source untouched so
 * share still works. [ExportResult.burnedOverlays] tells the caller which.
 */
class VideoExporter(private val context: Context) {

    private val painter = StoryOverlayPainter(context)

    suspend fun export(
        sessionId: String,
        sourcePath: String?,
        spec: StorySpec,
        onProgress: (Float) -> Unit = {},
    ): ExportResult = withContext(Dispatchers.Default) {
        val dir = File(context.filesDir, "exports").apply { mkdirs() }
        val out = File(dir, "$sessionId.mp4")
        val src = sourcePath?.let(::File)?.takeIf { it.exists() && it.length() > 0 }
        try {
            compose(src, out, spec, onProgress)
            ExportResult(out, burnedOverlays = true)
        } catch (t: Throwable) {
            coroutineContext.ensureActive()
            Log.w(TAG, "burn-in export failed, sharing the raw clip", t)
            if (src == null) throw t
            src.copyTo(out, overwrite = true)
            ExportResult(out, burnedOverlays = false)
        }
    }

    private suspend fun compose(src: File?, out: File, spec: StorySpec, onProgress: (Float) -> Unit) {
        val encoder = Encoder(out)
        val frame = Bitmap.createBitmap(OUT_W, OUT_H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(frame)
        try {
            if (src == null) {
                val frames = FPS * 5
                for (i in 0 until frames) {
                    coroutineContext.ensureActive()
                    canvas.drawColor(INK)
                    painter.draw(canvas, OUT_W.toFloat(), OUT_H.toFloat(), spec, i / (frames - 1f))
                    encoder.post(frame, i * FRAME_US)
                    onProgress(i / frames.toFloat())
                }
            } else {
                decodeInto(src, spec, canvas, frame, encoder, onProgress)
            }
            encoder.finish()
        } finally {
            encoder.release()
            frame.recycle()
        }
    }

    private suspend fun decodeInto(
        src: File,
        spec: StorySpec,
        canvas: Canvas,
        frame: Bitmap,
        encoder: Encoder,
        onProgress: (Float) -> Unit,
    ) {
        val ex = MediaExtractor().apply { setDataSource(src.absolutePath) }
        val track = (0 until ex.trackCount).firstOrNull {
            ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
        } ?: error("no video track in ${src.name}")
        ex.selectTrack(track)
        val fmt = ex.getTrackFormat(track)
        val mime = fmt.getString(MediaFormat.KEY_MIME)!!
        val durUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
        require(durUs > 0) { "unknown duration" }
        val rotation = if (fmt.containsKey(MediaFormat.KEY_ROTATION)) {
            fmt.getInteger(MediaFormat.KEY_ROTATION)
        } else {
            sourceRotation(src)
        }

        val inUs = (durUs * spec.trimIn).toLong()
        val outUs = (durUs * spec.trimOut).toLong().coerceAtLeast(inUs + 100_000)
        val stepUs = (FRAME_US * spec.speed).toLong().coerceAtLeast(1)

        fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
        val dec = MediaCodec.createDecoderByType(mime)
        dec.configure(fmt, null, null, 0)
        dec.start()
        ex.seekTo(inUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

        val info = MediaCodec.BufferInfo()
        val yuv = YuvConverter()
        var srcBitmap: Bitmap? = null
        var nextTargetUs = inUs
        var outPts = 0L
        var inputDone = false
        var outputDone = false
        try {
            while (!outputDone) {
                coroutineContext.ensureActive()
                if (!inputDone) {
                    val i = dec.dequeueInputBuffer(TIMEOUT_US)
                    if (i >= 0) {
                        val buf = dec.getInputBuffer(i)!!
                        val n = ex.readSampleData(buf, 0)
                        if (n < 0 || ex.sampleTime > outUs + stepUs) {
                            dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            dec.queueInputBuffer(i, 0, n, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val o = dec.dequeueOutputBuffer(info, TIMEOUT_US)
                if (o < 0) continue
                val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                val pts = info.presentationTimeUs
                // Lazily convert: only frames that land on a target output time pay for YUV→RGB.
                if (info.size > 0 && pts >= nextTargetUs && pts <= outUs) {
                    val img = dec.getOutputImage(o) ?: error("decoder gave no Image")
                    srcBitmap = yuv.toBitmap(img, srcBitmap)
                    img.close()
                    while (nextTargetUs <= pts && nextTargetUs <= outUs) {
                        canvas.drawColor(INK)
                        drawCover(canvas, srcBitmap, rotation)
                        val progress = nextTargetUs.toFloat() / durUs
                        painter.draw(canvas, OUT_W.toFloat(), OUT_H.toFloat(), spec, progress)
                        encoder.post(frame, outPts)
                        outPts += FRAME_US
                        nextTargetUs += stepUs
                    }
                    onProgress(((pts - inUs).toFloat() / (outUs - inUs)).coerceIn(0f, 1f))
                }
                dec.releaseOutputBuffer(o, false)
                if (eos || pts > outUs) outputDone = true
            }
            require(outPts > 0) { "trim window held no frames" }
        } finally {
            dec.stop(); dec.release(); ex.release()
            srcBitmap?.recycle()
        }
    }

    /** Some extractors omit KEY_ROTATION from the track format; ask the retriever as a fallback. */
    private fun sourceRotation(src: File): Int {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(src.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        } catch (_: Throwable) {
            0
        } finally {
            runCatching { retriever.release() }
        }
    }

    private val coverPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val dst = RectF()

    /** Center-crop the source into the 9:16 frame, honoring the track's rotation tag. */
    private fun drawCover(canvas: Canvas, bmp: Bitmap, rotation: Int) {
        val rotated = rotation == 90 || rotation == 270
        val bw = if (rotated) bmp.height.toFloat() else bmp.width.toFloat()
        val bh = if (rotated) bmp.width.toFloat() else bmp.height.toFloat()
        val scale = maxOf(OUT_W / bw, OUT_H / bh)
        canvas.save()
        canvas.translate(OUT_W / 2f, OUT_H / 2f)
        canvas.rotate(rotation.toFloat())
        val w = bmp.width * scale
        val h = bmp.height * scale
        dst.set(-w / 2f, -h / 2f, w / 2f, h / 2f)
        canvas.drawBitmap(bmp, null, dst, coverPaint)
        canvas.restore()
    }

    /**
     * H.264 encoder fed through its input Surface. Frames are drawn with a
     * hardware canvas; a Surface canvas can't stamp a presentation time, so the
     * drain thread rewrites each output buffer's pts from [ptsQueue] in order
     * (the AVC encoder emits no B-frames from surface input, so order holds).
     * Draining on its own thread means a full output queue can never deadlock
     * `lockHardwareCanvas`.
     */
    private class Encoder(out: File) {
        private val codec: MediaCodec
        private val surface: Surface
        private val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        private val ptsQueue = LinkedBlockingQueue<Long>()
        private val drain: Thread
        @Volatile private var failure: Throwable? = null
        private var posted = 0

        init {
            val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, OUT_W, OUT_H).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, 8_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            surface = codec.createInputSurface()
            codec.start()
            drain = Thread({ runCatching { drainLoop() }.onFailure { failure = it } }, "latent-export-drain")
            drain.start()
        }

        fun post(frame: Bitmap, ptsUs: Long) {
            failure?.let { throw it }
            ptsQueue.put(ptsUs)
            val c = try { surface.lockHardwareCanvas() } catch (_: Throwable) { surface.lockCanvas(null) }
            c.drawBitmap(frame, 0f, 0f, null)
            surface.unlockCanvasAndPost(c)
            posted++
        }

        fun finish() {
            codec.signalEndOfInputStream()
            drain.join(15_000)
            failure?.let { throw it }
        }

        fun release() {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            runCatching { surface.release() }
            runCatching { muxer.release() }
        }

        private fun drainLoop() {
            val info = MediaCodec.BufferInfo()
            var track = -1
            while (true) {
                val o = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                when {
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                    }
                    o >= 0 -> {
                        val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                        if (!config && info.size > 0 && track >= 0) {
                            info.presentationTimeUs = ptsQueue.poll() ?: info.presentationTimeUs
                            muxer.writeSampleData(track, codec.getOutputBuffer(o)!!, info)
                        }
                        codec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            if (track >= 0) muxer.stop()
                            return
                        }
                    }
                }
            }
        }
    }

    /**
     * YUV_420_888 → ARGB, BT.601 limited range, in plain Kotlin. Handles any
     * plane stride / pixel stride layout (planar I420 or semi-planar NV12/21).
     * Buffers are reused across frames; at 1080p this is tens of ms a frame,
     * which is fine for a timelapse that is a few hundred frames long.
     */
    private class YuvConverter {
        private var y = ByteArray(0)
        private var u = ByteArray(0)
        private var v = ByteArray(0)
        private var argb = IntArray(0)

        fun toBitmap(img: Image, reuse: Bitmap?): Bitmap {
            val crop: Rect = img.cropRect
            val w = crop.width()
            val h = crop.height()
            val planes = img.planes
            y = copy(planes[0].buffer, y)
            u = copy(planes[1].buffer, u)
            v = copy(planes[2].buffer, v)
            val yRow = planes[0].rowStride
            val yPix = planes[0].pixelStride
            val cRow = planes[1].rowStride
            val cPix = planes[1].pixelStride
            if (argb.size < w * h) argb = IntArray(w * h)
            var idx = 0
            for (row in 0 until h) {
                val sy = row + crop.top
                val yBase = sy * yRow
                val cBase = (sy shr 1) * cRow
                for (col in 0 until w) {
                    val sx = col + crop.left
                    val yy = (y[yBase + sx * yPix].toInt() and 0xFF) - 16
                    val ci = cBase + (sx shr 1) * cPix
                    val uu = (u[ci].toInt() and 0xFF) - 128
                    val vv = (v[ci].toInt() and 0xFF) - 128
                    val yc = 1192 * yy.coerceAtLeast(0)
                    val r = ((yc + 1634 * vv) shr 10).coerceIn(0, 255)
                    val g = ((yc - 833 * vv - 400 * uu) shr 10).coerceIn(0, 255)
                    val b = ((yc + 2066 * uu) shr 10).coerceIn(0, 255)
                    argb[idx++] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            val bmp = reuse?.takeIf { it.width == w && it.height == h }
                ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { reuse?.recycle() }
            bmp.setPixels(argb, 0, w, 0, 0, w, h)
            return bmp
        }

        private fun copy(buf: java.nio.ByteBuffer, into: ByteArray): ByteArray {
            buf.rewind()
            val out = if (into.size >= buf.remaining()) into else ByteArray(buf.remaining())
            buf.get(out, 0, buf.remaining())
            return out
        }
    }

    companion object {
        private const val TAG = "VideoExporter"
        const val OUT_W = 1080
        const val OUT_H = 1920
        private const val FPS = 30
        private const val FRAME_US = 1_000_000L / FPS
        private const val TIMEOUT_US = 10_000L
        private val INK = Color.rgb(0x0E, 0x0D, 0x0C)
    }
}
