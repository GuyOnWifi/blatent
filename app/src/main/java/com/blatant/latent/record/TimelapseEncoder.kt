package com.blatant.latent.record

import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import java.io.File

/**
 * Turns a slow trickle of still frames into a smooth 30 fps timelapse.
 *
 * CameraX 1.7's camera-video has no timelapse mode (the Recorder only records
 * real time), so we do it by hand: every few seconds a frame arrives as a
 * Bitmap, we convert it to YUV, hand it to an H.264 MediaCodec with a made-up
 * timestamp one 30th of a second after the last one, and MediaMuxer writes it
 * into an mp4. Two hours of work become a couple of minutes of video.
 *
 * Not thread-safe: call everything from the one camera analysis thread.
 */
class TimelapseEncoder(
    private val output: File,
    val width: Int = 720,
    val height: Int = 1280,
    private val fps: Int = 30,
) {
    private var codec: MediaCodec? = null
    private var muxer: MediaMuxer? = null
    private var track = -1
    private var muxerStarted = false
    private var frameIndex = 0L
    private val info = MediaCodec.BufferInfo()
    private var argb = IntArray(width * height)

    val framesWritten: Long get() = frameIndex

    private fun ensureStarted() {
        if (codec != null) return
        output.parentFile?.mkdirs()
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
            )
            setInteger(MediaFormat.KEY_BIT_RATE, 4_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
            configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            start()
        }
        muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    }

    /** Appends one frame. [frame] must already be [width] x [height]. */
    fun addFrame(frame: Bitmap) {
        ensureStarted()
        val c = codec ?: return
        val index = c.dequeueInputBuffer(TIMEOUT_US)
        if (index < 0) {
            // the encoder is backed up; drop this frame rather than stall the camera
            drain(endOfStream = false)
            return
        }
        val image = c.getInputImage(index)
        if (image == null) {
            c.queueInputBuffer(index, 0, 0, ptsUs(), 0)
            return
        }
        frame.getPixels(argb, 0, width, 0, 0, width, height)
        writeYuv(image, argb)
        val size = width * height * 3 / 2
        c.queueInputBuffer(index, 0, size, ptsUs(), 0)
        frameIndex++
        drain(endOfStream = false)
    }

    private fun ptsUs() = frameIndex * 1_000_000L / fps

    /**
     * Closes the file. Returns true when there is a playable mp4 on disk,
     * false (and no file) when not a single frame ever made it in.
     */
    fun finish(): Boolean {
        val c = codec ?: return false
        val ok = try {
            val index = c.dequeueInputBuffer(TIMEOUT_US * 10)
            if (index >= 0) {
                c.queueInputBuffer(index, 0, 0, ptsUs(), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            }
            drain(endOfStream = true)
            val wrote = muxerStarted && frameIndex > 0
            if (muxerStarted) muxer?.stop()
            wrote
        } catch (t: Throwable) {
            Log.w(TAG, "timelapse finish failed", t)
            false
        } finally {
            runCatching { c.stop() }
            runCatching { c.release() }
            runCatching { muxer?.release() }
            codec = null
            muxer = null
        }
        if (!ok) output.delete()
        return ok
    }

    /** Throws away everything, file included. */
    fun abandon() {
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        runCatching { muxer?.release() }
        codec = null
        muxer = null
        output.delete()
    }

    private fun drain(endOfStream: Boolean) {
        val c = codec ?: return
        val m = muxer ?: return
        var spins = 0
        while (true) {
            val index = c.dequeueOutputBuffer(info, TIMEOUT_US)
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream || ++spins > 200) return
                }
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!muxerStarted) {
                        track = m.addTrack(c.outputFormat)
                        m.start()
                        muxerStarted = true
                    }
                }
                index >= 0 -> {
                    val buf = c.getOutputBuffer(index)
                    val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (buf != null && info.size > 0 && muxerStarted && !isConfig) {
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        m.writeSampleData(track, buf, info)
                    }
                    c.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    /**
     * ARGB to YUV 4:2:0 (BT.601, limited range), written plane by plane so it
     * works whatever layout the device's encoder prefers (I420, NV12, NV21).
     */
    private fun writeYuv(image: android.media.Image, px: IntArray) {
        val planes = image.planes
        val y = planes[0]
        val u = planes[1]
        val v = planes[2]
        val yBuf = y.buffer
        val yRow = y.rowStride
        val yPix = y.pixelStride
        for (row in 0 until height) {
            val base = row * width
            for (col in 0 until width) {
                val c = px[base + col]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                val luma = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
                yBuf.put(row * yRow + col * yPix, luma.toByte())
            }
        }
        val uBuf = u.buffer
        val vBuf = v.buffer
        for (row in 0 until height / 2) {
            for (col in 0 until width / 2) {
                val c = px[(row * 2) * width + col * 2]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                val cb = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                val cr = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                uBuf.put(row * u.rowStride + col * u.pixelStride, cb.toByte())
                vBuf.put(row * v.rowStride + col * v.pixelStride, cr.toByte())
            }
        }
    }

    private companion object {
        const val TAG = "TimelapseEncoder"
        const val TIMEOUT_US = 10_000L
    }
}
