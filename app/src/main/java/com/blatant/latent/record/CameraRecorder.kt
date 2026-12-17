package com.blatant.latent.record

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.MeteringRectangle
import android.graphics.ImageFormat
import android.graphics.YuvImage
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.SystemClock
import android.view.Surface
import android.util.Log
import android.util.Size
import androidx.camera.camera2.interop.applyCamera2InteropAsync
import androidx.camera.camera2.interop.cameraCharacteristics
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.ZoomState
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.Observer
import com.blatant.latent.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max

/** What a finished recording left on disk. Either may be missing. */
data class RecordedMedia(val videoPath: String?, val thumbnailPath: String?)

/**
 * Rotation to apply to analysis frames before encoding. The start pose adds to
 * the back lens's sensor rotation, while the front lens rotates the opposite
 * way (and is mirrored after rotation in [CameraRecorder.transformYuv]).
 */
internal fun encodeRotationDegrees(
    front: Boolean,
    rotationDegrees: Int,
    sessionStartOrientation: Int,
): Int {
    val rotation = ((rotationDegrees % 360) + 360) % 360
    val start = ((sessionStartOrientation % 360) + 360) % 360
    return if (front) (rotation - start + 360) % 360 else (rotation + start) % 360
}

/** The lens's supported zoom range and where we currently are. */
data class ZoomInfo(
    val ratio: Float = 1f,
    val minRatio: Float = 1f,
    val maxRatio: Float = 1f,
) {
    /** Nearest zoom this lens can actually do. */
    fun clamp(value: Float): Float = value.coerceIn(minRatio, maxRatio)
}

/**
 * The focus camera. One process-wide owner of CameraX, so the camera can
 * outlive the record screen: when you lock the phone mid-session the screen
 * goes away but the session keeps its eyes open.
 *
 * The camera is open while either is true:
 *  - the record screen is showing a preview ([attachPreview]), or
 *  - a session with the camera on is actually running.
 * Leave the app and the session pauses, so the camera closes too.
 *
 * Frames for the timelapse come from an [ImageAnalysis] stream that we sample
 * on an adaptive interval ([TimelapsePacing]) and feed to [TimelapseEncoder].
 */
object CameraRecorder {

    private const val TAG = "CameraRecorder"


    /** Face metering only needs to follow at a few Hz; avoid reconfiguring the stream every frame. */
    private const val FACE_METERING_INTERVAL_MS = 1_200L

    /**
     * Temporal averaging: up to this many YUV frames from each save window are
     * averaged into one timelapse frame. sqrt(N) less sensor/ISO noise, cheap
     * enough to stay on the analysis thread.
     */
    private const val MAX_AVERAGE_FRAMES = 12

    private lateinit var appContext: Context
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "latent-timelapse") }
    private val encoderDispatcher = executor.asCoroutineDispatcher()

    private val owner = object : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }

    private var provider: ProcessCameraProvider? = null
    private var bound = false
    private var boundFront: Boolean? = null
    private var analyzerSet = false
    private var previewSurface: Preview.SurfaceProvider? = null
    private var camera: Camera? = null
    private var zoomObserved: Camera? = null

    /**
     * Bumped whenever the camera is bound or unbound, so a face-detection
     * callback from a previous camera/lens can never update the new one.
     */
    @Volatile private var cameraGeneration = 0
    @Volatile private var lastMeteringRect: Rect? = null
    @Volatile private var lastMeteringUpdateAtMs = 0L

    private val _front = MutableStateFlow(true)
    /** true for the selfie lens, the default: Latent films you working. */
    val front: StateFlow<Boolean> = _front.asStateFlow()

    private val _zoom = MutableStateFlow(ZoomInfo())
    /** Current zoom ratio and the range this lens supports. */
    val zoom: StateFlow<ZoomInfo> = _zoom.asStateFlow()

    private val zoomObserver = Observer<ZoomState> { zs ->
        if (zs == null) return@Observer
        val min = zs.minZoomRatio
        val max = zs.maxZoomRatio
        val prev = _zoom.value
        val clamped = prev.ratio.coerceIn(min, max)
        if (prev.minRatio != min || prev.maxRatio != max || prev.ratio != clamped) {
            _zoom.value = ZoomInfo(clamped, min, max)
            if (clamped != prev.ratio) {
                camera?.cameraControl?.let { ctrl ->
                    runCatching { ctrl.setZoomRatio(clamped) }
                }
            }
        }
    }

    private val preview = Preview.Builder()
        .setResolutionSelector(
            ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                // 720p is plenty for a phone-sized preview and roughly halves the
                // GPU buffer traffic that used to stall the compositor on entry.
                // The timelapse's own 1280x720 frames set the real ceiling anyway.
                .setResolutionStrategy(
                    ResolutionStrategy(
                        Size(1280, 720),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                    )
                )
                .build()
        )
        // Preview stabilization crops the 1.0x frame and softens detail; keep the native view.
        .setPreviewStabilizationEnabled(false)
        .build()

    // YUV straight through, like native's AVCaptureVideoDataOutput: the
    // analysis stream stays YUV 4:2:0 and reaches the encoder's YUV planes
    // without ever being converted to RGB, which avoids washed-out colours.
    //
    // Optional future step (off): an "HDR+ stills" switch could bind an
    // ImageCapture use case and take a still every sample interval. Left out
    // for now: JPEG stills would have to be decoded back to YUV, double the
    // stream's heat/battery cost, and needs a long Pixel battery test.
    private val analysis = ImageAnalysis.Builder()
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
        .setResolutionSelector(
            ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(
                    ResolutionStrategy(
                        Size(1280, 720),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                    )
                )
                .build()
        )
        .build()

    // ---- encoder thread state (touched only on [executor]) ----
    /** Locked at session start: 0/90/180/270 physical orientation for clip video. */
    private var sessionStartOrientation = 0
    private var sessionLandscape = false
    private var encoder: TimelapseEncoder? = null
    private var encoderFile: File? = null
    private var encoderSessionId: String? = null
    private val segments = TimelapseSegments { File(appContext.filesDir, "sessions") }
    private var lastFrameAtMs = 0L
    // Last kept frame as NV21 for the session thumbnail, plus one reusable
    // scratch buffer for the YUV rotation/mirror/crop transform.
    private var lastFrameYuv: ByteArray? = null
    private var lastFrameWidth = 0
    private var lastFrameHeight = 0
    private var yuvScratch: ByteArray? = null
    // Separate output buffer for the averaged frame, so an averaged frame can
    // never share memory with the per-frame transform scratch above.
    private var avgOut: ByteArray? = null
    @Volatile private var speed = 1f
    /** Adaptive pacing for the tracked session (#213); persisted in a sidecar. */
    private var pace = TimelapsePacing.State()
    /** Frames in this session's finished stretches; the open encoder adds its own. */
    private var committedFrames = 0
    @Volatile private var mirrorFrames = true

    /** Device display rotation in degrees (0/90/180/270) supplied by the UI. */
    /** Orientation locked for the current session's encoder segments. */

    // Temporal averaging accumulator (touched only on [executor]).
    private var avgSum: IntArray? = null
    private var avgCount = 0
    private var avgWidth = 0
    private var avgHeight = 0

    private var initialized = false

    /** Idempotent. Call with any context; we keep the application one. */
    fun init(context: Context) {
        if (initialized) return
        initialized = true
        appContext = context.applicationContext
        owner.registry.currentState = Lifecycle.State.CREATED

        main.launch {
            // higher speed = fewer frames per real second = a faster timelapse
            Prefs.speed.collect { s -> speed = s }
        }
        main.launch {
            SessionManager.state
                .map { it?.capturing == true }
                .distinctUntilChanged()
                .collect { refresh() }
        }

        val future = ProcessCameraProvider.getInstance(appContext)
        future.addListener({
            provider = runCatching { future.get() }
                .onFailure { Log.w(TAG, "camera provider unavailable", it) }
                .getOrNull()
            refresh()
        }, ContextCompat.getMainExecutor(appContext))
    }

    fun hasPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    /** The record screen is visible; show the camera in [surface]. Main thread. */
    fun attachPreview(surface: Preview.SurfaceProvider) {
        previewSurface = surface
        preview.surfaceProvider = surface
        refresh()
    }

    /** The record screen went away (or the phone locked). Main thread. */
    fun detachPreview(surface: Preview.SurfaceProvider) {
        if (previewSurface !== surface) return
        previewSurface = null
        preview.surfaceProvider = null
        refresh()
    }

    /** Front to back and back again. Main thread. */
    fun flipLens() {
        _front.value = !_front.value
        refresh()
    }

    /**
     * Picks a user zoom stop (1×, 2×, 5×), anchored to the lens's widest
     * available ratio (minZoomRatio) so 1.0× always shows the full field of
     * view. Some Pixel camera HALs crop their 16:9 stream and expose a
     * non-unit minZoomRatio; anchoring here keeps 1.0× as wide as native.
     * Main thread.
     */
    fun setZoom(requested: Float) {
        val zs = camera?.cameraInfo?.zoomState?.value
        val min = zs?.minZoomRatio ?: _zoom.value.minRatio
        val max = zs?.maxZoomRatio ?: _zoom.value.maxRatio
        val base = min.coerceAtLeast(0.01f)
        val ratio = (base * requested.coerceAtLeast(0.1f)).coerceIn(min, max)
        _zoom.value = ZoomInfo(ratio, min, max)
        camera?.cameraControl?.let { ctrl ->
            runCatching { ctrl.setZoomRatio(ratio) }
        }
    }

    /** Back to 1.0× (the lens's widest supported ratio). Main thread. */
    private fun resetZoom() {
        setZoom(1f)
    }

    /** Re-checks camera permission after the system dialog. Main thread. */
    fun onPermissionChanged() = refresh()

    /** Opens a fresh timelapse file for [sessionId]. Frames flow while the session runs. */
    fun beginSession(sessionId: String, resetZoom: Boolean = true) {
        val file = sessionFile(sessionId, "mp4")
        executor.execute {
            val open = encoder
            if (open != null && encoderSessionId == sessionId) {
                // A plain pause (pause button, leaving the app) stops frames but
                // leaves this session's encoder open. Resuming must keep that
                // footage: close it as a finished segment. Abandoning it here
                // used to delete the clip recorded so far and restart the final
                // file, so a long session saved only its last stretch.
                closeCurrentSegment(sessionId)
            } else {
                open?.abandon()
                encoder = null
                encoderFile = null
            }
            val newlyTracked = segments.trackedSessionId != sessionId
            if (newlyTracked) {
                // A merge a killed process left half done is finished or
                // rolled back before the files on disk are counted.
                TimelapsePacing.recover(sessionsDir(), sessionId, segments.finalFile(sessionId))
                pace = TimelapsePacing.load(sessionsDir(), sessionId)
                // Locked once per session from how the phone was held at start,
                // including pause/resume, appended segments and process-death
                // restore (the session's persisted field supplies it again).
                sessionStartOrientation = SessionManager.state.value?.startOrientationDegrees ?: 0
                sessionLandscape = sessionStartOrientation == 90 || sessionStartOrientation == 270
            }
            // The first stretch owns the final path; later ones (and anything a
            // previous process left on disk) record into parts merged on end.
            val target = segments.nextTarget(sessionId)
            // Pacing continues where the session left off: pause/resume and a
            // restore after process death both recount what is on disk.
            committedFrames = segments.pending().sumOf { countSamples(it) }
            // Clip orientation follows the start pose only: started sideways
            // -> landscape 1280x720 that plays upright; started upright ->
            // portrait 720x1280. The on-screen preview still never changes.
            val w = if (sessionLandscape) 1280 else 720
            val h = if (sessionLandscape) 720 else 1280
            encoder = TimelapseEncoder(target, width = w, height = h)
            encoderFile = target
            encoderSessionId = sessionId
            lastFrameAtMs = 0L // first frame right away, so even short sessions get a picture
            resetAverage()
            clearLastFrame()
        }
        main.launch {
            if (resetZoom) this@CameraRecorder.resetZoom()
            refresh()
        }
    }

    /**
     * Camera turned off mid-session: close the current segment and stop feeding
     * the encoder, while the clock keeps running in [SessionManager].
     */
    fun pauseSession(sessionId: String) {
        executor.execute { closeCurrentSegment(sessionId) }
        main.launch { refresh() }
    }

    /**
     * Suspending variant used when opening the resume window: closes the current
     * segment, flushes the averaged tail, and hands back the clip on disk (if
     * any) so the window can persist the unfinished clip info.
     */
    suspend fun pauseSessionAndClip(sessionId: String): String? = withContext(encoderDispatcher) {
        closeCurrentSegment(sessionId)
        mergeSoFar(sessionId)
        clipFor(sessionId)?.absolutePath
    }.also { main.launch { refresh() } }

    /**
     * Runs on the encoder thread. After a resume the new footage lives in part
     * files that used to be stitched only on end, so a second pause played the
     * first stretch alone. Stitch everything so far into the final file now:
     * every pause, review and edit sees the whole timelapse, and the next
     * stretch appends after it as a fresh part.
     */
    private fun mergeSoFar(sessionId: String) {
        if (!segments.needsMerge(sessionId)) return
        mergeInto(sessionId, segments.pending(), thin = false)
    }

    /**
     * Runs on the encoder thread. Stitches [parts] into the final file (keeping
     * every other frame when [thin]) through the crash-safe journal in
     * [TimelapsePacing]. Returns the new clip's frame count, or -1 when nothing
     * changed on disk (the parts are then still intact and tracked).
     */
    private fun mergeInto(sessionId: String, parts: List<File>, thin: Boolean): Int {
        val dir = sessionsDir()
        val final = segments.finalFile(sessionId)
        val tmp = TimelapsePacing.mergeTmp(dir, sessionId)
        val count = remuxTo(parts, tmp, thin)
        if (count <= 0) {
            tmp.delete()
            return -1
        }
        val replaced = parts.filter { it != final }
        TimelapsePacing.beginCommit(dir, sessionId, replaced)
        if (!TimelapsePacing.commitTmp(tmp, final)) {
            TimelapsePacing.journalFile(dir, sessionId).delete()
            tmp.delete()
            return -1
        }
        segments.collapsed(sessionId, parts)
        TimelapsePacing.endCommit(dir, sessionId, replaced)
        return count
    }

    /**
     * Runs on the encoder thread, right after a frame went into the encoder.
     * When the clip reaches [TimelapsePacing.MAX_FRAMES], closes the current
     * stretch, rewrites everything so far with every other frame dropped,
     * doubles the capture interval and opens a fresh stretch. Footage only
     * leaves disk once the thinned clip is safely in place.
     */
    private fun maybeThin() {
        val id = encoderSessionId ?: return
        val enc = encoder ?: return
        val total = committedFrames + enc.framesWritten.toInt()
        if (!TimelapsePacing.shouldThin(total, pace)) return
        val file = encoderFile ?: return
        encoder = null
        encoderFile = null
        segments.closed(id, file, enc.finish())
        val parts = segments.pending()
        val kept = mergeInto(id, parts, thin = true)
        committedFrames = if (kept > 0) kept else segments.pending().sumOf { countSamples(it) }
        pace = TimelapsePacing.afterThin(pace, committedFrames)
        runCatching { TimelapsePacing.save(sessionsDir(), id, pace) }
            .onFailure { Log.w(TAG, "pacing save failed", it) }
        Log.i(TAG, "timelapse thinned $total -> $committedFrames frames, level ${pace.level}")
        val target = segments.nextTarget(id)
        encoder = TimelapseEncoder(target, width = enc.width, height = enc.height)
        encoderFile = target
    }

    /** Runs on the encoder thread. Closes the current segment without discarding it. */
    private fun closeCurrentSegment(sessionId: String) {
        if (encoderSessionId != sessionId) return
        val enc = encoder ?: return
        val file = encoderFile ?: sessionFile(sessionId, "mp4")
        flushAverageToEncoder(enc, enc.width, enc.height)
        resetAverage()
        encoder = null
        encoderFile = null
        segments.closed(sessionId, file, enc.finish())
    }

    /**
     * Closes the timelapse and writes the thumbnail. Suspends while the
     * encoder flushes; safe to call even if the camera never opened.
     */
    suspend fun endSession(sessionId: String): RecordedMedia = withContext(encoderDispatcher) {
        val final = sessionFile(sessionId, "mp4")
        val ours = encoderSessionId == sessionId || segments.trackedSessionId == sessionId
        if (!ours) TimelapsePacing.recover(sessionsDir(), sessionId, final)
        if (ours) {
            encoder?.let { enc ->
                val file = encoderFile ?: final
                flushAverageToEncoder(enc, enc.width, enc.height)
                resetAverage()
                encoder = null
                encoderFile = null
                segments.closed(sessionId, file, enc.finish())
            }
            encoder = null
            encoderFile = null
            encoderSessionId = null
        }
        resetAverage()
        val parts = if (ours) segments.drain() else emptyList()
        var videoPath: String? = null
        if (parts.isNotEmpty()) {
            if (parts.size == 1 && parts[0].absolutePath == final.absolutePath) {
                videoPath = final.absolutePath.takeIf { final.exists() && final.length() > 0 }
            } else {
                val merged = concatMp4(parts, final)
                videoPath = when {
                    merged && final.exists() && final.length() > 0 -> final.absolutePath
                    final.exists() && final.length() > 0 -> final.absolutePath
                    else -> parts.lastOrNull { it.exists() && it.length() > 0 }?.absolutePath
                }
                parts.filter { it.absolutePath != final.absolutePath }.forEach { it.delete() }
            }
        }
        TimelapsePacing.clear(sessionsDir(), sessionId)
        if (ours) {
            pace = TimelapsePacing.State()
            committedFrames = 0
        }
        val thumb = lastFrameYuv?.let { frame ->
            val w = lastFrameWidth
            val h = lastFrameHeight
            runCatching {
                val file = sessionFile(sessionId, "jpg")
                val yuvImage = YuvImage(frame, ImageFormat.NV21, w, h, null)
                file.outputStream().use { out ->
                    if (!yuvImage.compressToJpeg(Rect(0, 0, w, h), 85, out)) {
                        error("jpeg encode failed")
                    }
                }
                file.absolutePath.takeIf { file.length() > 0 }
            }.getOrNull()
        }
        clearLastFrame()
        RecordedMedia(videoPath, thumb)
    }.also { withContext(Dispatchers.Main) { refresh() } }

    /** Throws the recording away, files and all. */
    fun abandonSession() {
        executor.execute {
            encoder?.abandon()
            encoder = null
            encoderFile = null
            val id = encoderSessionId ?: segments.trackedSessionId
            segments.drain().forEach { it.delete() }
            id?.let {
                sessionFile(it, "jpg").delete()
                sessionFile(it, "mp4").delete()
                TimelapsePacing.clear(sessionsDir(), it)
            }
            pace = TimelapsePacing.State()
            committedFrames = 0
            encoderSessionId = null
            resetAverage()
            clearLastFrame()
        }
        main.launch { refresh() }
    }

    private fun clearLastFrame() {
        lastFrameYuv = null
        lastFrameWidth = 0
        lastFrameHeight = 0
    }

    private fun sessionFile(id: String, ext: String) =
        File(sessionsDir(), "$id.$ext")

    private fun sessionsDir() = File(appContext.filesDir, "sessions")

    /**
     * Stitches the segments recorded around a mid-session camera-off pause into
     * [out] (via a tmp file, so [out] is never half written). Runs on the
     * encoder thread.
     */
    private fun concatMp4(parts: List<File>, out: File): Boolean {
        val tmp = File(out.parentFile, out.name + ".merge")
        return try {
            remuxTo(parts, tmp, thin = false) > 0 && TimelapsePacing.commitTmp(tmp, out)
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    /**
     * Writes [parts] back to back into [tmp] without re-encoding and returns
     * how many frames it holds (-1 on failure, tmp removed). Plain merges reuse
     * the sample timestamps with a frame-sized gap between segments; a [thin]
     * pass keeps the samples [TimelapsePacing.thinPlan] picks and lays them
     * out on an even 30 fps grid. Runs on the encoder thread.
     */
    private fun remuxTo(parts: List<File>, tmp: File, thin: Boolean): Int {
        if (tmp.exists()) tmp.delete()
        val extractors = mutableListOf<MediaExtractor>()
        val sources = mutableListOf<File>()
        var muxer: MediaMuxer? = null
        var started = false
        var ok = false
        return try {
            var format: MediaFormat? = null
            for (part in parts) {
                if (!part.exists() || part.length() == 0L) continue
                val ex = MediaExtractor()
                runCatching { ex.setDataSource(part.absolutePath) }.onFailure {
                    ex.release(); continue
                }
                val track = videoTrack(ex)
                if (track == null) {
                    ex.release()
                    continue
                }
                ex.selectTrack(track)
                if (format == null) format = ex.getTrackFormat(track)
                extractors.add(ex)
                sources.add(part)
            }
            val videoFormat = format ?: return -1
            val plan: List<BooleanArray>? = if (thin) {
                TimelapsePacing.thinPlan(sources.map { syncFlags(it) ?: BooleanArray(0) })
            } else null
            val m = MediaMuxer(tmp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = m
            val outTrack = m.addTrack(videoFormat)
            m.start()
            started = true
            val buffer = ByteBuffer.allocate(4 * 1024 * 1024)
            val info = MediaCodec.BufferInfo()
            var offsetUs = 0L
            var written = 0L
            extractors.forEachIndexed { fi, ex ->
                val keep = plan?.getOrNull(fi)
                var maxPts = -1L
                var si = 0
                while (true) {
                    val size = ex.readSampleData(buffer, 0)
                    if (size < 0) break
                    val pts = ex.sampleTime.coerceAtLeast(0L)
                    // A sample the plan did not see (count mismatch) is kept.
                    val take = keep == null || si >= keep.size || keep[si]
                    if (take) {
                        info.offset = 0
                        info.size = size
                        info.presentationTimeUs =
                            if (thin) TimelapsePacing.ptsUs(written) else offsetUs + pts
                        info.flags = if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                            MediaCodec.BUFFER_FLAG_KEY_FRAME
                        } else 0
                        m.writeSampleData(outTrack, buffer, info)
                        written++
                    }
                    if (pts > maxPts) maxPts = pts
                    si++
                    ex.advance()
                }
                if (maxPts >= 0) offsetUs += maxPts + 33_333L // one 30fps frame
            }
            m.stop()
            started = false
            m.release()
            muxer = null
            ok = written > 0
            if (ok) written.toInt() else -1
        } catch (t: Throwable) {
            Log.w(TAG, "timelapse merge failed", t)
            -1
        } finally {
            if (started) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            extractors.forEach { runCatching { it.release() } }
            if (!ok && tmp.exists()) tmp.delete()
        }
    }

    private fun videoTrack(ex: MediaExtractor): Int? = (0 until ex.trackCount).firstOrNull { i ->
        ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
    }

    /** Keyframe flag of every video sample in [file], or null when unreadable. */
    private fun syncFlags(file: File): BooleanArray? {
        if (!file.exists() || file.length() == 0L) return null
        val ex = MediaExtractor()
        return try {
            ex.setDataSource(file.absolutePath)
            val track = videoTrack(ex) ?: return null
            ex.selectTrack(track)
            val flags = ArrayList<Boolean>()
            while (ex.sampleTime >= 0) {
                flags.add(ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0)
                if (!ex.advance()) break
            }
            flags.toBooleanArray()
        } catch (t: Throwable) {
            Log.w(TAG, "timelapse sample scan failed", t)
            null
        } finally {
            runCatching { ex.release() }
        }
    }

    private fun countSamples(file: File): Int = syncFlags(file)?.size ?: 0

    /** The clip a session id maps to, whether or not this process recorded it. */
    fun clipFor(sessionId: String): File? =
        sessionFile(sessionId, "mp4").takeIf { it.exists() && it.length() > 0 }

    /**
     * Opens, rebinds or closes the camera to match what is wanted right now.
     * Always on the main thread: LifecycleRegistry and CameraX insist.
     */
    private fun refresh() {
        val p = provider ?: return
        val capturing = SessionManager.state.value?.capturing == true
        val wanted = (previewSurface != null || capturing) && hasPermission(appContext)

        if (!wanted) {
            if (bound) {
                cameraGeneration++
                lastMeteringRect = null
                lastMeteringUpdateAtMs = 0L
                zoomObserved?.cameraInfo?.zoomState?.removeObserver(zoomObserver)
                zoomObserved = null
                camera = null
                p.unbindAll()
                bound = false
                boundFront = null
                analyzerSet = false
            }
            owner.registry.currentState = Lifecycle.State.CREATED
            return
        }

        val wantFront = resolveLens(p, _front.value)
        if (!bound || boundFront != wantFront) {
            cameraGeneration++
            lastMeteringRect = null
            lastMeteringUpdateAtMs = 0L
            zoomObserved?.cameraInfo?.zoomState?.removeObserver(zoomObserver)
            zoomObserved = null
            camera = null
            p.unbindAll()
            analyzerSet = false
            val selector = if (wantFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            owner.registry.currentState = Lifecycle.State.RESUMED
            val newCamera = runCatching {
                p.bindToLifecycle(owner, selector, preview, analysis)
            }.onFailure { Log.w(TAG, "bind failed", it) }.getOrNull()
            bound = newCamera != null
            boundFront = if (bound) wantFront else null
            mirrorFrames = wantFront
            camera = newCamera
            if (newCamera != null) {
                newCamera.cameraInfo.zoomState.observe(owner, zoomObserver)
                zoomObserved = newCamera
                newCamera.cameraInfo.zoomState.value?.let { zs ->
                    val min = zs.minZoomRatio
                    val max = zs.maxZoomRatio
                    val prev = _zoom.value
                    val prevLabel = if (prev.minRatio > 0.01f) prev.ratio / prev.minRatio else 1f
                    val ratio = (min * prevLabel.coerceAtLeast(1f)).coerceIn(min, max)
                    _zoom.value = ZoomInfo(ratio, min, max)
                }
                val info = _zoom.value
                runCatching { newCamera.cameraControl.setZoomRatio(info.clamp(info.ratio)) }
                applyCameraTuning(newCamera, wantFront)
            }
        }

        // only pay for frame conversion while a session is actually recording
        if (capturing && !analyzerSet) {
            analysis.setAnalyzer(executor, ::onFrame)
            analyzerSet = true
        } else if (!capturing && analyzerSet) {
            analysis.clearAnalyzer()
            analyzerSet = false
        }
    }

    /** Falls back to whatever lens exists (tablets without a back camera, etc.). */
    private fun resolveLens(p: ProcessCameraProvider, front: Boolean): Boolean {
        val wanted = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        val ok = runCatching { p.hasCamera(wanted) }.getOrDefault(false)
        return if (ok) front else !front
    }

    /**
     * Tunes the repeating frame stream through Camera2Interop. Every option is
     * checked against the lens's characteristics first, because unsupported
     * capture-request keys can fail the whole camera session; failures are
     * logged and simply leave CameraX's defaults in place.
     */
    @Suppress("DEPRECATION")
    private fun applyCameraTuning(target: Camera, front: Boolean) {
        val info = target.cameraInfo
        val lowLightSupported = runCatching {
            val pm = appContext.packageManager
            val hasCameraFeature = pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
            hasCameraFeature && info.isLowLightBoostSupported()
        }.getOrDefault(false)
        if (lowLightSupported) {
            runCatching {
                val boost = target.cameraControl.enableLowLightBoostAsync(true)
                boost.addListener({
                    runCatching { boost.get() }.onFailure { Log.w(TAG, "low light boost failed", it) }
                }, ContextCompat.getMainExecutor(appContext))
            }.onFailure { Log.w(TAG, "low light boost unavailable", it) }
        }

        val ch = runCatching { info.cameraCharacteristics }.getOrNull() ?: return
        val activeArray = runCatching {
            ch.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        }.getOrNull()
        val centralAe = activeArray?.let { centralMeteringRect(it) }

        val faceDetectMode = if (front) runCatching {
            val maxFaces = ch.get(CameraCharacteristics.STATISTICS_INFO_MAX_FACE_COUNT) ?: 0
            val modes = ch.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES) ?: intArrayOf()
            when {
                maxFaces <= 0 -> null
                modes.contains(CaptureRequest.STATISTICS_FACE_DETECT_MODE_SIMPLE) ->
                    CaptureRequest.STATISTICS_FACE_DETECT_MODE_SIMPLE
                modes.contains(CaptureRequest.STATISTICS_FACE_DETECT_MODE_FULL) ->
                    CaptureRequest.STATISTICS_FACE_DETECT_MODE_FULL
                else -> null
            }
        }.getOrNull() else null

        if (front) {
            lastMeteringRect = centralAe?.rect
            lastMeteringUpdateAtMs = 0L
        }
        val generation = cameraGeneration
        val faceCallback: CameraCaptureSession.CaptureCallback? = if (front && activeArray != null && faceDetectMode != null) {
            val active = activeArray
            object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(
                    session: CameraCaptureSession,
                    request: CaptureRequest,
                    result: TotalCaptureResult,
                ) {
                    if (generation != cameraGeneration || camera !== target) return
                    val faces = runCatching { result.get(CaptureResult.STATISTICS_FACES) }.getOrNull()
                    val face = faces
                        ?.mapNotNull { f -> runCatching { f.bounds }.getOrNull() }
                        ?.filter { it.width() > 0 && it.height() > 0 }
                        ?.maxByOrNull { it.width().toLong() * it.height().toLong() }
                    val region = if (face != null) faceMeteringRect(face, active) else centralMeteringRect(active)
                    region ?: return
                    maybeApplyFaceMetering(target, generation, region, active)
                }
            }
        } else {
            null
        }

        val fpsRange = runCatching {
            val ranges = ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) ?: emptyArray()
            // Keep the live preview smooth: prefer [30,30] (then [15,30])
            // rather than pinning the session to [15,15], which made the
            // viewfinder visibly choppy. Low-light noise is still handled by
            // the temporal frame averaging; [15,15] is only a last resort.
            ranges.firstOrNull { it.lower == 30 && it.upper == 30 }
                ?: ranges.firstOrNull { it.lower == 15 && it.upper == 30 }
                ?: ranges.firstOrNull { it.lower == 15 && it.upper == 15 }
                ?: ranges.filter { it.upper <= 30 && it.lower <= 15 }
                    .maxByOrNull { it.upper * 100 + it.lower }
        }.getOrNull()

        val afMode = if (front) runCatching {
            val modes = ch.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf()
            when {
                modes.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO) ->
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                modes.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) ->
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                else -> null
            }
        }.getOrNull() else null

        // Scene mode FACE_PRIORITY overrides AE/AF/AWB modes, so only use it as a
        // fallback when hardware face statistics aren't available and Low Light
        // Boost doesn't need CameraX's own AE mode.
        val sceneFacePriority = front && faceCallback == null && !lowLightSupported &&
            supports(
                ch,
                CameraCharacteristics.CONTROL_AVAILABLE_SCENE_MODES,
                CaptureRequest.CONTROL_SCENE_MODE_FACE_PRIORITY,
            )

        runCatching {
            val future = target.cameraControl.applyCamera2InteropAsync {
                // Recording-quality processing on the frame stream: sharpening, noise
                // reduction, chromatic aberration correction and tone mapping.
                if (supports(ch, CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES, CaptureRequest.EDGE_MODE_HIGH_QUALITY)) {
                    setCaptureRequestOption(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_HIGH_QUALITY)
                }
                if (supports(
                        ch,
                        CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES,
                        CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY,
                    )
                ) {
                    setCaptureRequestOption(
                        CaptureRequest.NOISE_REDUCTION_MODE,
                        CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY,
                    )
                }
                if (supports(
                        ch,
                        CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES,
                        CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY,
                    )
                ) {
                    setCaptureRequestOption(
                        CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE,
                        CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY,
                    )
                }
                if (supports(ch, CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES, CaptureRequest.TONEMAP_MODE_HIGH_QUALITY)) {
                    setCaptureRequestOption(CaptureRequest.TONEMAP_MODE, CaptureRequest.TONEMAP_MODE_HIGH_QUALITY)
                }
                // Video stabilization crops the 1.0x view and rescales frames,
                // costing sharpness; both front and back lenses keep it off.
                if (supports(
                        ch,
                        CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES,
                        CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF,
                    )
                ) {
                    setCaptureRequestOption(
                        CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                        CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF,
                    )
                }
                if (supports(
                        ch,
                        CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION,
                        CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_OFF,
                    )
                ) {
                    setCaptureRequestOption(
                        CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                        CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_OFF,
                    )
                }
                // AE target range 15-30 fps (when the lens supports it) lets exposures run
                // longer in dim light instead of pinning the sensor at 30 fps.
                fpsRange?.let { setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }

                if (front) {
                    afMode?.let { setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, it) }
                    if (supports(ch, CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES, CaptureRequest.CONTROL_AWB_MODE_AUTO)) {
                        setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
                    }
                    // Low Light Boost via Camera2Interop: only when the lens advertises
                    // support and the AE mode exists in its available modes. runCatching
                    // around the interop call keeps unsupported HALs from crashing.
                    if (lowLightSupported && supports(
                            ch,
                            CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES,
                            CaptureRequest.CONTROL_AE_MODE_ON_LOW_LIGHT_BOOST_BRIGHTNESS_PRIORITY,
                        )
                    ) {
                        runCatching {
                            setCaptureRequestOption(
                                CaptureRequest.CONTROL_AE_MODE,
                                CaptureRequest.CONTROL_AE_MODE_ON_LOW_LIGHT_BOOST_BRIGHTNESS_PRIORITY,
                            )
                        }.onFailure { Log.w(TAG, "low light boost option failed", it) }
                    }
                    // When Low Light Boost is available, let CameraX drive the AE mode:
                    // enabling boost switches it to ON_LOW_LIGHT_BOOST_BRIGHTNESS_PRIORITY.
                    if (!lowLightSupported &&
                        supports(ch, CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES, CaptureRequest.CONTROL_AE_MODE_ON)
                    ) {
                        setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                    }
                    if (sceneFacePriority) {
                        setCaptureRequestOption(
                            CaptureRequest.CONTROL_SCENE_MODE,
                            CaptureRequest.CONTROL_SCENE_MODE_FACE_PRIORITY,
                        )
                    }
                    // Continuous AE metering over the central 90% of the frame until face
                    // statistics move the metering region onto the face.
                    centralAe?.let { setCaptureRequestOption(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(it)) }
                    if (faceDetectMode != null) {
                        setCaptureRequestOption(CaptureRequest.STATISTICS_FACE_DETECT_MODE, faceDetectMode)
                    }
                    if (faceCallback != null) {
                        setRepeatingCaptureCallback(executor, faceCallback)
                    }
                }
            }
            future.addListener({
                runCatching { future.get() }.onFailure { Log.w(TAG, "camera2 tuning failed", it) }
            }, ContextCompat.getMainExecutor(appContext))
        }.onFailure { Log.w(TAG, "camera2 tuning unavailable", it) }
    }

    private fun supports(
        ch: CameraCharacteristics,
        key: CameraCharacteristics.Key<IntArray>,
        mode: Int,
    ): Boolean = runCatching { ch.get(key)?.contains(mode) == true }.getOrDefault(false)

    /** Metering rectangle covering the central 90% of the active sensor array. */
    private fun centralMeteringRect(active: Rect): MeteringRectangle? {
        if (active.width() <= 0 || active.height() <= 0) return null
        val insetX = (active.width() * 0.05f).toInt()
        val insetY = (active.height() * 0.05f).toInt()
        val left = active.left + insetX
        val top = active.top + insetY
        val right = (active.right - insetX).coerceAtLeast(left + 1)
        val bottom = (active.bottom - insetY).coerceAtLeast(top + 1)
        return runCatching {
            MeteringRectangle(Rect(left, top, right, bottom), MeteringRectangle.METERING_WEIGHT_MAX)
        }.getOrNull()
    }

    /** A padded metering rectangle around a detected face, clamped to the active array. */
    private fun faceMeteringRect(face: Rect, active: Rect): MeteringRectangle? {
        if (active.width() <= 0 || active.height() <= 0) return null
        if (face.width() <= 0 || face.height() <= 0) return null
        val padX = max(face.width() * 0.15f, active.width() * 0.05f).toInt()
        val padY = max(face.height() * 0.15f, active.height() * 0.05f).toInt()
        val left = (face.left - padX).coerceIn(active.left, active.right - 1)
        val top = (face.top - padY).coerceIn(active.top, active.bottom - 1)
        val right = (face.right + padX).coerceIn(left + 1, active.right)
        val bottom = (face.bottom + padY).coerceIn(top + 1, active.bottom)
        return runCatching {
            MeteringRectangle(Rect(left, top, right, bottom), MeteringRectangle.METERING_WEIGHT_MAX)
        }.getOrNull()
    }

    private fun meteringMoved(prev: Rect, next: Rect, active: Rect): Boolean {
        // A wider deadband: exposure regions should follow a person across the
        // frame, not chase a few pixels of face-box jitter (that pumped AE).
        val thresholdX = active.width() * 0.08f
        val thresholdY = active.height() * 0.08f
        return abs(prev.centerX() - next.centerX()) > thresholdX ||
            abs(prev.centerY() - next.centerY()) > thresholdY ||
            abs(prev.width() - next.width()) > active.width() * 0.1f ||
            abs(prev.height() - next.height()) > active.height() * 0.1f
    }

    /** Runs on [executor]'s capture callback; rate-limits region updates. */
    private fun maybeApplyFaceMetering(
        target: Camera,
        generation: Int,
        region: MeteringRectangle,
        active: Rect,
    ) {
        val now = SystemClock.elapsedRealtime()
        val prev = lastMeteringRect
        if (prev != null) {
            if (!meteringMoved(prev, region.rect, active)) return
            if (now - lastMeteringUpdateAtMs < FACE_METERING_INTERVAL_MS) return
        }
        lastMeteringUpdateAtMs = now
        lastMeteringRect = region.rect
        main.launch { applyFaceMetering(target, generation, region) }
    }

    private fun applyFaceMetering(target: Camera, generation: Int, region: MeteringRectangle) {
        if (generation != cameraGeneration || camera !== target) return
        runCatching {
            val future = target.cameraControl.applyCamera2InteropAsync {
                // Exposure only. Writing CONTROL_AF_REGIONS from every face frame
                // made the front camera start a fresh AF scan each time the detected
                // face wobbled, which read as constant re-focusing on the Pixel.
                // Continuous-video AF keeps tracking the subject on its own, and the
                // lens only moves when the scene or the lens actually changes.
                setCaptureRequestOption(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(region))
            }
            future.addListener({
                runCatching { future.get() }.onFailure { Log.w(TAG, "face metering update failed", it) }
            }, ContextCompat.getMainExecutor(appContext))
        }.onFailure { Log.w(TAG, "face metering update failed", it) }
    }

    /**
     * Runs on [executor]. The analysis stream delivers 15-30 YUV frames per
     * second while the timelapse wants one every paced interval. Instead of
     * throwing frames away, up to [MAX_AVERAGE_FRAMES] frames from each save
     * window are buffered and averaged into one timelapse frame: simple
     * per-pixel mean in NV21 (Y, then VU), which cuts sensor/ISO noise by
     * roughly sqrt(N) without touching exposure or colour. The very first
     * frame of a session is still saved immediately so short sessions get a
     * picture. Sizes are checked defensively; a mismatch just resets the
     * accumulator.
     */
    private fun onFrame(proxy: ImageProxy) {
        val enc = encoder
        if (enc == null) {
            proxy.close()
            return
        }
        val now = SystemClock.elapsedRealtime()
        val w = enc.width
        val h = enc.height
        val size = w * h * 3 / 2
        val firstWindow = lastFrameAtMs == 0L
        val intervalMs = TimelapsePacing.intervalMs(pace.level, speed)
        val boundary = !firstWindow && now - lastFrameAtMs >= intervalMs
        if (boundary) {
            val hadAverage = avgCount > 0
            if (hadAverage) flushAverageToEncoder(enc, w, h)
            resetAverage()
            lastFrameAtMs = now
            if (!hadAverage) {
                // Sparse stream: save this frame directly, like the old path.
                val frame = readTransformedFrame(proxy, w, h, size) ?: return
                emitFrame(enc, frame, w, h)
                maybeThin()
                return
            }
            // May swap the encoder; this frame only starts the next average
            // window, which does not depend on the encoder instance.
            maybeThin()
        }
        if (firstWindow) {
            lastFrameAtMs = now
            val frame = readTransformedFrame(proxy, w, h, size) ?: return
            emitFrame(enc, frame, w, h)
            maybeThin()
            return
        }
        if (avgCount >= MAX_AVERAGE_FRAMES) {
            proxy.close()
            return
        }
        val frame = readTransformedFrame(proxy, w, h, size) ?: return
        accumulateAverage(frame, size, w, h)
    }

    /** Rotates/mirrors [proxy] into a scratch NV21 buffer and always closes it. */
    private fun readTransformedFrame(
        proxy: ImageProxy,
        w: Int,
        h: Int,
        size: Int,
    ): ByteArray? {
        val scratch = yuvScratch?.takeIf { it.size == size }
            ?: ByteArray(size).also { yuvScratch = it }
        return try {
            if (proxy.format != ImageFormat.YUV_420_888) {
                Log.w(TAG, "unexpected analysis format ${proxy.format}")
                null
            } else if (proxy.width <= 0 || proxy.height <= 0) {
                null
            } else {
                // Encode-path rotation only: combine the locked start pose with
                // the camera's own rotation so a sideways-started clip lands
                // upright at 1280x720. The front lens rotates the other way;
                // mirrorFrames also identifies the bound front lens. The preview
                // use case is untouched.
                val encodeRotation = encodeRotationDegrees(
                    front = mirrorFrames,
                    rotationDegrees = proxy.imageInfo.rotationDegrees,
                    sessionStartOrientation = sessionStartOrientation,
                )
                transformYuv(proxy, encodeRotation, mirrorFrames, w, h, scratch)
                scratch
            }
        } catch (t: Throwable) {
            Log.w(TAG, "frame grab failed", t)
            null
        } finally {
            runCatching { proxy.close() }
        }
    }

    private fun emitFrame(enc: TimelapseEncoder, frame: ByteArray, w: Int, h: Int) {
        runCatching { enc.addFrame(frame) }.onFailure { Log.w(TAG, "encode failed", it) }
        lastFrameYuv = frame.copyOf()
        lastFrameWidth = w
        lastFrameHeight = h
    }

    private fun accumulateAverage(frame: ByteArray, size: Int, w: Int, h: Int) {
        if (avgCount >= MAX_AVERAGE_FRAMES) return
        var sum = avgSum
        if (sum == null || sum.size != size || (avgCount > 0 && (avgWidth != w || avgHeight != h))) {
            sum = IntArray(size)
            avgSum = sum
            avgCount = 0
        }
        if (avgCount == 0) {
            sum.fill(0)
            avgWidth = w
            avgHeight = h
        }
        for (i in 0 until size) {
            sum[i] += frame[i].toInt() and 0xFF
        }
        avgCount++
    }

    /** Averages the buffered window and feeds it to [enc]. Caller resets after. */
    private fun flushAverageToEncoder(enc: TimelapseEncoder, w: Int, h: Int) {
        val count = avgCount
        val sum = avgSum
        if (count <= 0 || sum == null || avgWidth != w || avgHeight != h) return
        val size = w * h * 3 / 2
        if (sum.size < size) return
        val out = avgOut?.takeIf { it.size == size }
            ?: ByteArray(size).also { avgOut = it }
        for (i in 0 until size) {
            out[i] = ((sum[i] + count / 2) / count).toByte()
        }
        emitFrame(enc, out, w, h)
        avgCount = 0
        avgWidth = 0
        avgHeight = 0
    }

    private fun resetAverage() {
        avgCount = 0
        avgWidth = 0
        avgHeight = 0
    }

    /**
     * Rotates the sensor YUV frame upright, mirrors the selfie lens (so the
     * video looks like the preview did), and center-crops/scales it to fill
     * [dstW] x [dstH], writing NV21. Stays in YUV the whole way: luma and
     * chroma are copied (nearest-sampled only when scaling) and never pass
     * through RGB, preserving the camera's colours.
     */
    private fun transformYuv(
        proxy: ImageProxy,
        rotation: Int,
        mirror: Boolean,
        dstW: Int,
        dstH: Int,
        out: ByteArray,
    ) {
        val srcW = proxy.width
        val srcH = proxy.height
        val planes = proxy.planes
        val yP = planes[0]
        val uP = planes[1]
        val vP = planes[2]
        val rot = ((rotation % 360) + 360) % 360
        val turned = rot == 90 || rot == 270
        val uprightW = if (turned) srcH else srcW
        val uprightH = if (turned) srcW else srcH
        val scale = max(dstW.toFloat() / uprightW, dstH.toFloat() / uprightH)
        // The usual 1280x720 camera frame needs only a 90/270 rotation and,
        // for the selfie lens, a mirror. Copy those exact with no resampling.
        if ((rot == 0 || rot == 90 || rot == 180 || rot == 270) &&
            abs(scale - 1f) < 1e-4f && uprightW == dstW && uprightH == dstH
        ) {
            copyExact(yP, uP, vP, srcW, srcH, dstW, dstH, rot, mirror, out)
        } else {
            copyScaled(yP, uP, vP, srcW, srcH, dstW, dstH, rot, mirror, scale, out)
        }
    }

    /** Exact plane-to-plane rotation/mirror, no scaling or cropping needed. */
    private fun copyExact(
        yP: ImageProxy.PlaneProxy,
        uP: ImageProxy.PlaneProxy,
        vP: ImageProxy.PlaneProxy,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int,
        rot: Int,
        mirror: Boolean,
        out: ByteArray,
    ) {
        val yBuf = yP.buffer
        val yRow = yP.rowStride
        val yPix = yP.pixelStride
        when (rot) {
            0 -> for (oy in 0 until dstH) {
                val srcRow = oy * yRow
                val dstRow = oy * dstW
                for (ox in 0 until dstW) {
                    val sx = if (mirror) srcW - 1 - ox else ox
                    out[dstRow + ox] = yBuf.get(srcRow + sx * yPix)
                }
            }
            90 -> for (oy in 0 until dstH) {
                val sx = oy
                val dstRow = oy * dstW
                for (ox in 0 until dstW) {
                    val sy = if (mirror) ox else srcH - 1 - ox
                    out[dstRow + ox] = yBuf.get(sy * yRow + sx * yPix)
                }
            }
            180 -> for (oy in 0 until dstH) {
                val srcRow = (srcH - 1 - oy) * yRow
                val dstRow = oy * dstW
                for (ox in 0 until dstW) {
                    val sx = if (mirror) ox else srcW - 1 - ox
                    out[dstRow + ox] = yBuf.get(srcRow + sx * yPix)
                }
            }
            else -> for (oy in 0 until dstH) {
                val sx = srcW - 1 - oy
                val dstRow = oy * dstW
                for (ox in 0 until dstW) {
                    val sy = if (mirror) srcH - 1 - ox else ox
                    out[dstRow + ox] = yBuf.get(sy * yRow + sx * yPix)
                }
            }
        }

        val uBuf = uP.buffer
        val vBuf = vP.buffer
        val uRow = uP.rowStride
        val vRow = vP.rowStride
        val uPix = uP.pixelStride
        val vPix = vP.pixelStride
        val srcCW = srcW / 2
        val srcCH = srcH / 2
        val dstCW = dstW / 2
        val dstCH = dstH / 2
        val chromaOff = dstW * dstH
        fun putChroma(ox: Int, oy: Int, sx: Int, sy: Int) {
            val u = uBuf.get(sy * uRow + sx * uPix).toInt() and 0xFF
            val v = vBuf.get(sy * vRow + sx * vPix).toInt() and 0xFF
            val o = chromaOff + (oy * dstCW + ox) * 2
            out[o] = v.toByte()
            out[o + 1] = u.toByte()
        }
        when (rot) {
            0 -> for (oy in 0 until dstCH) {
                for (ox in 0 until dstCW) {
                    putChroma(ox, oy, if (mirror) srcCW - 1 - ox else ox, oy)
                }
            }
            90 -> for (oy in 0 until dstCH) {
                for (ox in 0 until dstCW) {
                    putChroma(ox, oy, oy, if (mirror) ox else srcCH - 1 - ox)
                }
            }
            180 -> for (oy in 0 until dstCH) {
                for (ox in 0 until dstCW) {
                    putChroma(ox, oy, if (mirror) ox else srcCW - 1 - ox, srcCH - 1 - oy)
                }
            }
            else -> for (oy in 0 until dstCH) {
                for (ox in 0 until dstCW) {
                    putChroma(ox, oy, srcCW - 1 - oy, if (mirror) srcCH - 1 - ox else ox)
                }
            }
        }
    }

    /**
     * Rotation + mirror + center-crop/scale sampled directly in YUV. Only
     * used when the analysis resolution isn't exactly the output size; the
     * inverse mapping is axis-aligned, so each output sample lands on the
     * nearest source luma/chroma sample.
     */
    private fun copyScaled(
        yP: ImageProxy.PlaneProxy,
        uP: ImageProxy.PlaneProxy,
        vP: ImageProxy.PlaneProxy,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int,
        rot: Int,
        mirror: Boolean,
        scale: Float,
        out: ByteArray,
    ) {
        val invScale = 1f / scale
        val mirrorSign = if (mirror) -1f else 1f
        val xSlope = invScale * mirrorSign
        val xConst = -(dstW / 2f) * invScale * mirrorSign
        val ySlope = invScale
        val yConst = -(dstH / 2f) * invScale
        // Inverse of rotate -> mirror -> scale, as affine coefficients in
        // output pixel coordinates: sx = pxX*tx + pyX*ty + pX, sy = pxY*tx + pyY*ty + pY.
        val pxX: Float
        val pyX: Float
        val pX: Float
        val pxY: Float
        val pyY: Float
        val pY: Float
        when (rot) {
            90 -> {
                pxX = 0f; pyX = ySlope; pX = yConst + srcW / 2f
                pxY = -xSlope; pyY = 0f; pY = -xConst + srcH / 2f
            }
            180 -> {
                pxX = -xSlope; pyX = 0f; pX = -xConst + srcW / 2f
                pxY = 0f; pyY = -ySlope; pY = -yConst + srcH / 2f
            }
            270 -> {
                pxX = 0f; pyX = -ySlope; pX = -yConst + srcW / 2f
                pxY = xSlope; pyY = 0f; pY = xConst + srcH / 2f
            }
            else -> {
                pxX = xSlope; pyX = 0f; pX = xConst + srcW / 2f
                pxY = 0f; pyY = ySlope; pY = yConst + srcH / 2f
            }
        }

        val yBuf = yP.buffer
        val yRow = yP.rowStride
        val yPix = yP.pixelStride
        for (oy in 0 until dstH) {
            val ty = oy + 0.5f
            val dstRow = oy * dstW
            for (ox in 0 until dstW) {
                val tx = ox + 0.5f
                val sx = floor(pxX * tx + pyX * ty + pX).toInt().coerceIn(0, srcW - 1)
                val sy = floor(pxY * tx + pyY * ty + pY).toInt().coerceIn(0, srcH - 1)
                out[dstRow + ox] = yBuf.get(sy * yRow + sx * yPix)
            }
        }

        val uBuf = uP.buffer
        val vBuf = vP.buffer
        val uRow = uP.rowStride
        val vRow = vP.rowStride
        val uPix = uP.pixelStride
        val vPix = vP.pixelStride
        val srcCW = (srcW + 1) / 2
        val srcCH = (srcH + 1) / 2
        val dstCW = dstW / 2
        val dstCH = dstH / 2
        val chromaOff = dstW * dstH
        for (cy in 0 until dstCH) {
            val ty = cy * 2f + 1f
            for (cx in 0 until dstCW) {
                val tx = cx * 2f + 1f
                val sxF = pxX * tx + pyX * ty + pX
                val syF = pxY * tx + pyY * ty + pY
                val scx = floor(sxF / 2f).toInt().coerceIn(0, srcCW - 1)
                val scy = floor(syF / 2f).toInt().coerceIn(0, srcCH - 1)
                val u = uBuf.get(scy * uRow + scx * uPix).toInt() and 0xFF
                val v = vBuf.get(scy * vRow + scx * vPix).toInt() and 0xFF
                val o = chromaOff + (cy * dstCW + cx) * 2
                out[o] = v.toByte()
                out[o + 1] = u.toByte()
            }
        }
    }
}
