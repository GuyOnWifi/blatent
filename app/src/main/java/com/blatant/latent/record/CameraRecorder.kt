package com.blatant.latent.record

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.SystemClock
import android.util.Log
import android.util.Size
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
import kotlin.math.max

/** What a finished recording left on disk. Either may be missing. */
data class RecordedMedia(val videoPath: String?, val thumbnailPath: String?)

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
    private var camera: Camera? = null
    private var zoomObserved: Camera? = null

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
    private var encoderFile: File? = null
    private var encoderSessionId: String? = null
    private var trackedSessionId: String? = null
    private val completedSegments = mutableListOf<File>()
    private var partSeq = 2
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

    /** Picks a zoom ratio, snapped into the range this lens actually supports. Main thread. */
    fun setZoom(requested: Float) {
        val zs = camera?.cameraInfo?.zoomState?.value
        val min = zs?.minZoomRatio ?: _zoom.value.minRatio
        val max = zs?.maxZoomRatio ?: _zoom.value.maxRatio
        val ratio = requested.coerceIn(min, max)
        _zoom.value = ZoomInfo(ratio, min, max)
        camera?.cameraControl?.let { ctrl ->
            runCatching { ctrl.setZoomRatio(ratio) }
        }
    }

    /** Back to 1.0× (or the closest this lens allows). Main thread. */
    private fun resetZoom() {
        setZoom(1f)
    }

    /** Re-checks camera permission after the system dialog. Main thread. */
    fun onPermissionChanged() = refresh()

    /** Opens a fresh timelapse file for [sessionId]. Frames flow while the session runs. */
    fun beginSession(sessionId: String, resetZoom: Boolean = true) {
        val file = sessionFile(sessionId, "mp4")
        executor.execute {
            encoder?.abandon()
            if (trackedSessionId != sessionId) {
                trackedSessionId = sessionId
                completedSegments.clear()
                partSeq = 2
            }
            // After a camera-off pause the first segment already owns the final
            // path, so the next stretch records into its own part and gets merged
            // when the session ends.
            val target = if (completedSegments.isEmpty()) file
            else sessionFile(sessionId, "part${partSeq++}.mp4")
            encoder = TimelapseEncoder(target)
            encoderFile = target
            encoderSessionId = sessionId
            lastFrameAtMs = 0L // first frame right away, so even short sessions get a picture
            lastFrame?.recycle()
            lastFrame = null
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
        executor.execute {
            if (encoderSessionId != sessionId) return@execute
            val enc = encoder ?: return@execute
            val file = encoderFile ?: sessionFile(sessionId, "mp4")
            encoder = null
            encoderFile = null
            val hasVideo = enc.finish()
            if (hasVideo) {
                completedSegments.add(file)
            } else if (file != sessionFile(sessionId, "mp4")) {
                file.delete()
            }
        }
        main.launch { refresh() }
    }

    /**
     * Closes the timelapse and writes the thumbnail. Suspends while the
     * encoder flushes; safe to call even if the camera never opened.
     */
    suspend fun endSession(sessionId: String): RecordedMedia = withContext(encoderDispatcher) {
        val final = sessionFile(sessionId, "mp4")
        if (encoderSessionId == sessionId || trackedSessionId == sessionId) {
            encoder?.let { enc ->
                val file = encoderFile ?: final
                encoder = null
                encoderFile = null
                if (enc.finish()) completedSegments.add(file)
            }
            encoder = null
            encoderFile = null
            encoderSessionId = null
            trackedSessionId = null
        }
        val parts = completedSegments.toList()
        completedSegments.clear()
        partSeq = 2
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
        val thumb = lastFrame?.let { frame ->
            val file = sessionFile(sessionId, "jpg")
            runCatching {
                file.outputStream().use { frame.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                file.absolutePath
            }.getOrNull()
        }
        lastFrame?.recycle()
        lastFrame = null
        RecordedMedia(videoPath, thumb)
    }.also { withContext(Dispatchers.Main) { refresh() } }

    /** Throws the recording away, files and all. */
    fun abandonSession() {
        executor.execute {
            encoder?.abandon()
            encoder = null
            encoderFile = null
            completedSegments.forEach { it.delete() }
            completedSegments.clear()
            (encoderSessionId ?: trackedSessionId)?.let {
                sessionFile(it, "jpg").delete()
                sessionFile(it, "mp4").delete()
            }
            trackedSessionId = null
            partSeq = 2
            encoderSessionId = null
            lastFrame?.recycle()
            lastFrame = null
        }
        main.launch { refresh() }
    }

    private fun sessionFile(id: String, ext: String) =
        File(File(appContext.filesDir, "sessions"), "$id.$ext")

    /**
     * Stitches the segments recorded around a mid-session camera-off pause into
     * [out], reusing the sample timestamps with a frame-sized gap between
     * segments so playback is seamless. Runs on the encoder thread.
     */
    private fun concatMp4(parts: List<File>, out: File): Boolean {
        val tmp = File(out.parentFile, out.name + ".merge")
        if (tmp.exists()) tmp.delete()
        val extractors = mutableListOf<MediaExtractor>()
        var muxer: MediaMuxer? = null
        var started = false
        return try {
            var format: MediaFormat? = null
            for (part in parts) {
                if (!part.exists() || part.length() == 0L) continue
                val ex = MediaExtractor()
                runCatching { ex.setDataSource(part.absolutePath) }.onFailure {
                    ex.release(); continue
                }
                val track = (0 until ex.trackCount).firstOrNull { i ->
                    ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
                }
                if (track == null) {
                    ex.release()
                    continue
                }
                ex.selectTrack(track)
                if (format == null) format = ex.getTrackFormat(track)
                extractors.add(ex)
            }
            val videoFormat = format ?: return false
            val m = MediaMuxer(tmp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = m
            val outTrack = m.addTrack(videoFormat)
            m.start()
            started = true
            val buffer = ByteBuffer.allocate(4 * 1024 * 1024)
            val info = MediaCodec.BufferInfo()
            var offsetUs = 0L
            var wroteAny = false
            for (ex in extractors) {
                var maxPts = -1L
                while (true) {
                    val size = ex.readSampleData(buffer, 0)
                    if (size < 0) break
                    val pts = ex.sampleTime.coerceAtLeast(0L)
                    info.offset = 0
                    info.size = size
                    info.presentationTimeUs = offsetUs + pts
                    info.flags = if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else 0
                    m.writeSampleData(outTrack, buffer, info)
                    wroteAny = true
                    if (pts > maxPts) maxPts = pts
                    ex.advance()
                }
                if (maxPts >= 0) offsetUs += maxPts + 33_333L // one 30fps frame
            }
            m.stop()
            started = false
            m.release()
            muxer = null
            if (!wroteAny) {
                tmp.delete()
                return false
            }
            if (out.exists()) out.delete()
            val renamed = tmp.renameTo(out)
            if (!renamed) tmp.delete()
            renamed
        } catch (t: Throwable) {
            Log.w(TAG, "timelapse merge failed", t)
            false
        } finally {
            if (started) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            extractors.forEach { runCatching { it.release() } }
            if (tmp.exists()) tmp.delete()
        }
    }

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
                    val ratio = _zoom.value.ratio.coerceIn(min, max)
                    _zoom.value = ZoomInfo(ratio, min, max)
                }
                val info = _zoom.value
                runCatching { newCamera.cameraControl.setZoomRatio(info.clamp(info.ratio)) }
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
