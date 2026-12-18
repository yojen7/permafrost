package io.github.yojen7.permafrost.core.qr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for [CameraScanLifecycle] (F-039 / R-097):
 * verifies idempotent cleanup and single unavailable reporting across configure failures,
 * request errors, disconnects, and intentional close interleavings.
 */
class QrScannerLifecycleTest {

    private class Harness {
        val events = mutableListOf<String>()
        var unavailableCount = 0
        val pendingNotifications = mutableListOf<() -> Unit>()

        val lifecycle = CameraScanLifecycle<String, String, String>(
            closeDevice = { events += "closeDevice:$it" },
            closeSession = { events += "closeSession:$it" },
            closeReader = { events += "closeReader:$it" },
            releasePreview = { events += "releasePreview" },
            quitThread = { events += "quitThread" },
            notifyUnavailable = { isClosed ->
                pendingNotifications += {
                    if (!isClosed()) unavailableCount++
                }
            },
        )

        fun drainMainThread() {
            val copy = pendingNotifications.toList()
            pendingNotifications.clear()
            copy.forEach { it() }
        }
    }

    @Test
    fun configureFailureReleasesDeviceReaderPreviewThreadAndNotifiesOnce() {
        val h = Harness()
        assertTrue(h.lifecycle.onOpened("cam1"))
        assertTrue(h.lifecycle.attachReader("reader1"))

        // Simulates onConfigureFailed -> lifecycle.onFailure(camera)
        h.lifecycle.onFailure("cam1")
        h.drainMainThread()

        assertFalse(h.lifecycle.isActive)
        assertEquals(1, h.unavailableCount)
        assertEquals(
            listOf("closeDevice:cam1", "closeReader:reader1", "releasePreview", "quitThread"),
            h.events
        )

        // Subsequent onError / onDisconnected must not double-close or double-notify
        h.lifecycle.onFailure("cam1")
        h.drainMainThread()

        assertEquals(1, h.unavailableCount)
        assertEquals(
            listOf("closeDevice:cam1", "closeReader:reader1", "releasePreview", "quitThread"),
            h.events
        )
    }

    @Test
    fun repeatingRequestFailureReleasesSessionDeviceReaderPreviewAndThread() {
        val h = Harness()
        assertTrue(h.lifecycle.onOpened("cam1"))
        assertTrue(h.lifecycle.attachReader("reader1"))
        assertTrue(h.lifecycle.attachSession("sess1"))

        // Simulates setRepeatingRequest throwing -> lifecycle.onFailure(camera)
        h.lifecycle.onFailure("cam1")
        h.drainMainThread()

        assertFalse(h.lifecycle.isActive)
        assertEquals(1, h.unavailableCount)
        assertEquals(
            listOf(
                "closeSession:sess1",
                "closeDevice:cam1",
                "closeReader:reader1",
                "releasePreview",
                "quitThread"
            ),
            h.events
        )
    }

    @Test
    fun errorBeforeOnOpenedClosesPassedCameraAndReleasesPreviewAndThread() {
        val h = Harness()

        // Simulates StateCallback.onError firing without onOpened
        h.lifecycle.onFailure("cam1")
        h.drainMainThread()

        assertFalse(h.lifecycle.isActive)
        assertEquals(1, h.unavailableCount)
        assertEquals(
            listOf("closeDevice:cam1", "releasePreview", "quitThread"),
            h.events
        )
    }

    @Test
    fun intentionalCloseDuringOpeningSuppressesUnavailableAndClosesOnOpened() {
        val h = Harness()
        h.lifecycle.markClosed()
        h.lifecycle.release()
        // Thread and preview stay alive until openCamera settles
        assertTrue(h.events.isEmpty())

        assertFalse(h.lifecycle.onOpened("cam1"))
        h.drainMainThread()

        assertEquals(0, h.unavailableCount)
        assertEquals(
            listOf("closeDevice:cam1", "releasePreview", "quitThread"),
            h.events
        )
    }

    @Test
    fun intentionalCloseBeforeQueuedNotificationSuppressesUnavailable() {
        val h = Harness()
        assertTrue(h.lifecycle.onOpened("cam1"))
        assertTrue(h.lifecycle.attachReader("reader1"))

        // Failure queues main-thread notification
        h.lifecycle.onFailure("cam1")
        assertEquals(1, h.pendingNotifications.size)

        // User stops scanner before main thread drains notification
        h.lifecycle.markClosed()
        h.drainMainThread()

        assertEquals(0, h.unavailableCount)
    }

    @Test
    fun attachSessionAfterCloseImmediatelyClosesSessionWithoutNotifying() {
        val h = Harness()
        assertTrue(h.lifecycle.onOpened("cam1"))
        assertTrue(h.lifecycle.attachReader("reader1"))
        h.lifecycle.markClosed()

        assertFalse(h.lifecycle.attachSession("sess1"))
        h.drainMainThread()

        assertEquals(0, h.unavailableCount)
        assertEquals(
            listOf(
                "closeSession:sess1",
                "closeDevice:cam1",
                "closeReader:reader1",
                "releasePreview",
                "quitThread"
            ),
            h.events
        )
    }

    @Test
    fun openCameraThrowReleasesPreviewAndThreadWithoutNotifying() {
        val h = Harness()
        h.lifecycle.markClosed()
        h.lifecycle.onOpenThrew()
        h.lifecycle.release()
        h.drainMainThread()

        assertFalse(h.lifecycle.isActive)
        assertEquals(0, h.unavailableCount)
        assertEquals(listOf("releasePreview", "quitThread"), h.events)
    }

    /** `failed` is written on the camera thread and read by isActive on the main thread (Q-D3 L4). */
    @Test
    fun failedIsVolatileBecauseTwoThreadsShareIt() {
        val field = CameraScanLifecycle::class.java.getDeclaredField("failed")
        assertTrue(java.lang.reflect.Modifier.isVolatile(field.modifiers))
    }
}
