package io.github.yojen7.permafrost.storage

import android.security.keystore.KeyProperties
import io.github.yojen7.permafrost.core.storage.KeystoreHmacKey
import io.github.yojen7.permafrost.core.storage.KeyRefusedException
import org.junit.Assert.assertTrue
import org.junit.Test

class CounterKeyPlacementTest {
    @Test
    fun `a counter requested in StrongBox refuses every other reported level`() {
        KeystoreHmacKey.requireStrongBoxLevel(KeyProperties.SECURITY_LEVEL_STRONGBOX)
        for (level in listOf(-1, KeyProperties.SECURITY_LEVEL_SOFTWARE, KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT, 99)) {
            assertTrue("level $level",
                runCatching { KeystoreHmacKey.requireStrongBoxLevel(level) }.exceptionOrNull() is KeyRefusedException)
        }
    }
}
