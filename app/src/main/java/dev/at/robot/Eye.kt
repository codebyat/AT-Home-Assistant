package dev.at.robot

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.Surface
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/* AT's sight: the Echo's front camera, only while she is asked to look (and the shutter is open).
 * Streams hardware-accelerated preview straight to a TextureView Surface (~24-30 fps, ~0% CPU),
 * while ImageReader compresses one small <=480x360 JPEG every 700 ms for Gemini Live. */
class Eye(private val c: Context) {
    private val TAG = "AT"
    private var thread: HandlerThread? = null
    private var h: Handler? = null
    private var cam: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    @Volatile private var previewSurface: Surface? = null
    @Volatile var open = false; private set
    @Volatile private var opening = false
    @Volatile private var closedLatch: CountDownLatch? = null
    @Volatile private var onFrame: ((ByteArray) -> Unit)? = null
    @Volatile private var firstFrame: ((ByteArray?) -> Unit)? = null
    private var lastJpeg = 0L
    private var w = 0; private var hgt = 0
    private var jpegQuality = 70
    private var nv21: ByteArray? = null

    val busy: Boolean get() = open || opening || cam != null

    fun allowed() = c.checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    fun setPreviewSurface(surface: Surface?) {
        val changed = previewSurface !== surface
        previewSurface = surface
        if (!changed || !open) return
        val hh = h ?: return
        hh.post { configureSession() }
    }

    @SuppressLint("MissingPermission")
    fun start(frame: (ByteArray) -> Unit, first: (ByteArray?) -> Unit, preview: Surface? = Bus.cameraSurface, highRes: Boolean = false) {
        onFrame = frame
        firstFrame = first
        previewSurface = preview
        if (open || opening) {
            h?.post { configureSession() }
            return
        }
        if (!allowed()) { Log.w(TAG, "eye: no camera permission"); done(null); return }
        opening = true
        closedLatch = CountDownLatch(1)
        val t = HandlerThread("at-eye", Process.THREAD_PRIORITY_BACKGROUND).also { it.start() }; thread = t
        val hh = Handler(t.looper); h = hh
        val cm = c.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = cm.cameraIdList.firstOrNull() ?: run { opening = false; closedLatch?.countDown(); done(null); return }
        val sizes = cm.getCameraCharacteristics(id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(ImageFormat.YUV_420_888)
        val maxW = if (highRes) 1280 else 480
        val maxH = if (highRes) 720 else 360
        val size = sizes?.filter { it.width <= maxW && it.height <= maxH }?.maxByOrNull { it.width * it.height }
            ?: sizes?.minByOrNull { it.width * it.height } ?: Size(320, 240)
        w = size.width; hgt = size.height
        jpegQuality = if (highRes) 86 else 70
        val r = ImageReader.newInstance(w, hgt, ImageFormat.YUV_420_888, 2); reader = r
        r.setOnImageAvailableListener({ ir ->
            val img = ir.acquireLatestImage() ?: return@setOnImageAvailableListener
            try { frame(img) } catch (e: Exception) { Log.w(TAG, "eye: frame ${e.message}") } finally { img.close() }
        }, hh)
        hh.postDelayed({ if (firstFrame != null) { Log.w(TAG, "eye: no picture in 4 s"); done(null) } }, 4000)
        try {
            cm.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    if (!opening) {
                        try { d.close() } catch (_: Exception) { closedLatch?.countDown() }
                        return
                    }
                    opening = false; cam = d; open = true
                    Log.i(TAG, "eye: open (${w}x$hgt preview, hw=${previewSurface != null})")
                    configureSession()
                }
                override fun onClosed(d: CameraDevice) {
                    closedLatch?.countDown()
                    if (!open && !opening) {
                        thread?.quitSafely(); thread = null; h = null
                    }
                }
                override fun onDisconnected(d: CameraDevice) {
                    try { d.close() } catch (_: Exception) {}
                    closedLatch?.countDown()
                    stop()
                }
                override fun onError(d: CameraDevice, e: Int) {
                    Log.w(TAG, "eye: error $e")
                    try { d.close() } catch (_: Exception) {}
                    closedLatch?.countDown()
                    done(null); stop()
                }
            }, hh)
        } catch (e: Exception) {
            opening = false; closedLatch?.countDown()
            Log.w(TAG, "eye: ${e.message}"); done(null)
        }
    }

    private fun configureSession() {
        val d = cam ?: return
        val r = reader ?: return
        val hh = h ?: return
        try { session?.close() } catch (_: Exception) {}
        session = null
        val surf = previewSurface?.takeIf { it.isValid }
        val targets = if (surf != null) listOf(r.surface, surf) else listOf(r.surface)
        try {
            @Suppress("DEPRECATION")
            d.createCaptureSession(targets, object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    session = s
                    try {
                        val req = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                            addTarget(r.surface)
                            if (surf != null && surf.isValid) addTarget(surf)
                            set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                        }.build()
                        s.setRepeatingRequest(req, null, hh)
                    } catch (e: Exception) { Log.w(TAG, "eye: preview ${e.message}"); done(null) }
                }
                override fun onConfigureFailed(s: CameraCaptureSession) {
                    // Fallback to ImageReader only if Surface target was rejected
                    if (surf != null) {
                        previewSurface = null
                        configureSession()
                    } else {
                        Log.w(TAG, "eye: session failed"); done(null)
                    }
                }
            }, hh)
        } catch (e: Exception) { Log.w(TAG, "eye: session cfg ${e.message}"); done(null) }
    }

    private fun frame(img: Image) {
        val now = SystemClock.uptimeMillis()
        val wantJpeg = firstFrame != null || now - lastJpeg >= 700L
        if (!wantJpeg) return
        lastJpeg = now
        val yuv = toNv21(img)
        val o = ByteArrayOutputStream(if (jpegQuality > 75) 64_000 else 24_000)
        YuvImage(yuv, ImageFormat.NV21, w, hgt, null).compressToJpeg(Rect(0, 0, w, hgt), jpegQuality, o)
        val b = o.toByteArray()
        done(b)
        onFrame?.invoke(b)
    }

    /* YUV_420_888 to NV21 into one reused array */
    private fun toNv21(img: Image): ByteArray {
        val out = nv21?.takeIf { it.size == w * hgt * 3 / 2 } ?: ByteArray(w * hgt * 3 / 2).also { nv21 = it }
        val y = img.planes[0]; val u = img.planes[1]; val v = img.planes[2]
        val yb = y.buffer; val ys = y.rowStride
        var o = 0
        for (row in 0 until hgt) { yb.position(row * ys); yb.get(out, o, w); o += w }
        val ub = u.buffer; val vb = v.buffer; val cs = u.rowStride; val ps = u.pixelStride
        for (row in 0 until hgt / 2) for (col in 0 until w / 2) {
            val i = row * cs + col * ps
            out[o++] = if (i < vb.limit()) vb.get(i) else -128
            out[o++] = if (i < ub.limit()) ub.get(i) else -128
        }
        return out
    }

    private fun done(b: ByteArray?) { val f = firstFrame; firstFrame = null; f?.invoke(b) }

    fun stop() {
        val hadCam = cam != null
        val t = thread
        if (!open && !opening && !hadCam && t == null) return
        opening = false; open = false; onFrame = null
        try { session?.close() } catch (_: Exception) {}
        try { cam?.close() } catch (_: Exception) {}
        try { reader?.close() } catch (_: Exception) {}
        session = null; cam = null; reader = null
        if (!hadCam) {
            closedLatch?.countDown()
            t?.quitSafely(); thread = null; h = null
        } else if (t != null) {
            // Keep HandlerThread alive briefly so CameraDevice.StateCallback.onClosed fires cleanly
            h?.postDelayed({
                closedLatch?.countDown()
                if (!open && !opening) { t.quitSafely(); if (thread === t) { thread = null; h = null } }
            }, 400L)
        }
        Log.i(TAG, "eye: closed")
    }

    /* Captures one sharp 720p frame for document/homework/label reading and closes Camera2 immediately. */
    fun snapHighRes(timeoutMs: Long = 4000L): ByteArray? {
        if (!allowed()) return null
        stopAndWait()
        val latch = CountDownLatch(1)
        var shot: ByteArray? = null
        start(frame = {}, first = { b -> shot = b; latch.countDown() }, preview = null, highRes = true)
        try { latch.await(timeoutMs, TimeUnit.MILLISECONDS) } catch (_: Exception) {}
        stopAndWait(800L)
        return shot
    }

    /* Ensures the Camera2 device has finished closing before another consumer (e.g. SIP video) opens it. */
    fun stopAndWait(timeoutMs: Long = 900L) {
        val latch = closedLatch
        val wasBusy = busy
        stop()
        if (wasBusy && latch != null && Looper.myLooper() != h?.looper) {
            try { latch.await(timeoutMs, TimeUnit.MILLISECONDS) } catch (_: Exception) {}
        }
    }
}
