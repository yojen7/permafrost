package io.github.yojen7.permafrost.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Source contract for the framework callback. The JVM has no working system clipboard. */
class PauseClipboardTest {
    @Test
    fun `source contract requests clipboard cleanup only on pause`() {
        val root = File("src/main/java/io/github/yojen7/permafrost")
        val activity = root.resolve("app/MainActivity.kt").readText()
        val clear = "SecurityUtils.clearClipboard(this)"
        assertEquals(1, activity.lines().count { it.trim() == clear })
        assertTrue(activity.substringAfter("override fun onPause()").substringBefore("override fun onDestroy()").contains(clear))
        assertTrue(root.resolve("core/util/SecurityUtils.kt").readText().contains("clipboard?.clearPrimaryClip()"))
    }
}
