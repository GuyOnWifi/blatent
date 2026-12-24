package com.blatant.latent.record

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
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
import android.util.Range
import android.view.Surface
import android.util.Log
import android.util.Size
import androidx.camera.camera2.interop.applyCamera2InteropAsync
import androidx.camera.camera2.interop.cameraCharacteristics
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.MeteringPointFactory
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
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max

/** What a finished recording left on disk. Either may be missing. */
data class RecordedMedia(val videoPath: String?, val thumbnailPath: String?)

/**
 * Rotation to apply to analysis frames before encoding. The start pose adds to
 * the back lens's sensor rotation, while the front lens rotates the opposite
 * way (and is mirrored after rotation in [transformNv21]).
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

/**
 * Picks the mains anti-banding mode to request. AUTO is the only safe choice
 * without knowing the local mains frequency (50 vs 60 Hz); null leaves the
 * lens's default alone when the mode is not advertised.
 */
internal fun pickAntibandingMode(available: IntArray, autoMode: Int): Int? =
    if (autoMode in available) autoMode else null

/**
 * Whether the lens can run a triggered AF scan that CameraX can lock. Fixed
 * focus lenses only advertise OFF (and no AF regions), so leave them alone.
 */
internal fun canTriggerFocusLock(availableAfModes: IntArray, autoMode: Int, maxAfRegions: Int): Boolean =
    maxAfRegions > 0 && autoMode in availableAfModes

/** The lens's supported zoom range and where we currently are. */
data class ZoomInfo(
    val ratio: Float = 1f,
    val minRatio: Float = 1f,
    val maxRatio: Float = 1f,
) {
    /** Nearest zoom this lens can actually do. */
    fun clamp(value: Float): Float = value.coerceIn(minRatio, maxRatio)
}

/** Zoom ratio for a user label (1x, 2x, 5x) anchored at the lens's widest minZoomRatio. */
internal fun zoomRatioForLabel(label: Float, minRatio: Float, maxRatio: Float): Float {
    val min = if (minRatio.isFinite() && minRatio > 0f) minRatio else 1f
    val max = if (maxRatio.isFinite() && maxRatio >= min) maxRatio else min
    return (min * label.coerceAtLeast(1f)).coerceIn(min, max)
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


    /**
     * Short burst per save window: up to this many frames are scored for
     * sharpness/motion and the sharpest single still is kept. Frames are never
     * blended when anything moved (which used to smear motion like a long
     * exposure), so each timelapse frame reads like a sharp photo.
     */
    private const val MAX_BURST_FRAMES = 12
    /** Video output: 1080p, downsampled from a higher-resolution capture. */
    private const val OUT_SHORT = 1080
    private const val OUT_LONG = 1920
    private const val FOCUS_STEP_MS = 130L
    private const val FOCUS_SAMPLE_MS = 80L
    private const val EXPOSURE_SAMPLE_MS = 120L
    /**
     * Steady capture rate used only while the preview is inactive. At 15 fps a
     * full [MAX_BURST_FRAMES] sharpness burst still fits in 800 ms, so slower
     * adaptive intervals keep the same frame choice with half the sensor/ISP
     * and analyzer work.
     */
    private const val LOW_POWER_CAPTURE_FPS = 15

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
    @Volatile private var analyzerSet = false
    private var previewSurface: Preview.SurfaceProvider? = null
    /** True while a preview surface is actually being fed (false when dimmed/suspended). */
    @Volatile private var previewActive = false
    @Volatile private var camera: Camera? = null
    private var zoomObserved: Camera? = null

    // ---- capture cadence state, main thread ----
    private var preferredFpsRange: Range<Int>? = null
    private var lowPowerFpsRange: Range<Int>? = null
    private var appliedFpsRange: Range<Int>? = null
    /** Longest frame duration this lens accepts; 0 while it has no manual sensor control. */
    private var maxFrameDurationNs = 0L
    @Volatile private var fpsRequestSeq = 0

    /**
     * Bumped whenever the camera is bound or unbound, so a face-detection
     * callback from a previous camera/lens can never update the new one.
     */
    @Volatile private var cameraGeneration = 0
    /** Generation whose Camera2Interop options are applied and ready for focus/exposure control. */
    @Volatile private var tunedGeneration = -1

    // ---- focus / exposure state shared between main and executor ----
    @Volatile private var focusManualSupported = false
    @Volatile private var focusFallbackMode = FocusFallback.FIXED_FOCUS
    @Volatile private var manualMaxDiopters = 0f
    @Volatile private var focusFocalMm = 0f
    @Volatile private var focusSensorWidthMm = 0f
    @Volatile private var currentFocusDiopters = 1.5f
    @Volatile private var manualExposureAvailable = false
    @Volatile private var manualExposureActive = false
    @Volatile private var manualExposureNs = 0L
    @Volatile private var lastAutoExposure: Triple<Int, Long, Int>? = null
    @Volatile private var awaitingAutoExposureSeed = false
    @Volatile private var manualModePending = false
    @Volatile private var manualExposureIsoMin = 50
    @Volatile private var manualExposureIsoMax = 3200
    /** Only one manual ISO request is in flight per feedback round; newer seqs win. */
    @Volatile private var manualIsoRequestSeq = 0
    @Volatile private var manualIsoPending = false
    @Volatile private var focusGlide: FocusGlide? = null
    private var focusSearch: FocusSearch? = null
    private var searchNextAtMs = 0L
    private var lastGlideAtMs = 0L
    private var lastFocusSampleMs = 0L
    private var latestSharpness = 0f
    private var latestFace: FaceBox? = null
    private val focusDecider = RefocusDecider()
    @Volatile private var exposureController: ManualExposureController? = null
    private val toneEasing = ToneEasing()
    /** User-requested zoom label anchored to the lens's widest (minZoomRatio); 1.0x until asked. */
    private var userZoomLabel = 1f
    /** A zoom label was requested while CameraX had no ZoomState yet; apply it when range arrives. */
    private var zoomApplyLabelOnState = false

    private val _front = MutableStateFlow(true)
    /** true for the selfie lens, the default: Latent films you working. */
    val front: StateFlow<Boolean> = _front.asStateFlow()

    private val _zoom = MutableStateFlow(ZoomInfo())
    /** Current zoom ratio and the range this lens supports. */
    val zoom: StateFlow<ZoomInfo> = _zoom.asStateFlow()

    private val zoomObserver = Observer<ZoomState> { zs ->
        val min = zs.minZoomRatio
        val max = zs.maxZoomRatio
        val prev = _zoom.value
        val rangeChanged = prev.minRatio != min || prev.maxRatio != max
        val applyLabel = zoomApplyLabelOnState || rangeChanged
        val ratio = if (applyLabel) {
            zoomRatioForLabel(userZoomLabel, min, max)
        } else {
            prev.ratio.coerceIn(min, max)
        }
        zoomApplyLabelOnState = false
        if (rangeChanged || prev.ratio != ratio) {
            _zoom.value = ZoomInfo(ratio, min, max)
        }
        if (applyLabel) {
            val observed = zoomObserved
            if (camera != null && observed != null) applyZoom(observed, ratio)
        }
    }

    private val preview = Preview.Builder()
        .setResolutionSelector(
            ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                // 1080p preview keeps the viewfinder crisp while staying light
                // compared with the higher-resolution analysis capture stream.
                .setResolutionStrategy(
                    ResolutionStrategy(
                        Size(1920, 1080),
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
    // Capture above the 1080p output so kept frames can be area-downsampled to
    // cleaner 1080p detail. Only the selected sharpest frame is copied and
    // resampled; discarded burst candidates are scored cheaply in place, keeping
    // heat and battery reasonable. (HDR+ stills via ImageCapture would need a
    // JPEG decode/RGB round-trip per sample and a long Pixel thermal test, so
    // the stream stays YUV end-to-end.)
    private val analysis = ImageAnalysis.Builder()
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
        .setResolutionSelector(
            ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(
                    ResolutionStrategy(
                        Size(2560, 1440),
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
    // Last kept frame as NV21 for the session thumbnail, reused per frame.
    private var lastFrameYuv: ByteArray? = null
    private var lastFrameWidth = 0
    private var lastFrameHeight = 0
    // Raw capture-resolution buffer shared by direct renders and the burst's
    // sharpest candidate (never live at the same time).
    private var rawBest: ByteArray? = null
    // Reusable output buffer for the transformed 1080p NV21 frame.
    private var outFrame: ByteArray? = null
    // Scratch rows for bulk chroma-plane reads in [copyProxyToNv21].
    private var chromaScratchU: ByteArray? = null
    private var chromaScratchV: ByteArray? = null
    @Volatile private var speed = 1f
    /** Adaptive pacing for the tracked session (#213); persisted in a sidecar. */
    @Volatile private var pace = TimelapsePacing.State()
    /** Frames in this session's finished stretches; the open encoder adds its own. */
    private var committedFrames = 0
    @Volatile private var mirrorFrames = true

    /** Device display rotation in degrees (0/90/180/270) supplied by the UI. */
    /** Orientation locked for the current session's encoder segments. */

    // Sharpest-frame burst state (touched only on [executor]).
    private var burstCount = 0
    private var burstBestSharpness = -1f
    private var rawBestWidth = 0
    private var rawBestHeight = 0
    private var rawBestRotation = 0
    private var lastExposureSampleMs = 0L

    private var initialized = false

    /** Idempotent. Call with any context; we keep the application one. */
    fun init(context: Context) {
        if (initialized) return
        initialized = true
        appContext = context.applicationContext
        owner.registry.currentState = Lifecycle.State.CREATED

        main.launch {
            // higher speed = fewer frames per real second = a faster timelapse
            Prefs.speed.collect { s ->
                speed = s
                requestCaptureFps()
            }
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
        previewActive = true
        refresh()
    }

    /** The record screen went away (or the phone locked). Main thread. */
    fun detachPreview(surface: Preview.SurfaceProvider) {
        if (previewSurface !== surface) return
        previewSurface = null
        preview.surfaceProvider = null
        previewActive = false
        refresh()
    }

    /**
     * The screen is fully dimmed to opaque black with Video Brightness at 0:
     * stop the Preview use case producing frames without unbinding the camera
     * or touching the recording analysis stream. Main thread.
     */
    fun suspendPreview(surface: Preview.SurfaceProvider) {
        if (previewSurface !== surface) return
        preview.surfaceProvider = null
        previewActive = false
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
        val label = requested.coerceAtLeast(0.1f)
        userZoomLabel = label
        val activeCamera = camera
        val zs = activeCamera?.cameraInfo?.zoomState?.value
        if (activeCamera != null && zs == null) {
            // Zoom range not published yet; the observer applies this label.
            zoomApplyLabelOnState = true
            return
        }
        val min = zs?.minZoomRatio ?: _zoom.value.minRatio
        val max = zs?.maxZoomRatio ?: _zoom.value.maxRatio
        val ratio = zoomRatioForLabel(label, min, max)
        _zoom.value = ZoomInfo(ratio, min, max)
        activeCamera?.let { applyZoom(it, ratio) }
    }

    /** Applies only the user-requested zoom; focus eases on its own if it softens. */
    private fun applyZoom(target: Camera, ratio: Float) {
        runCatching {
            val future = target.cameraControl.setZoomRatio(ratio)
            future.addListener({
                runCatching { future.get() }.onFailure { Log.w(TAG, "zoom failed", it) }
            }, ContextCompat.getMainExecutor(appContext))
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
                toneEasing.reset()
                // Fresh session starts exposing from the ISO floor again; a
                // pause/resume of the same session keeps the adapted ISO.
                exposureController?.reset()
                lastAutoExposure?.takeIf { it.third == cameraGeneration }?.let {
                    exposureController?.seedFromAuto(it.first, it.second, manualExposureNs)
                }
                manualIsoRequestSeq++
                manualIsoPending = false
            }
            // The first stretch owns the final path; later ones (and anything a
            // previous process left on disk) record into parts merged on end.
            val target = segments.nextTarget(sessionId)
            val pending = segments.pending()
            // Pacing continues where the session left off: pause/resume and a
            // restore after process death both recount what is on disk.
            committedFrames = pending.sumOf { countSamples(it) }
            // Clip orientation follows the start pose only: started sideways
            // -> landscape 1920x1080 that plays upright; started upright ->
            // portrait 1080x1920. If an older build left 720p segments for this
            // same session, keep those dimensions so the merge has one format.
            val defaultW = if (sessionLandscape) OUT_LONG else OUT_SHORT
            val defaultH = if (sessionLandscape) OUT_SHORT else OUT_LONG
            val existingSize = pending.firstNotNullOfOrNull { videoSize(it) }
            val (w, h) = chooseEncoderDimensions(
                defaultWidth = defaultW,
                defaultHeight = defaultH,
                existingWidth = existingSize?.first ?: 0,
                existingHeight = existingSize?.second ?: 0,
            )
            encoder = TimelapseEncoder(target, width = w, height = h)
            encoderFile = target
            encoderSessionId = sessionId
            lastFrameAtMs = 0L // first frame right away, so even short sessions get a picture
            resetBurst()
            clearLastFrame()
            main.launch { requestCaptureFps() }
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
        main.launch { requestCaptureFps() }
        val target = segments.nextTarget(id)
        encoder = TimelapseEncoder(target, width = enc.width, height = enc.height)
        encoderFile = target
    }

    /** Runs on the encoder thread. Closes the current segment without discarding it. */
    private fun closeCurrentSegment(sessionId: String) {
        if (encoderSessionId != sessionId) return
        val enc = encoder ?: return
        val file = encoderFile ?: sessionFile(sessionId, "mp4")
        flushBurstToEncoder(enc, enc.width, enc.height)
        resetBurst()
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
                flushBurstToEncoder(enc, enc.width, enc.height)
                resetBurst()
                encoder = null
                encoderFile = null
                segments.closed(sessionId, file, enc.finish())
            }
            encoder = null
            encoderFile = null
            encoderSessionId = null
        }
        resetBurst()
        toneEasing.reset()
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
            resetBurst()
            clearLastFrame()
        }
        main.launch { refresh() }
    }

    private fun clearLastFrame() {
        lastFrameYuv = null
        lastFrameWidth = 0
        lastFrameHeight = 0
        // Drop capture-resolution scratch between sessions instead of keeping
        // ~8 MB allocated for the life of the process.
        rawBest = null
        outFrame = null
        chromaScratchU = null
        chromaScratchV = null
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
                val partFormat = ex.getTrackFormat(track)
                val base = format
                if (base != null && !sameFormat(base, partFormat)) {
                    // One mp4 track can only carry one resolution/codec config
                    // (e.g. an old 720p segment next to a 1080p one). Skip the
                    // mismatch instead of writing a corrupt bitstream.
                    Log.w(TAG, "timelapse merge skipped ${part.name}: incompatible video format")
                    ex.release()
                    continue
                }
                ex.selectTrack(track)
                if (format == null) format = partFormat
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

    private fun formatWidth(format: MediaFormat): Int =
        runCatching { format.getInteger(MediaFormat.KEY_WIDTH) }.getOrDefault(0)

    private fun formatHeight(format: MediaFormat): Int =
        runCatching { format.getInteger(MediaFormat.KEY_HEIGHT) }.getOrDefault(0)

    private fun sameFormat(a: MediaFormat, b: MediaFormat): Boolean = sameVideoFormat(
        widthA = formatWidth(a),
        heightA = formatHeight(a),
        mimeA = runCatching { a.getString(MediaFormat.KEY_MIME) }.getOrNull(),
        widthB = formatWidth(b),
        heightB = formatHeight(b),
        mimeB = runCatching { b.getString(MediaFormat.KEY_MIME) }.getOrNull(),
    )

    private fun videoSize(file: File): Pair<Int, Int>? {
        if (!file.exists() || file.length() == 0L) return null
        val ex = MediaExtractor()
        return try {
            ex.setDataSource(file.absolutePath)
            val track = videoTrack(ex) ?: return null
            val format = ex.getTrackFormat(track)
            val w = formatWidth(format)
            val h = formatHeight(format)
            if (w > 1 && h > 1) w to h else null
        } catch (t: Throwable) {
            Log.w(TAG, "timelapse size probe failed", t)
            null
        } finally {
            runCatching { ex.release() }
        }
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
        val wanted = (previewActive || capturing) && hasPermission(appContext)

        if (!wanted) {
            if (bound) {
                cameraGeneration++
                focusManualSupported = false
                focusFallbackMode = FocusFallback.FIXED_FOCUS
                manualExposureAvailable = false
                manualExposureActive = false
                manualIsoRequestSeq++
                manualIsoPending = false
                exposureController = null
                tunedGeneration = -1
                zoomObserved?.cameraInfo?.zoomState?.removeObserver(zoomObserver)
                zoomObserved = null
                camera = null
                p.unbindAll()
                bound = false
                boundFront = null
                analyzerSet = false
                preferredFpsRange = null
                lowPowerFpsRange = null
                appliedFpsRange = null
                fpsRequestSeq++
            }
            owner.registry.currentState = Lifecycle.State.CREATED
            return
        }

        val wantFront = resolveLens(p, _front.value)
        if (!bound || boundFront != wantFront) {
            cameraGeneration++
            focusManualSupported = false
            focusFallbackMode = FocusFallback.FIXED_FOCUS
            manualExposureAvailable = false
            manualExposureActive = false
            manualIsoRequestSeq++
            manualIsoPending = false
            exposureController = null
            tunedGeneration = -1
            zoomObserved?.cameraInfo?.zoomState?.removeObserver(zoomObserver)
            zoomObserved = null
            camera = null
            p.unbindAll()
            analyzerSet = false
            preferredFpsRange = null
            lowPowerFpsRange = null
            appliedFpsRange = null
            fpsRequestSeq++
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
                val zs = newCamera.cameraInfo.zoomState.value
                if (zs != null) {
                    val min = zs.minZoomRatio
                    val max = zs.maxZoomRatio
                    val ratio = zoomRatioForLabel(userZoomLabel, min, max)
                    _zoom.value = ZoomInfo(ratio, min, max)
                    zoomApplyLabelOnState = false
                } else {
                    // Keep the requested label pending until CameraX publishes
                    // this lens's zoom range; never carry the old lens's ratio.
                    zoomApplyLabelOnState = true
                }
                zoomObserved = newCamera
                newCamera.cameraInfo.zoomState.observe(owner, zoomObserver)
                if (zs != null) {
                    val info = _zoom.value
                    applyZoom(newCamera, info.clamp(info.ratio))
                }
                applyCameraTuning(newCamera, wantFront)
            }
        }

        // only pay for frame conversion while a session is actually recording
        if (capturing && !analyzerSet) {
            executor.execute {
                focusDecider.reset()
                focusSearch?.cancel()
                focusSearch = null
                latestFace = null
                latestSharpness = 0f
                lastFocusSampleMs = 0L
                lastExposureSampleMs = 0L
                lastGlideAtMs = 0L
            }
            analysis.setAnalyzer(executor, ::onFrame)
            analyzerSet = true
            if (manualExposureAvailable) applyManualExposureModeAsync(true)
            if (focusFallbackMode == FocusFallback.TRIGGERED_AF) {
                camera?.let { triggerFallbackFocus(it, cameraGeneration) }
            }
        } else if (!capturing && analyzerSet) {
            analysis.clearAnalyzer()
            analyzerSet = false
            if (manualExposureAvailable) applyManualExposureModeAsync(false)
        }
        if (bound) requestCaptureFps()
    }

    /**
     * Main thread. Picks the current steady camera cadence: normal tuning while
     * the live preview is visible (30 fps smoothness), and the advertised
     * 15 fps range only when the preview is hidden and the adaptive timelapse
     * interval is long enough that a full sharpness burst still fits in one
     * save window. Without a [15,15] range the normal cadence is kept.
     */
    private fun desiredFpsRange(): Range<Int>? {
        val normal = preferredFpsRange ?: return null
        val low = lowPowerFpsRange ?: return normal
        if (previewActive) return normal
        if (SessionManager.state.value?.capturing != true) return normal
        val intervalMs = TimelapsePacing.intervalMs(pace.level, speed)
        val burstFillMs = MAX_BURST_FRAMES * 1000L / LOW_POWER_CAPTURE_FPS
        return if (intervalMs >= burstFillMs) low else normal
    }

    /** Main thread. Applies the desired capture cadence through Camera2 interop. */
    private fun requestCaptureFps() {
        val target = camera ?: return
        val gen = cameraGeneration
        if (!bound || tunedGeneration != gen) return
        val wanted = desiredFpsRange() ?: return
        if (wanted == appliedFpsRange) return
        appliedFpsRange = wanted
        val seq = ++fpsRequestSeq
        runCatching {
            val future = target.cameraControl.applyCamera2InteropAsync {
                if (seq == fpsRequestSeq) {
                    setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, wanted)
                    // The fps range only steers auto exposure. Under the manual short
                    // shutter the sensor runs at this duration instead, so without it
                    // the low-power cadence never takes effect while recording.
                    frameDurationNs(wanted.upper, maxFrameDurationNs)?.let {
                        setCaptureRequestOption(CaptureRequest.SENSOR_FRAME_DURATION, it)
                    }
                }
            }
            future.addListener({
                runCatching { future.get() }.onFailure {
                    Log.w(TAG, "capture fps update failed", it)
                    if (seq == fpsRequestSeq) appliedFpsRange = null
                }
            }, ContextCompat.getMainExecutor(appContext))
        }.onFailure {
            Log.w(TAG, "capture fps update unavailable", it)
            if (seq == fpsRequestSeq) appliedFpsRange = null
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
            // Low Light Boost switches the whole exposure/tone curve on and off
            // with ambient brightness, which reads as sudden brightness jumps
            // between timelapse frames. Keep it off for the recording stream.
            runCatching {
                val boost = target.cameraControl.enableLowLightBoostAsync(false)
                boost.addListener({
                    runCatching { boost.get() }.onFailure { Log.w(TAG, "low light boost off failed", it) }
                }, ContextCompat.getMainExecutor(appContext))
            }.onFailure { Log.w(TAG, "low light boost unavailable", it) }
        }

        val ch = runCatching { info.cameraCharacteristics }.getOrNull() ?: return
        val activeArray = runCatching {
            ch.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        }.getOrNull()
        val maxAeRegions = runCatching {
            ch.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0
        }.getOrDefault(0)
        // One fixed central region for the whole session. Moving the AE region
        // with the detected face made auto-exposure chase face-box jitter and
        // re-meter the background whenever the face left the frame.
        val centralAe = if (maxAeRegions > 0) activeArray?.let { centralMeteringRect(it) } else null

        val generation = cameraGeneration
        val afModes = runCatching {
            ch.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf()
        }.getOrDefault(intArrayOf())
        val maxAfRegions = runCatching {
            ch.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0
        }.getOrDefault(0)
        tunedGeneration = -1
        manualIsoRequestSeq++
        manualIsoPending = false
        preferredFpsRange = null
        lowPowerFpsRange = null
        appliedFpsRange = null
        fpsRequestSeq++

        val minFocusDistance = runCatching {
            ch.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
        }.getOrDefault(0f)
        val manualFocus = supportsManualFocus(afModes, minFocusDistance)
        val fallback = if (manualFocus) FocusFallback.FIXED_FOCUS else pickFocusFallback(afModes, maxAfRegions)
        focusManualSupported = manualFocus
        focusFallbackMode = fallback
        manualMaxDiopters = if (minFocusDistance.isFinite() && minFocusDistance > 0f) minFocusDistance else 0f
        focusFocalMm = runCatching {
            ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 0f
        }.getOrDefault(0f)
        focusSensorWidthMm = runCatching {
            ch.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.width ?: 0f
        }.getOrDefault(0f)
        val initialDiopter = if (manualFocus) {
            (if (front) 1.6f else 0.8f).coerceIn(0f, manualMaxDiopters.coerceAtLeast(0.01f))
        } else 0f
        currentFocusDiopters = initialDiopter
        val glide = if (manualFocus) {
            FocusGlide(
                minDiopters = 0f,
                maxDiopters = manualMaxDiopters.coerceAtLeast(0.01f),
                stepDiopters = 0.2f,
            ).also { it.setInitial(initialDiopter) }
        } else null
        focusGlide = glide
        executor.execute {
            focusDecider.reset()
            focusSearch?.cancel()
            focusSearch = null
            latestFace = null
            latestSharpness = 0f
            lastFocusSampleMs = 0L
            lastExposureSampleMs = 0L
        }

        val fpsRanges = runCatching {
            ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) ?: emptyArray()
        }.getOrDefault(emptyArray())
        val fpsRange = runCatching {
            // Prefer a steady 30 fps for the live preview and analysis cadence.
            fpsRanges.firstOrNull { it.lower == 30 && it.upper == 30 }
                ?: fpsRanges.firstOrNull { it.lower == 15 && it.upper == 30 }
                ?: fpsRanges.firstOrNull { it.lower == 15 && it.upper == 15 }
                ?: fpsRanges.filter { it.upper <= 30 && it.lower <= 15 }
                    .maxByOrNull { it.upper * 100 + it.lower }
        }.getOrNull()
        preferredFpsRange = fpsRange
        lowPowerFpsRange = fpsRanges
            .firstOrNull { it.lower == LOW_POWER_CAPTURE_FPS && it.upper == LOW_POWER_CAPTURE_FPS }
            ?.takeIf { fpsRange != null && it != fpsRange }

        val antibandModes = runCatching {
            ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_ANTIBANDING_MODES) ?: intArrayOf()
        }.getOrDefault(intArrayOf())
        val antibandingMode = runCatching {
            pickAntibandingMode(antibandModes, CaptureRequest.CONTROL_AE_ANTIBANDING_MODE_AUTO)
        }.getOrNull()
        val mainsHz = chooseMainsHz(antibandModes, Locale.getDefault().country)

        // Short anti-banding-safe manual exposure where the sensor supports it:
        // 1/100 s on 50 Hz or 1/120 s on 60 Hz, raising ISO instead of lengthening
        // exposure so moving subjects don't blur. Unsupported lenses stay on AUTO
        // AE with the advertised anti-banding mode requested.
        val caps = runCatching {
            ch.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()
        }.getOrDefault(intArrayOf())
        val aeModes = runCatching {
            ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES) ?: intArrayOf()
        }.getOrDefault(intArrayOf())
        val manualSensor = caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)
        maxFrameDurationNs = if (manualSensor) {
            runCatching { ch.get(CameraCharacteristics.SENSOR_INFO_MAX_FRAME_DURATION) }.getOrNull() ?: 0L
        } else 0L
        val exposureRange = runCatching { ch.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE) }.getOrNull()
        val isoRange = runCatching { ch.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE) }.getOrNull()
        val exposureNs = if (manualSensor &&
            aeModes.contains(CaptureRequest.CONTROL_AE_MODE_OFF) &&
            exposureRange != null && isoRange != null && isoRange.upper > isoRange.lower
        ) {
            pickShortExposureNs(mainsHz, exposureRange.lower, exposureRange.upper)
        } else null
        val controller = if (exposureNs != null && isoRange != null) {
            ManualExposureController(isoRange.lower, isoRange.upper)
        } else null
        val capturingNow = SessionManager.state.value?.capturing == true
        // Only use manual short exposure where the lens can also return to AUTO.
        manualExposureAvailable = exposureNs != null && controller != null &&
            aeModes.contains(CaptureRequest.CONTROL_AE_MODE_ON)
        // Start in AE until a real exposure result is available for this lens.
        manualExposureActive = false
        manualModePending = false
        awaitingAutoExposureSeed = manualExposureAvailable && capturingNow
        manualExposureNs = exposureNs ?: 0L
        if (isoRange != null) {
            manualExposureIsoMin = isoRange.lower
            manualExposureIsoMax = isoRange.upper
        }
        exposureController = controller

        val faceDetectMode = if (activeArray != null) runCatching {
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
        val faceCallback: CameraCaptureSession.CaptureCallback = run {
            object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(
                    session: CameraCaptureSession,
                    request: CaptureRequest,
                    result: TotalCaptureResult,
                ) {
                    if (generation != cameraGeneration || camera !== target) return
                    if (request.get(CaptureRequest.CONTROL_AE_MODE) != CaptureRequest.CONTROL_AE_MODE_OFF) {
                        val iso = result.get(CaptureResult.SENSOR_SENSITIVITY)
                        val shutter = result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
                        val ae = result.get(CaptureResult.CONTROL_AE_STATE)
                        if ((ae == CaptureResult.CONTROL_AE_STATE_CONVERGED || ae == CaptureResult.CONTROL_AE_STATE_LOCKED) && iso != null && shutter != null && iso > 0 && shutter > 0L) {
                            lastAutoExposure = Triple(iso, shutter, generation)
                            if (awaitingAutoExposureSeed && SessionManager.state.value?.capturing == true)
                                applyManualExposureModeAsync(true)
                        } else {
                            lastAutoExposure = null
                        }
                    }
                    val active = activeArray ?: return
                    if (faceDetectMode == null) return
                    val faces = runCatching { result.get(CaptureResult.STATISTICS_FACES) }.getOrNull()
                    val face = faces
                        ?.mapNotNull { f -> runCatching { f.bounds }.getOrNull() }
                        ?.filter { it.width() > 0 && it.height() > 0 }
                        ?.maxByOrNull { it.width().toLong() * it.height().toLong() }
                    val aw = active.width().toFloat().coerceAtLeast(1f)
                    val ah = active.height().toFloat().coerceAtLeast(1f)
                    val box = face?.let { rect ->
                        FaceBox(
                            cx = ((rect.exactCenterX() - active.left) / aw).coerceIn(-0.5f, 1.5f),
                            cy = ((rect.exactCenterY() - active.top) / ah).coerceIn(-0.5f, 1.5f),
                            width = rect.width().toFloat() / aw,
                            height = rect.height().toFloat() / ah,
                        )
                    }
                    onFaceObserved(box, SystemClock.elapsedRealtime(), generation, target)
                }
            }
        }

        val initialFpsRange = desiredFpsRange()
        appliedFpsRange = initialFpsRange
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
                // Video stabilization (EIS) crops the 1.0x view and rescales
                // frames, costing sharpness; keep it off. Optical stabilization
                // (OIS) does not crop and steadies hand movement, so turn it on
                // where the lens advertises it.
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
                        CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON,
                    )
                ) {
                    setCaptureRequestOption(
                        CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                        CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON,
                    )
                }
                initialFpsRange?.let { range ->
                    setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, range)
                    frameDurationNs(range.upper, maxFrameDurationNs)?.let {
                        setCaptureRequestOption(CaptureRequest.SENSOR_FRAME_DURATION, it)
                    }
                }

                // Keep scene overrides off: FACE_PRIORITY and Low Light Boost both
                // change the AE/AWB response mid-recording and cause pumping.
                if (supports(ch, CameraCharacteristics.CONTROL_AVAILABLE_SCENE_MODES, CaptureRequest.CONTROL_SCENE_MODE_DISABLED)) {
                    setCaptureRequestOption(CaptureRequest.CONTROL_SCENE_MODE, CaptureRequest.CONTROL_SCENE_MODE_DISABLED)
                }
                if (supports(ch, CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES, CaptureRequest.CONTROL_AWB_MODE_AUTO)) {
                    setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
                }
                // Align exposure times with the local mains waveform where the
                // HAL supports it; easing cannot hide rolling shutter bands.
                antibandingMode?.let {
                    setCaptureRequestOption(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE, it)
                }
                if (manualExposureActive && controller != null && exposureNs != null && aeModes.contains(CaptureRequest.CONTROL_AE_MODE_OFF)) {
                    setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                    setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, exposureNs)
                    setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, controller.iso)
                } else if (aeModes.contains(CaptureRequest.CONTROL_AE_MODE_ON)) {
                    setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                    centralAe?.let { setCaptureRequestOption(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(it)) }
                }

                // Focus: manual LENS_FOCUS_DISTANCE hold/glide where supported;
                // otherwise a self-recovering AF fallback (never a permanent lock).
                if (manualFocus) {
                    setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                    setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, initialDiopter)
                } else {
                    when (fallback) {
                        FocusFallback.CONTINUOUS_VIDEO -> if (afModes.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)) {
                            setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                        }
                        FocusFallback.CONTINUOUS_PICTURE -> if (afModes.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)) {
                            setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                        }
                        FocusFallback.TRIGGERED_AF -> {
                            val mode = if (afModes.contains(CaptureRequest.CONTROL_AF_MODE_AUTO)) {
                                CaptureRequest.CONTROL_AF_MODE_AUTO
                            } else if (afModes.contains(CaptureRequest.CONTROL_AF_MODE_MACRO)) {
                                CaptureRequest.CONTROL_AF_MODE_MACRO
                            } else null
                            mode?.let { setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, it) }
                        }
                        FocusFallback.FIXED_FOCUS -> Unit
                    }
                }
                if (faceDetectMode != null) {
                    setCaptureRequestOption(CaptureRequest.STATISTICS_FACE_DETECT_MODE, faceDetectMode)
                }
                setRepeatingCaptureCallback(executor, faceCallback)
            }
            future.addListener({
                runCatching { future.get() }.onFailure { Log.w(TAG, "camera2 tuning failed", it) }
                if (generation == cameraGeneration && camera === target) {
                    tunedGeneration = generation
                    requestCaptureFps()
                    if (manualExposureAvailable && SessionManager.state.value?.capturing == true) {
                        applyManualExposureModeAsync(true)
                    }
                    if (fallback == FocusFallback.TRIGGERED_AF && !manualFocus) {
                        triggerFallbackFocus(target, generation)
                    }
                }
            }, ContextCompat.getMainExecutor(appContext))
        }.onFailure {
            Log.w(TAG, "camera2 tuning unavailable", it)
            if (generation == cameraGeneration && camera === target) {
                tunedGeneration = generation
                requestCaptureFps()
                if (manualExposureAvailable && SessionManager.state.value?.capturing == true) {
                    applyManualExposureModeAsync(true)
                }
                if (fallback == FocusFallback.TRIGGERED_AF && !manualFocus) {
                    triggerFallbackFocus(target, generation)
                }
            }
        }
    }

    /**
     * Recovery-only AF fallback for lenses without manual focus control. Unlike
     * the old permanent lock this uses the default auto-cancel, and the refocus
     * decider triggers a fresh scan whenever the face changes or the picture
     * goes soft, so focus can always recover.
     */
    private fun triggerFallbackFocus(target: Camera, generation: Int) {
        if (generation != cameraGeneration || camera !== target) return
        if (tunedGeneration != generation || focusManualSupported) return
        if (focusFallbackMode != FocusFallback.TRIGGERED_AF) return
        runCatching {
            val factory = object : MeteringPointFactory() {
                override fun convertPoint(x: Float, y: Float): PointF = PointF(x, y)
            }
            val point = factory.createPoint(0.5f, 0.5f)
            val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF).build()
            val future = target.cameraControl.startFocusAndMetering(action)
            future.addListener({
                runCatching { future.get() }.onFailure { Log.w(TAG, "fallback focus failed", it) }
            }, ContextCompat.getMainExecutor(appContext))
        }.onFailure { Log.w(TAG, "fallback focus unavailable", it) }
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

    private fun onFaceObserved(box: FaceBox?, nowMs: Long, generation: Int, target: Camera) {
        if (generation != cameraGeneration || camera !== target) return
        latestFace = box
        if (!analyzerSet || tunedGeneration != generation) return
        val reason = focusDecider.onFace(box, nowMs)
        if (reason != RefocusReason.NONE) onRefocusNeeded(reason, nowMs)
    }

    /** Runs on [executor]. Decide whether/how to ease focus after a decider trigger. */
    private fun onRefocusNeeded(reason: RefocusReason, nowMs: Long) {
        val gen = cameraGeneration
        if (tunedGeneration != gen) return
        val lensMoving = focusSearch?.active == true || focusGlide?.isMoving == true
        if (!shouldStartRefocus(reason, lensMoving)) return
        if (!focusManualSupported) {
            if (focusFallbackMode == FocusFallback.TRIGGERED_AF) {
                val target = camera ?: return
                main.launch { triggerFallbackFocus(target, gen) }
            }
            return
        }
        val face = latestFace
        val estimate = face?.let {
            estimateFocusDiopters(
                face = it,
                focalLengthMm = focusFocalMm,
                sensorWidthMm = focusSensorWidthMm,
                minFocusDistance = manualMaxDiopters,
            )
        }
        val current = currentFocusDiopters
        when {
            reason == RefocusReason.FACE_CHANGED && estimate != null -> startGlide(estimate, nowMs)
            reason == RefocusReason.SOFT && estimate != null && abs(estimate - current) > 0.25f ->
                startGlide(estimate, nowMs)
            else -> startSearch(nowMs, current)
        }
    }

    private fun startGlide(targetDiopters: Float, nowMs: Long) {
        val glide = focusGlide ?: return
        focusSearch?.cancel()
        focusSearch = null
        glide.setInitial(currentFocusDiopters)
        glide.glideTo(targetDiopters)
        lastGlideAtMs = nowMs - FOCUS_STEP_MS
    }

    private fun startSearch(nowMs: Long, currentDiopters: Float) {
        focusGlide?.setInitial(currentDiopters)
        val maxD = manualMaxDiopters.coerceAtLeast(0.01f)
        val search = FocusSearch(minDiopters = 0f, maxDiopters = maxD, step = 0.25f)
        val dir = when {
            latestFace != null -> 1f
            currentDiopters <= maxD * 0.5f -> 1f
            else -> -1f
        }
        search.start(currentDiopters, dir)
        focusSearch = search
        searchNextAtMs = nowMs + FOCUS_STEP_MS * 2
    }

    /** Runs on [executor]; advances a manual focus glide/search in small steps. */
    private fun tickFocus(nowMs: Long) {
        if (tunedGeneration != cameraGeneration || !focusManualSupported) return
        val search = focusSearch
        if (search != null && search.active) {
            if (nowMs >= searchNextAtMs) {
                val next = search.next(latestSharpness)
                if (next == null) {
                    val done = search.bestPosition
                    focusSearch = null
                    focusGlide?.setInitial(done)
                    currentFocusDiopters = done
                    applyFocusDistanceAsync(done)
                } else {
                    currentFocusDiopters = next
                    focusGlide?.setInitial(next)
                    applyFocusDistanceAsync(next)
                    searchNextAtMs = nowMs + FOCUS_STEP_MS
                }
            }
            return
        }
        val glide = focusGlide ?: return
        if (glide.isMoving && nowMs - lastGlideAtMs >= FOCUS_STEP_MS) {
            lastGlideAtMs = nowMs
            val next = glide.step() ?: return
            currentFocusDiopters = next
            applyFocusDistanceAsync(next)
        }
    }

    private fun applyFocusDistanceAsync(diopters: Float) {
        val gen = cameraGeneration
        main.launch {
            val target = camera ?: return@launch
            if (gen != cameraGeneration || !focusManualSupported) return@launch
            runCatching {
                val future = target.cameraControl.applyCamera2InteropAsync {
                    setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                    setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, diopters)
                }
                future.addListener({
                    runCatching { future.get() }.onFailure { Log.w(TAG, "focus glide failed", it) }
                }, ContextCompat.getMainExecutor(appContext))
            }.onFailure { Log.w(TAG, "focus glide unavailable", it) }
        }
    }

    /** Switches manual short-exposure on only while recording; preview stays AUTO. */
    private fun applyManualExposureModeAsync(enable: Boolean) {
        val gen = cameraGeneration
        main.launch {
            val target = camera ?: return@launch
            if (gen != cameraGeneration || !manualExposureAvailable) return@launch
            val controller = exposureController ?: return@launch
            val exposureNs = manualExposureNs
            if (exposureNs <= 0L) return@launch
            if (enable && SessionManager.state.value?.capturing != true) return@launch
            val wasActive = manualExposureActive
            if (enable && (wasActive || manualModePending)) return@launch
            if (enable && lastAutoExposure?.third != gen) {
                awaitingAutoExposureSeed = true
                return@launch
            }
            awaitingAutoExposureSeed = false
            if (enable) {
                val auto = lastAutoExposure ?: return@launch
                val neededIso = auto.first.toDouble() * auto.second / exposureNs
                if (neededIso < manualExposureIsoMin || neededIso > manualExposureIsoMax) {
                    // Fixed shutter cannot match the auto frame. Keep auto exposure.
                    return@launch
                }
            }
            manualExposureActive = false
            // Keep the adapted ISO through pause/resume; resetting to the
            // sensor floor here restarted every stretch with dark frames.
            if (enable) {
                if (!wasActive) {
                    lastAutoExposure?.takeIf { it.third == gen }?.let {
                        controller.seedFromAuto(it.first, it.second, exposureNs)
                    }
                }
                controller.onCaptureResumed()
            }
            manualIsoRequestSeq++
            val modeSeq = manualIsoRequestSeq
            manualIsoPending = false
            manualModePending = enable
            runCatching {
                val future = target.cameraControl.applyCamera2InteropAsync {
                    if (enable) {
                        setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                        setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, exposureNs)
                        setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, controller.iso)
                    } else {
                        setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                        clearCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME)
                        clearCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY)
                    }
                }
                future.addListener({
                    val result = runCatching { future.get() }
                    if (gen == cameraGeneration && modeSeq == manualIsoRequestSeq) {
                        manualModePending = false
                        manualExposureActive = enable && result.isSuccess && SessionManager.state.value?.capturing == true
                        if (result.isFailure && enable) applyManualExposureModeAsync(false)
                    }
                    result.onFailure { Log.w(TAG, "exposure mode update failed", it) }
                }, ContextCompat.getMainExecutor(appContext))
            }.onFailure {
                manualModePending = false
                manualExposureActive = false
                Log.w(TAG, "exposure mode unavailable", it)
                if (enable) applyManualExposureModeAsync(false)
            }
        }
    }

    private fun applyManualIsoAsync(iso: Int, seq: Int) {
        val gen = cameraGeneration
        main.launch {
            if (gen != cameraGeneration || !manualExposureActive) {
                if (seq == manualIsoRequestSeq) manualIsoPending = false
                return@launch
            }
            val target = camera
            if (target == null) {
                if (seq == manualIsoRequestSeq) manualIsoPending = false
                return@launch
            }
            runCatching {
                val future = target.cameraControl.applyCamera2InteropAsync {
                    if (seq == manualIsoRequestSeq && manualExposureActive) {
                        setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, iso)
                        setCaptureRequestOption(
                            CaptureRequest.SENSOR_EXPOSURE_TIME,
                            manualExposureNs,
                        )
                    }
                }
                future.addListener({
                    runCatching { future.get() }.onFailure { Log.w(TAG, "manual iso update failed", it) }
                    if (seq == manualIsoRequestSeq) manualIsoPending = false
                }, ContextCompat.getMainExecutor(appContext))
            }.onFailure {
                Log.w(TAG, "manual iso unavailable", it)
                if (seq == manualIsoRequestSeq) manualIsoPending = false
            }
        }
    }

    private data class ProxyStats(val sharpness: Float, val luma: Float)

    /**
     * Cheap sampled luma statistics straight from the proxy Y plane: sharpness
     * (Laplacian) and mean luma for short-exposure ISO control. Does not copy
     * or transform the frame.
     */
    private fun sampleProxy(proxy: ImageProxy): ProxyStats {
        if (proxy.format != ImageFormat.YUV_420_888) return ProxyStats(0f, 128f)
        val w = proxy.width
        val h = proxy.height
        if (w < 3 || h < 3) return ProxyStats(0f, 128f)
        val yP = runCatching { proxy.planes[0] }.getOrNull() ?: return ProxyStats(0f, 128f)
        val buf = yP.buffer
        val row = yP.rowStride
        val pix = yP.pixelStride
        val limit = buf.limit()
        val step = (minOf(w, h) / 180).coerceIn(2, 8)
        var lapSum = 0L
        var count = 0
        var lumaSum = 0L
        var yy = step
        while (yy < h - 1) {
            val rowOff = yy * row
            val upOff = (yy - 1) * row
            val downOff = (yy + 1) * row
            var xx = step
            while (xx < w - 1) {
                val i = rowOff + xx * pix
                if (i < limit) {
                    val c = buf.get(i).toInt() and 0xFF
                    val il = rowOff + (xx - 1) * pix
                    val ir = rowOff + (xx + 1) * pix
                    val iu = upOff + xx * pix
                    val id = downOff + xx * pix
                    if (il < limit && ir < limit && iu < limit && id < limit) {
                        val l = buf.get(il).toInt() and 0xFF
                        val r = buf.get(ir).toInt() and 0xFF
                        val u = buf.get(iu).toInt() and 0xFF
                        val d = buf.get(id).toInt() and 0xFF
                        lapSum += abs(4 * c - l - r - u - d)
                        lumaSum += c
                        count++
                    }
                }
                xx += step
            }
            yy += step
        }
        val luma = if (count > 0) lumaSum.toFloat() / count else 128f
        val sharpness = if (count > 0) (lapSum.toFloat() / count) / max(luma, 8f) else 0f
        return ProxyStats(sharpness, luma)
    }

    /**
     * Runs on [executor]. Keeps the sharpest single frame from the short burst
     * in each save window (raw capture-resolution NV21, copied only when a new
     * best appears). At the window boundary that one frame is rotated/mirrored
     * and area-downsampled to the 1080p output, then tone-eased and encoded.
     */
    private fun onFrame(proxy: ImageProxy) {
        try {
            processFrame(proxy)
        } catch (t: Throwable) {
            Log.w(TAG, "frame processing failed", t)
            runCatching { proxy.close() }
        }
    }

    private fun processFrame(proxy: ImageProxy) {
        val enc = encoder
        if (enc == null) {
            proxy.close()
            return
        }
        val w = enc.width
        val h = enc.height
        val now = SystemClock.elapsedRealtime()

        val firstWindow = lastFrameAtMs == 0L
        val intervalMs = TimelapsePacing.intervalMs(pace.level, speed)
        val boundary = !firstWindow && now - lastFrameAtMs >= intervalMs
        // A boundary frame starts the next burst unless the window was sparse
        // and it is rendered directly; both paths return before accumulation.
        val directRender = firstWindow || (boundary && burstCount == 0)
        val wantsCandidateStats = !directRender &&
            (boundary || burstCount < MAX_BURST_FRAMES)
        val focusDue = tunedGeneration == cameraGeneration && analyzerSet &&
            now - lastFocusSampleMs >= FOCUS_SAMPLE_MS
        val exposureDue = manualExposureActive && !manualIsoPending &&
            now - lastExposureSampleMs >= EXPOSURE_SAMPLE_MS
        // Burst candidates are scored on every frame; once the burst is full,
        // only refresh proxy stats at the focus/exposure cadence instead of
        // scanning every 30 fps frame that will be closed unread.
        val stats = if (wantsCandidateStats || focusDue || exposureDue) {
            sampleProxy(proxy)
        } else null

        if (tunedGeneration == cameraGeneration && analyzerSet) {
            if (focusDue && stats != null) {
                lastFocusSampleMs = now
                latestSharpness = stats.sharpness
                if (stats.sharpness > 0f) {
                    val reason = focusDecider.onSharpness(stats.sharpness, now)
                    if (reason != RefocusReason.NONE) onRefocusNeeded(reason, now)
                }
            }
            tickFocus(now)
        }
        if (manualExposureActive && stats != null && exposureDue) {
            lastExposureSampleMs = now
            val ctrl = exposureController
            if (ctrl != null) {
                val iso = ctrl.update(stats.luma, now, EXPOSURE_SAMPLE_MS)
                if (ctrl.wantsAutoFallback) {
                    // Fixed shutter + ISO bounds cannot expose this scene even
                    // after a sustained saturation period: hand both preview
                    // and recording back to auto exposure.
                    manualExposureActive = false
                    manualIsoRequestSeq++
                    manualIsoPending = false
                    Log.i(TAG, "manual exposure saturated; switching to auto")
                    applyManualExposureModeAsync(false)
                } else if (iso != null) {
                    val seq = manualIsoRequestSeq + 1
                    manualIsoRequestSeq = seq
                    manualIsoPending = true
                    applyManualIsoAsync(iso, seq)
                }
            }
        }

        if (boundary) {
            val hadFrames = burstCount > 0
            if (hadFrames) flushBurstToEncoder(enc, w, h)
            resetBurst()
            lastFrameAtMs = now
            if (!hadFrames) {
                // Sparse stream: save this frame directly, like the old path.
                val frame = renderOutput(proxy, w, h) ?: return
                emitFrame(enc, frame, w, h)
                maybeThin()
                return
            }
            // May swap the encoder; this frame only starts the next burst.
            maybeThin()
        }
        if (firstWindow) {
            lastFrameAtMs = now
            val frame = renderOutput(proxy, w, h) ?: return
            emitFrame(enc, frame, w, h)
            maybeThin()
            return
        }
        if (burstCount >= MAX_BURST_FRAMES) {
            proxy.close()
            return
        }
        accumulateBurstProxy(proxy, w, h, stats ?: sampleProxy(proxy))
    }

    /** Copies [proxy]'s Y/U/V planes into compact NV21; always closes [proxy] in caller. */
    private fun copyProxyToNv21(proxy: ImageProxy, out: ByteArray): Boolean {
        val w = proxy.width
        val h = proxy.height
        val size = w * h * 3 / 2
        if (w <= 1 || h <= 1 || out.size < size) return false
        val planes = proxy.planes
        val yP = planes[0]
        val uP = planes[1]
        val vP = planes[2]
        val yBuf = yP.buffer
        val uBuf = uP.buffer
        val vBuf = vP.buffer
        val yRow = yP.rowStride
        val uRow = uP.rowStride
        val vRow = vP.rowStride
        val yPix = yP.pixelStride
        val uPix = uP.pixelStride
        val vPix = vP.pixelStride
        if (yPix == 1) {
            // Bulk copy each luma row; a per-pixel ByteBuffer.get across a
            // 1440p frame is a major single-thread heat source at 30 fps.
            val dup = yBuf.duplicate()
            for (y in 0 until h) {
                dup.position(y * yRow)
                dup.get(out, y * w, w)
            }
        } else {
            for (y in 0 until h) {
                val srcRow = y * yRow
                val dstRow = y * w
                for (x in 0 until w) {
                    out[dstRow + x] = yBuf.get(srcRow + x * yPix)
                }
            }
        }
        val ySize = w * h
        val cw = w / 2
        val ch = h / 2
        if (cw > 0 && ch > 0 && uPix > 0 && vPix > 0) {
            // Bulk-copy each U/V row into reusable scratch, then interleave
            // into NV21. Preserves the same V-U byte order as the pixel loop
            // but avoids ~1M per-pixel ByteBuffer.get calls per full frame.
            val uSpan = (cw - 1) * uPix + 1
            val vSpan = (cw - 1) * vPix + 1
            val uRowBuf = chromaScratchU?.takeIf { it.size >= uSpan }
                ?: ByteArray(uSpan).also { chromaScratchU = it }
            val vRowBuf = chromaScratchV?.takeIf { it.size >= vSpan }
                ?: ByteArray(vSpan).also { chromaScratchV = it }
            val uDup = uBuf.duplicate()
            val vDup = vBuf.duplicate()
            for (cy in 0 until ch) {
                uDup.position(cy * uRow)
                vDup.position(cy * vRow)
                uDup.get(uRowBuf, 0, uSpan)
                vDup.get(vRowBuf, 0, vSpan)
                val dstRow = ySize + cy * w
                for (cx in 0 until cw) {
                    out[dstRow + cx * 2] = vRowBuf[cx * vPix]
                    out[dstRow + cx * 2 + 1] = uRowBuf[cx * uPix]
                }
            }
        }
        return true
    }

    /** Runs on [executor]. Copies the frame only when it is the new sharpest. */
    private fun accumulateBurstProxy(proxy: ImageProxy, w: Int, h: Int, stats: ProxyStats) {
        try {
            if (burstCount == 0 || stats.sharpness > burstBestSharpness) {
                val srcW = proxy.width
                val srcH = proxy.height
                val rawSize = srcW * srcH * 3 / 2
                val best = rawBest?.takeIf { it.size == rawSize }
                    ?: ByteArray(rawSize).also { rawBest = it }
                if (copyProxyToNv21(proxy, best)) {
                    rawBestWidth = srcW
                    rawBestHeight = srcH
                    rawBestRotation = proxy.imageInfo.rotationDegrees
                    burstBestSharpness = stats.sharpness
                }
            }
            burstCount++
        } catch (t: Throwable) {
            Log.w(TAG, "burst frame failed", t)
        } finally {
            runCatching { proxy.close() }
        }
    }

    /** Transforms [proxy] (a kept frame) into the 1080p output NV21. Closes [proxy]. */
    private fun renderOutput(proxy: ImageProxy, w: Int, h: Int): ByteArray? {
        val srcW = proxy.width
        val srcH = proxy.height
        val rawSize = srcW * srcH * 3 / 2
        val raw = rawBest?.takeIf { it.size == rawSize }
            ?: ByteArray(rawSize).also { rawBest = it }
        return try {
            if (proxy.format != ImageFormat.YUV_420_888 || srcW <= 1 || srcH <= 1) {
                Log.w(TAG, "unexpected analysis format ${proxy.format}")
                null
            } else if (!copyProxyToNv21(proxy, raw)) {
                null
            } else {
                val size = w * h * 3 / 2
                val out = outFrame?.takeIf { it.size == size }
                    ?: ByteArray(size).also { outFrame = it }
                val encodeRotation = encodeRotationDegrees(
                    front = mirrorFrames,
                    rotationDegrees = proxy.imageInfo.rotationDegrees,
                    sessionStartOrientation = sessionStartOrientation,
                )
                transformNv21(raw, srcW, srcH, encodeRotation, mirrorFrames, w, h, out)
                out
            }
        } catch (t: Throwable) {
            Log.w(TAG, "frame transform failed", t)
            null
        } finally {
            runCatching { proxy.close() }
        }
    }

    /** Emits the sharpest captured frame of the finished window, if any. */
    private fun flushBurstToEncoder(enc: TimelapseEncoder, w: Int, h: Int) {
        val raw = rawBest ?: return
        if (burstCount <= 0 || rawBestWidth <= 1 || rawBestHeight <= 1) return
        val size = w * h * 3 / 2
        val out = outFrame?.takeIf { it.size == size }
            ?: ByteArray(size).also { outFrame = it }
        try {
            val encodeRotation = encodeRotationDegrees(
                front = mirrorFrames,
                rotationDegrees = rawBestRotation,
                sessionStartOrientation = sessionStartOrientation,
            )
            transformNv21(raw, rawBestWidth, rawBestHeight, encodeRotation, mirrorFrames, w, h, out)
            emitFrame(enc, out, w, h)
        } catch (t: Throwable) {
            Log.w(TAG, "kept frame transform failed", t)
        }
    }

    private fun resetBurst() {
        burstCount = 0
        burstBestSharpness = -1f
        rawBestWidth = 0
        rawBestHeight = 0
    }

    /**
     * Tone-eases and encodes one finished frame. Brightness/WB correction is
     * computed per encoded frame (1/30 s of final video), so changes fade over
     * video time regardless of the grown capture interval.
     */
    private fun emitFrame(enc: TimelapseEncoder, frame: ByteArray, w: Int, h: Int) {
        val tone = measureFrameTone(frame, w, h, step = 4)
        val correction = toneEasing.update(tone)
        if (!correction.isIdentity) applyToneCorrection(frame, w, h, correction)
        runCatching { enc.addFrame(frame) }.onFailure { Log.w(TAG, "encode failed", it) }
        val size = w * h * 3 / 2
        val last = lastFrameYuv?.takeIf { it.size == size }
            ?: ByteArray(size).also { lastFrameYuv = it }
        if (frame.size >= size) System.arraycopy(frame, 0, last, 0, size)
        lastFrameWidth = w
        lastFrameHeight = h
    }
}
