package com.gorunjinian.metrovault.core.qr

import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraAccessException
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
import com.google.zxing.BinaryBitmap
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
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
 * never asks for the camera permission; without it, nothing is shown.
 *
 * [onCode] gets the text of each code decoded while the camera runs, on the main thread. A code
 * held in view is reported again with each frame that reads it.
 */
class QrScannerView(context: Context, private val onCode: (String) -> Unit) :
    TextureView(context), TextureView.SurfaceTextureListener {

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
            } ?: return
            val camera = manager.getCameraCharacteristics(id)
            val formats = camera[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP] ?: return
            val previewSizes = formats.getOutputSizes(SurfaceTexture::class.java).toSet()
            // The preview and the analysed frames are one size, so they show the same field of view
            val size = formats.getOutputSizes(ImageFormat.YUV_420_888)
                .filter { it in previewSizes && it.width <= 1920 && it.height <= 1080 }
                .maxByOrNull { it.width * it.height } ?: return
            val autofocus = CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE in
                (camera[CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES] ?: IntArray(0))
            val orientation = camera[CameraCharacteristics.SENSOR_ORIENTATION] ?: 0
            val texture = surfaceTexture!!
            texture.setDefaultBufferSize(size.width, size.height)
            fit(size, orientation)
            scan = Scan(Surface(texture), size, orientation, autofocus).also { it.open(manager, id) }
        } catch (_: CameraAccessException) {
        } catch (_: SecurityException) {
            // No camera permission: nothing to show
        }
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

        // Set on the main thread, read on both
        @Volatile
        private var closed = false

        // The camera thread's own
        private var opening = true
        private var device: CameraDevice? = null
        private var reader: ImageReader? = null
        private val side = min(size.width, size.height)
        private val luminance = ByteArray(side * side)
        private val decoder = QRCodeReader()

        fun open(manager: CameraManager, id: String) {
            try {
                manager.openCamera(id, executor, object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        opening = false
                        device = camera
                        if (closed) release() else configure(camera)
                    }

                    override fun onDisconnected(camera: CameraDevice) = ended(camera)

                    override fun onError(camera: CameraDevice, error: Int) = ended(camera)
                })
            } catch (e: Exception) {
                opening = false
                handler.post { release() }
                throw e
            }
        }

        fun close() {
            closed = true
            handler.post { release() }
        }

        private fun ended(camera: CameraDevice) {
            opening = false
            camera.close()
            device = null
            if (closed) release()
        }

        /** Frees what is open. The thread ends with it, unless the camera is still to report. */
        private fun release() {
            device?.close()
            device = null
            reader?.close()
            reader = null
            if (!opening) {
                preview.release()
                thread.quitSafely()
            }
        }

        private fun configure(camera: CameraDevice) {
            val reader = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
            this.reader = reader
            reader.setOnImageAvailableListener({ analyse(it) }, handler)
            val outputs = listOf(OutputConfiguration(preview), OutputConfiguration(reader.surface))
            val callback = object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    if (closed) return
                    val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                        addTarget(preview)
                        addTarget(reader.surface)
                        if (autofocus) {
                            set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                        }
                    }
                    try {
                        session.setRepeatingRequest(request.build(), null, null)
                    } catch (_: CameraAccessException) {
                    } catch (_: IllegalStateException) {
                        // Closed meanwhile
                    }
                }

                override fun onConfigureFailed(session: CameraCaptureSession) {}
            }
            try {
                camera.createCaptureSession(
                    SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outputs, executor, callback)
                )
            } catch (_: CameraAccessException) {
            } catch (_: IllegalArgumentException) {
                // The preview's surface went away meanwhile
            }
        }

        private fun analyse(reader: ImageReader) {
            if (closed) return  // the reader may be closed already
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
            val text = decode() ?: return
            context.mainExecutor.execute { if (!closed) onCode(text) }
        }

        /** The code in [luminance]: dark on light, else light on dark. Null when there is none. */
        private fun decode(): String? {
            val bitmap = BinaryBitmap(
                HybridBinarizer(PlanarYUVLuminanceSource(luminance, side, side, 0, 0, side, side, false))
            )
            return try {
                decoder.decode(bitmap).text
            } catch (_: Exception) {
                try {
                    // The binarized frame, inverted: no second binarization
                    bitmap.blackMatrix.flip()
                    decoder.decode(bitmap).text
                } catch (_: Exception) {
                    // Not a code, or not one that reads: wait for the next frame
                    null
                }
            }
        }
    }
}
