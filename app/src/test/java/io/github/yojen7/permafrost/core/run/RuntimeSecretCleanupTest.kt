package io.github.yojen7.permafrost.core.run

import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

class RuntimeSecretCleanupTest {
    @get:Rule val crashes = CrashRule()

    @Test
    fun `secret use inside a context cleans before cancellation or failure reaches its caller`() {
        for (sameDispatcher in listOf(true, false)) {
            for (fail in listOf(true, false)) {
                val caller = TestLoop(immediate = true)
                val target = if (sameDispatcher) caller else TestLoop()
                val scope = Scope(caller)
                lateinit var secret: ByteArray
                var caughtAfterCleanup = false
                scope.launch {
                    try {
                        withContext(target) {
                            secret = ByteArray(32) { 7 }
                            try {
                                if (fail) throw IOException("test failure")
                                scope.cancel()
                            } finally {
                                secret.fill(0)
                            }
                        }
                    } catch (e: Exception) {
                        assertTrue(e is IOException || e is CancellationException)
                        caughtAfterCleanup = secret.all { it == 0.toByte() }
                    }
                }
                target.runUntilIdle()
                caller.runUntilIdle()
                assertTrue("same=$sameDispatcher failure=$fail", caughtAfterCleanup)
                scope.cancel()
            }
        }
    }
}
