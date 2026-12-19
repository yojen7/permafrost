package io.github.yojen7.permafrost.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Source contract for the framework callback. The JVM has no working system clipboard. */
class PauseClipboardTest {
    @Test
    fun `source contract requests clipboard cleanup only on pause`() {
        val activity = File("src/main/java/io/github/yojen7/permafrost/app/MainActivity.kt").readText()
        val clear = "?.clearPrimaryClip()"
        assertEquals(1, Regex(Regex.escape(clear)).findAll(activity).count())
        assertTrue(activity.substringAfter("override fun onPause()").substringBefore("override fun onDestroy()").contains(clear))
    }
}
