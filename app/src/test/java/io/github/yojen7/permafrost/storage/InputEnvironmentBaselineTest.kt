package io.github.yojen7.permafrost.storage

import io.github.yojen7.permafrost.core.storage.InputEnvironmentBaseline
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class InputEnvironmentBaselineTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `keyboard and accessibility changes are compared against the setup snapshot`() {
        val file = File(tmp.newFolder(), "input")
        var current = InputEnvironmentBaseline.snapshot("test/Keyboard", "test/Reader:test/Helper")
        val baseline = InputEnvironmentBaseline(file) { current }
        assertTrue(baseline.changed())
        val setup = baseline.capture()
        assertTrue(baseline.record(setup))
        assertFalse(baseline.changed())
        current = InputEnvironmentBaseline.snapshot("test/Keyboard", "test/Helper:test/Reader:test/Reader")
        assertFalse(baseline.changed())
        current = current.copy(keyboard = "changed/Keyboard")
        assertTrue(baseline.changed())
        current = setup!!.copy(accessibility = listOf("new/Reader"))
        assertTrue(baseline.changed())
        assertTrue(baseline.record(setup))
        assertTrue("saving uses the original setup snapshot", baseline.changed())
    }

    @Test
    fun `damaged missing and unreadable baselines request the same warning`() {
        val file = File(tmp.newFolder(), "input")
        val baseline = InputEnvironmentBaseline(file) { error("settings unavailable") }
        assertTrue(baseline.changed())
        file.writeBytes(byteArrayOf(1, 2))
        assertTrue(baseline.changed())
        assertFalse(baseline.record())
        file.writeBytes(ByteArray(16 * 1024 + 1))
        assertTrue(baseline.changed())
        assertTrue(baseline.record(InputEnvironmentBaseline.snapshot("test/Keyboard", "")))
        val before = file.readBytes()
        assertFalse(baseline.record(InputEnvironmentBaseline.snapshot("x".repeat(20 * 1024), "")))
        assertArrayEquals(before, file.readBytes())
    }
}
