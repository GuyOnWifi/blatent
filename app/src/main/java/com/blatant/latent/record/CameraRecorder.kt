package com.blatant.latent.record

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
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
import java.util.concurrent.Executors
import kotlin.math.max

/** What a finished recording left on disk. Either may be missing. */
data class RecordedMedia(val videoPath: String?, val thumbnailPath: String?)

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
 * every couple of seconds and feed to [TimelapseEncoder].
 */
object CameraRecorder {

    private const val TAG = "CameraRecorder"

    /** At 1x we keep one frame every 2.5 seconds; 30 fps playback makes that 75x real time. */
    private const val BASE_INTERVAL_MS = 2_500L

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

    private val _front = MutableStateFlow(true)
    /** true for the selfie lens, the default: Latent films you working. */
    val front: StateFlow<Boolean> = _front.asStateFlow()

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
        .build()

    private val analysis = ImageAnalysis.Builder()
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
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
    private var encoder: TimelapseEncoder? = null
    private var encoderSessionId: String? = null
    private var lastFrameAtMs = 0L
    private var lastFrame: Bitmap? = null
    @Volatile private var intervalMs = BASE_INTERVAL_MS
    @Volatile private var mirrorFrames = true

    private var initialized = false

    /** Idempotent. Call with any context; we keep the application one. */
    fun init(context: Context) {
        if (initialized) return
        initialized = true
        appContext = context.applicationContext
        owner.registry.currentState = Lifecycle.State.CREATED

        main.launch {
            // higher speed = fewer frames per real second = a faster timelapse
            Prefs.speed.collect { s -> intervalMs = (BASE_INTERVAL_MS * s.coerceIn(0.25f, 8f)).toLong() }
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

    /** Re-checks camera permission after the system dialog. Main thread. */
    fun onPermissionChanged() = refresh()

    /** Opens a fresh timelapse file for [sessionId]. Frames flow while the session runs. */
    fun beginSession(sessionId: String) {
        val file = sessionFile(sessionId, "mp4")
        executor.execute {
            encoder?.abandon()
            encoder = TimelapseEncoder(file)
            encoderSessionId = sessionId
            lastFrameAtMs = 0L // first frame right away, so even short sessions get a picture
            lastFrame?.recycle()
            lastFrame = null
        }
        main.launch { refresh() }
    }

    /**
     * Closes the timelapse and writes the thumbnail. Suspends while the
     * encoder flushes; safe to call even if the camera never opened.
     */
    suspend fun endSession(sessionId: String): RecordedMedia = withContext(encoderDispatcher) {
        val enc = encoder.takeIf { encoderSessionId == sessionId }
            ?: return@withContext RecordedMedia(null, null)
        encoder = null
        encoderSessionId = null
        val video = sessionFile(sessionId, "mp4")
        val hasVideo = enc.finish()
        val thumb = lastFrame?.let { frame ->
            val file = sessionFile(sessionId, "jpg")
            runCatching {
                file.outputStream().use { frame.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                file.absolutePath
            }.getOrNull()
        }
        lastFrame?.recycle()
        lastFrame = null
        RecordedMedia(if (hasVideo) video.absolutePath else null, thumb)
    }.also { withContext(Dispatchers.Main) { refresh() } }

    /** Throws the recording away, files and all. */
    fun abandonSession() {
        executor.execute {
            encoder?.abandon()
            encoderSessionId?.let { sessionFile(it, "jpg").delete() }
            encoder = null
            encoderSessionId = null
            lastFrame?.recycle()
            lastFrame = null
        }
        main.launch { refresh() }
    }

    private fun sessionFile(id: String, ext: String) =
        File(File(appContext.filesDir, "sessions"), "$id.$ext")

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
            p.unbindAll()
            analyzerSet = false
            val selector = if (wantFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            owner.registry.currentState = Lifecycle.State.RESUMED
            bound = runCatching {
                p.bindToLifecycle(owner, selector, preview, analysis)
                true
            }.onFailure { Log.w(TAG, "bind failed", it) }.getOrDefault(false)
            boundFront = if (bound) wantFront else null
            mirrorFrames = wantFront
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

    /** Runs on [executor]. Keeps one frame every [intervalMs] and drops the rest. */
    private fun onFrame(proxy: ImageProxy) {
        val enc = encoder
        val now = SystemClock.elapsedRealtime()
        if (enc == null || (lastFrameAtMs != 0L && now - lastFrameAtMs < intervalMs)) {
            proxy.close()
            return
        }
        lastFrameAtMs = now
        val frame = try {
            val raw = proxy.toBitmap()
            val rotation = proxy.imageInfo.rotationDegrees
            fit(raw, rotation, mirrorFrames, enc.width, enc.height).also { raw.recycle() }
        } catch (t: Throwable) {
            Log.w(TAG, "frame grab failed", t)
            null
        } finally {
            proxy.close()
        }
        frame ?: return
        runCatching { enc.addFrame(frame) }.onFailure { Log.w(TAG, "encode failed", it) }
        lastFrame?.recycle()
        lastFrame = frame
    }

    /**
     * Rotates the sensor frame upright, mirrors the selfie lens (so the video
     * looks like the preview did), and center-crops it to fill [w] x [h].
     */
    private fun fit(src: Bitmap, rotation: Int, mirror: Boolean, w: Int, h: Int): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val turned = rotation % 180 != 0
        val rw = if (turned) src.height else src.width
        val rh = if (turned) src.width else src.height
        val scale = max(w.toFloat() / rw, h.toFloat() / rh)
        val m = Matrix().apply {
            postTranslate(-src.width / 2f, -src.height / 2f)
            postRotate(rotation.toFloat())
            if (mirror) postScale(-1f, 1f)
            postScale(scale, scale)
            postTranslate(w / 2f, h / 2f)
        }
        Canvas(out).drawBitmap(src, m, Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }
}
