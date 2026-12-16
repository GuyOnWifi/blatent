package com.blatant.latent.record

import android.media.Image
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
 * real time), so we do it by hand: every few seconds a frame arrives as YUV
 * 4:2:0 (NV21), straight from CameraX's image analysis stream with no RGB
 * round-trip, we copy its planes into an H.264 MediaCodec with a made-up
 * timestamp one 30th of a second after the last one, and MediaMuxer writes it
 * into an mp4. [TimelapsePacing] keeps any session's clip around 15-30 s.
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

    val framesWritten: Long get() = frameIndex

    private fun ensureStarted() {
        if (codec != null) return
        output.parentFile?.mkdirs()
        codec = runCatching { startCodec(allKeyframes = true) }
            .onFailure { Log.w(TAG, "all-keyframe encode refused; falling back", it) }
            .getOrNull()
            ?: startCodec(allKeyframes = false)
        muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    }

    /**
     * Every frame is requested as a keyframe so adaptive pacing (#213) can drop
     * every other frame of a finished clip with a plain remux, no re-encode.
     * Intra-only frames need more bits for the same look, hence the higher
     * rate; the clip is capped near 30 s, so files stay smaller than before.
     */
    private fun startCodec(allKeyframes: Boolean): MediaCodec {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
            )
            setInteger(MediaFormat.KEY_BIT_RATE, if (allKeyframes) INTRA_BIT_RATE else BIT_RATE)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            // 0 = every frame a keyframe. Fallback: one every 5 s of playback.
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, if (allKeyframes) 0 else KEY_FRAME_INTERVAL_SEC)
        }
        val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        try {
            c.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            c.start()
        } catch (t: Throwable) {
            runCatching { c.release() }
            throw t
        }
        return c
    }

    /** Appends one frame. [nv21] must be [width] x [height] in NV21 (Y, then interleaved VU). */
    fun addFrame(nv21: ByteArray) {
        ensureStarted()
        val c = codec ?: return
        val size = width * height * 3 / 2
        if (nv21.size < size) return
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
        writeNv21(image, nv21)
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
     * Copies NV21 straight into the encoder's YUV planes, preserving the
     * camera's luma and chroma values. Written plane by plane so it works
     * whatever layout the device's encoder prefers (I420, NV12, NV21).
     *
     * NV21 has V before U in its interleaved chroma half; the encoder's input
     * Image exposes separate U (plane 1) and V (plane 2) views either way.
     */
    private fun writeNv21(image: Image, nv21: ByteArray) {
        val planes = image.planes
        val y = planes[0]
        val u = planes[1]
        val v = planes[2]
        val yBuf = y.buffer
        val yRow = y.rowStride
        val yPix = y.pixelStride
        for (row in 0 until height) {
            val src = row * width
            val dst = row * yRow
            for (col in 0 until width) {
                yBuf.put(dst + col * yPix, nv21[src + col])
            }
        }
        val uBuf = u.buffer
        val vBuf = v.buffer
        val uRow = u.rowStride
        val vRow = v.rowStride
        val uPix = u.pixelStride
        val vPix = v.pixelStride
        val ySize = width * height
        val cw = width / 2
        val ch = height / 2
        for (row in 0 until ch) {
            val src = ySize + row * width
            val dstU = row * uRow
            val dstV = row * vRow
            for (col in 0 until cw) {
                val i = src + col * 2
                uBuf.put(dstU + col * uPix, nv21[i + 1])
                vBuf.put(dstV + col * vPix, nv21[i])
            }
        }
    }

    private companion object {
        const val TAG = "TimelapseEncoder"
        const val TIMEOUT_US = 10_000L

        /** Native clips run around 5.6 Mbps; 6 Mbps keeps 720p detail. */
        const val BIT_RATE = 6_000_000
        const val KEY_FRAME_INTERVAL_SEC = 5
        /** All-keyframe stream: ~330 kbit per 720p frame at 30 fps. */
        const val INTRA_BIT_RATE = 10_000_000
    }
}
