package io.github.yojen7.permafrost.core.qr

import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import android.view.TextureView
import io.github.yojen7.permafrost.core.qr.zxing.decoder.QrDecoder
import java.util.concurrent.Executor
import kotlin.math.max
import kotlin.math.min

/**
 * The back camera's preview, with the QR codes it sees: Camera2, continuous autofocus. It replaces
 * zxing-android-embedded's `CompoundBarcodeView`, which drove the legacy `android.hardware.Camera`.
 *
 * Frames are analysed on one background thread, one at a time. The camera writes into an
 * [ImageReader] of two buffers, and each analysis takes the newest frame and drops the others, so
 * nothing queues up. Only the luminance (Y) plane is read: the square in the middle of the frame,
 * at most 1080 by 1080.
 *
 * It draws the preview only: no viewfinder and no text, so a screen puts its own around it. It
 * never asks for the camera permission.
 *
 * [onCode] gets the text of each code decoded while the camera runs, on the main thread. A code
 * held in view is reported again with each frame that reads it. [onUnavailable] is called, on the
 * main thread, when the camera can't be opened: there is no back camera, or it threw (no
 * permission, a camera in use or disabled, a driver's own error); and when it stops while the
 * scan still wants it (taken by another app or the system, or failed). Nothing is shown then, and
 * the screen says so. Either way the camera is released, and [start] tries again.
 */
class QrScannerView(
    context: Context,
    private val onUnavailable: () -> Unit,
    private val onCode: (String) -> Unit,
) : TextureView(context), TextureView.SurfaceTextureListener {

    private var wanted = false
    private var scan: Scan? = null

    init {
        surfaceTextureListener = this
    }

    /** Opens the camera, now or as soon as the preview can show. */
    fun start() {
        wanted = true
        open()
    }

    /** Releases the camera. A frame being analysed is dropped. */
    fun stop() {
        wanted = false
        close()
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) = open()

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
        scan?.let { fit(it.size, it.sensorOrientation) }
    }

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        close()
        return true
    }

    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {}

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    private fun open() {
        if (!wanted || scan != null || !isAvailable) return
        val manager = context.getSystemService(CameraManager::class.java)
        try {
            val id = manager.cameraIdList.firstOrNull {
                manager.getCameraCharacteristics(it)[CameraCharacteristics.LENS_FACING] ==
                    CameraMetadata.LENS_FACING_BACK
            } ?: throw IllegalStateException("no back camera")
            val camera = manager.getCameraCharacteristics(id)
            val formats = camera[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP]
                ?: throw IllegalStateException("no stream configurations")
            val previewSizes = formats.getOutputSizes(SurfaceTexture::class.java).toSet()
            // The preview and the analysed frames are one size, so they show the same field of view
            val size = formats.getOutputSizes(ImageFormat.YUV_420_888)
                .filter { it in previewSizes && it.width <= 1920 && it.height <= 1080 }
                .maxByOrNull { it.width * it.height } ?: throw IllegalStateException("no frame size")
            val autofocus = CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE in
                (camera[CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES] ?: IntArray(0))
            val orientation = camera[CameraCharacteristics.SENSOR_ORIENTATION] ?: 0
            val texture = surfaceTexture ?: throw IllegalStateException("no preview surface")
            texture.setDefaultBufferSize(size.width, size.height)
            fit(size, orientation)
            scan = Scan(Surface(texture), size, orientation, autofocus).also { it.open(manager, id) }
        } catch (_: Exception) {
            // Whatever the camera threw, it is not a reason to stop the app. A device with no back
            // camera, or one that offers no frames to read, ends here too
            unavailable()
        }
    }

    /** The camera can't be used: everything is released, and the screen is told. On the main thread. */
    private fun unavailable() {
        close()
        wanted = false
        context.mainExecutor.execute(onUnavailable)
    }

    private fun close() {
        scan?.close()
        scan = null
    }

    /**
     * Fills the view with the preview, cropping what overflows. The texture shows each frame
     * upright for the device's natural orientation, stretched to the view: undo the stretch,
     * turn it to the display's rotation, then scale it to cover the view.
     */
    private fun fit(size: Size, sensorOrientation: Int) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w == 0f || h == 0f) return
        val (fw, fh) = if (sensorOrientation % 180 == 0) size.width to size.height else size.height to size.width
        val rotation = (display?.rotation ?: Surface.ROTATION_0) * 90
        val (dw, dh) = if (rotation % 180 == 0) fw to fh else fh to fw
        val scale = max(w / dw, h / dh)
        setTransform(Matrix().apply {
            setScale(fw / w, fh / h, w / 2, h / 2)
            postRotate(-rotation.toFloat(), w / 2, h / 2)
            postScale(scale, scale, w / 2, h / 2)
        })
    }

    /** One opening of the camera. Everything but [open] and [close] runs on its own thread. */
    private inner class Scan(
        private val preview: Surface,
        val size: Size,
        val sensorOrientation: Int,
        private val autofocus: Boolean
    ) {
        private val thread = HandlerThread("QR scanner").apply { start() }
        private val handler = Handler(thread.looper)
        private val executor = Executor { handler.post(it) }

        private val lifecycle = CameraScanLifecycle<CameraDevice, CameraCaptureSession, ImageReader>(
            closeDevice = { runCatching { it.close() } },
            closeSession = { runCatching { it.close() } },
            closeReader = { runCatching { it.close() } },
            releasePreview = { runCatching { preview.release() } },
            quitThread = { thread.quitSafely() },
            notifyUnavailable = { context.mainExecutor.execute { if (!it()) unavailable() } },
        )

        private val side = min(size.width, size.height)
        private val luminance = ByteArray(side * side)

        fun open(manager: CameraManager, id: String) {
            try {
                manager.openCamera(id, executor, object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        if (lifecycle.onOpened(camera)) configure(camera)
                    }

                    override fun onDisconnected(camera: CameraDevice) = lifecycle.onFailure(camera)

                    override fun onError(camera: CameraDevice, error: Int) = lifecycle.onFailure(camera)
                })
            } catch (e: Exception) {
                lifecycle.markClosed()
                handler.post {
                    lifecycle.onOpenThrew()
                    lifecycle.release()
                }
                throw e
            }
        }

        fun close() {
            lifecycle.markClosed()
            handler.post { lifecycle.release() }
        }

        private fun configure(camera: CameraDevice) {
            try {
                val reader = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
                if (!lifecycle.attachReader(reader)) return
                reader.setOnImageAvailableListener({ analyse(it) }, handler)
                val outputs = listOf(OutputConfiguration(preview), OutputConfiguration(reader.surface))
                val callback = object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (!lifecycle.attachSession(session)) return
                        try {
                            val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                addTarget(preview)
                                addTarget(reader.surface)
                                if (autofocus) {
                                    set(
                                        CaptureRequest.CONTROL_AF_MODE,
                                        CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                                    )
                                }
                            }
                            session.setRepeatingRequest(request.build(), null, null)
                        } catch (_: Exception) {
                            lifecycle.onFailure(camera)
                        }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        runCatching { session.close() }
                        lifecycle.onFailure(camera)
                    }
                }
                camera.createCaptureSession(
                    SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outputs, executor, callback)
                )
            } catch (_: Exception) {
                lifecycle.onFailure(camera)
            }
        }

        private fun analyse(reader: ImageReader) {
            if (!lifecycle.isActive) return
            val text = try {
                val image = reader.acquireLatestImage() ?: return
                image.use {
                    // Y samples are one byte each, in rows that may be padded to rowStride
                    val plane = it.planes[0]
                    val buffer = plane.buffer
                    val left = (it.width - side) / 2
                    val top = (it.height - side) / 2
                    for (row in 0 until side) {
                        buffer.position((top + row) * plane.rowStride + left)
                        buffer.get(luminance, row * side, side)
                    }
                }
                QrDecoder.decode(luminance, side, side)
            } catch (_: Exception) {
                // A closed reader, malformed plane, or frame that breaks the decoder is skipped
                null
            } ?: return
            context.mainExecutor.execute { if (lifecycle.isActive) onCode(text) }
        }
    }
}

/**
 * Explicit resource ownership and terminal state transitions for one camera opening (F-039 / R-097).
 *
 * Ensures configuration failures, capture-request errors, disconnections, and camera errors share
 * one idempotent teardown path that releases session, device, reader, preview, and handler thread,
 * and reports camera unavailability at most once while suppressing notifications after an
 * intentional [markClosed].
 */
internal class CameraScanLifecycle<D, S, R>(
    private val closeDevice: (D) -> Unit,
    private val closeSession: (S) -> Unit,
    private val closeReader: (R) -> Unit,
    private val releasePreview: () -> Unit,
    private val quitThread: () -> Unit,
    private val notifyUnavailable: (isClosed: () -> Boolean) -> Unit,
) {
    // Set on the main thread, read on both
    @Volatile
    private var closed = false

    // Owned by the camera handler thread (except onOpenThrew before callbacks start)
    private var opening = true

    // Written on the camera handler thread, read by isActive on the main thread too
    @Volatile
    private var failed = false
    private var previewReleased = false
    private var threadQuit = false
    private var device: D? = null
    private var closedDevice: D? = null
    private var session: S? = null
    private var reader: R? = null

    val isActive: Boolean get() = !closed && !failed

    fun markClosed() {
        closed = true
    }

    fun onOpenThrew() {
        opening = false
        failed = true
    }

    /** Records an opened camera device. Returns true if configuration should proceed. */
    fun onOpened(camera: D): Boolean {
        opening = false
        if (closed || failed) {
            closeDeviceOnce(camera)
            release()
            return false
        }
        device = camera
        return true
    }

    /** Registers [newReader] under this lifecycle, closing it immediately if no longer active. */
    fun attachReader(newReader: R): Boolean {
        if (!isActive) {
            closeReader(newReader)
            release()
            return false
        }
        reader?.let(closeReader)
        reader = newReader
        return true
    }

    /** Registers [newSession] under this lifecycle, closing it immediately if no longer active. */
    fun attachSession(newSession: S): Boolean {
        if (!isActive) {
            closeSession(newSession)
            release()
            return false
        }
        session?.let(closeSession)
        session = newSession
        return true
    }

    /**
     * Single terminal failure handler for disconnect, device error, capture-session configuration
     * failure, and repeating-request errors. Releases all resources idempotently and reports
     * unavailability once unless the scan was closed intentionally.
     */
    fun onFailure(camera: D? = null) {
        opening = false
        val firstFailure = !failed
        failed = true
        if (camera != null && camera !== device) {
            closeDeviceOnce(camera)
        }
        release()
        if (firstFailure && !closed) {
            notifyUnavailable { closed }
        }
    }

    /** Frees every held resource idempotently. Quits the thread once openCamera is no longer pending. */
    fun release() {
        session?.let(closeSession)
        session = null
        device?.let { closeDeviceOnce(it) }
        device = null
        reader?.let(closeReader)
        reader = null
        if (!opening) {
            if (!previewReleased) {
                previewReleased = true
                releasePreview()
            }
            if (!threadQuit) {
                threadQuit = true
                quitThread()
            }
        }
    }

    private fun closeDeviceOnce(camera: D) {
        if (camera !== closedDevice) {
            closedDevice = camera
            closeDevice(camera)
        }
    }
}
