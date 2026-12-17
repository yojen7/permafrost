package io.github.yojen7.permafrost.feature.auth

import io.github.yojen7.permafrost.core.run.CrashRule
import io.github.yojen7.permafrost.core.run.runBlocking
import io.github.yojen7.permafrost.core.storage.InputEnvironmentBaseline
import io.github.yojen7.permafrost.storage.MAIN
import io.github.yojen7.permafrost.storage.TestVault
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class InputEnvironmentAuthTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val crashes = CrashRule()

    @Test
    fun `a slow older environment check cannot overwrite a completed newer check`() {
        val t = TestVault(tmp.newFolder())
        val original = InputEnvironmentBaseline.snapshot("original/Keyboard", "")
        val stale = original.copy(keyboard = "older/Keyboard")
        val blockNext = java.util.concurrent.atomic.AtomicBoolean(false)
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val baseline = InputEnvironmentBaseline(File(tmp.newFolder(), "input")) {
            if (blockNext.compareAndSet(true, false)) {
                entered.countDown()
                check(release.await(10, java.util.concurrent.TimeUnit.SECONDS))
                stale
            } else original
        }
        assertTrue(baseline.record(original))
        val loop = io.github.yojen7.permafrost.core.run.TestLoop(immediate = true)
        val scope = io.github.yojen7.permafrost.core.run.Scope(loop)
        val model = AuthViewModel(t.vault, { true }, scope, baseline, {})
        try {
            blockNext.set(true)
            model.refreshInputEnvironmentWarning()
            assertTrue(entered.await(10, java.util.concurrent.TimeUnit.SECONDS))
            model.refreshInputEnvironmentWarning()
            loop.runUntil { model.unlockState.value.inputWarning.isEmpty() }
            release.countDown()
            loop.runUntil { !scope.job.hasChildren }
            assertEquals("", model.unlockState.value.inputWarning)
        } finally {
            release.countDown()
            scope.cancel()
            loop.runUntil { !scope.job.hasChildren }
        }
    }

    @Test
    fun `setup saves its initial input environment and unlock uses a fixed warning after a change`() {
        val t = TestVault(tmp.newFolder())
        val file = File(tmp.newFolder(), "input")
        val original = InputEnvironmentBaseline.snapshot("original/Keyboard", "test/Reader")
        var current = original
        val baseline = InputEnvironmentBaseline(file) { current }
        runBlocking {
            val model = AuthViewModel(t.vault, { true }, this, baseline, {})
            current = original.copy(keyboard = "changed/Keyboard")
            model.setupPassword(MAIN.toCharArray(), MAIN.toCharArray(),
                CharArray(0), CharArray(0), CharArray(0), CharArray(0))
        }
        assertTrue(file.isFile)
        assertTrue(baseline.changed())
        current = original
        assertFalse(baseline.changed())
        val unchanged = runBlocking {
            AuthViewModel(t.vault, { true }, this, baseline, {}).also {
                it.refreshInputEnvironmentWarning()
            }
        }
        assertEquals("", unchanged.unlockState.value.inputWarning)
        current = original.copy(accessibility = listOf("changed/Reader"))
        val changed = runBlocking {
            AuthViewModel(t.vault, { true }, this, baseline, {}).also {
                it.refreshInputEnvironmentWarning()
            }
        }
        assertEquals(INPUT_ENVIRONMENT_WARNING, changed.unlockState.value.inputWarning)
        t.sessions.close()
    }
}
