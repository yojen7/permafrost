package io.github.yojen7.permafrost.storage

import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.UserNotAuthenticatedException
import io.github.yojen7.permafrost.core.storage.DeviceKey
import io.github.yojen7.permafrost.core.storage.DeviceKeyException
import io.github.yojen7.permafrost.core.storage.KeyLostException
import io.github.yojen7.permafrost.core.storage.KeystoreHmacKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyStoreException
import java.security.UnrecoverableKeyException

/**
 * Which Keystore errors lose the vault. "Key lost" leads to "Start over", which wipes, so only a key
 * the platform invalidated for good may give it, or a missing one, a null from KeyStore.getKey; an
 * error that may pass gives a failure the user can try again.
 */
class KeystoreErrorTest {

    private fun mapped(e: Exception) = KeystoreHmacKey.failure(e, "test")

    @Test
    fun `a key invalidated for good is lost, thrown itself or as the cause`() {
        assertTrue(mapped(KeyPermanentlyInvalidatedException()) is KeyLostException)
        val wrapped = UnrecoverableKeyException("could not load").apply { initCause(KeyPermanentlyInvalidatedException()) }
        assertTrue(mapped(wrapped) is KeyLostException)
    }

    @Test
    fun `any other Keystore error may pass`() {
        for (e in listOf(KeyStoreException("busy"), UnrecoverableKeyException("could not load"),
                         UserNotAuthenticatedException(), IllegalStateException("not answering"))) {
            assertTrue("$e", mapped(e) is DeviceKeyException)
            assertEquals("$e", DeviceKey.State.PRESENT, KeystoreHmacKey.stateOf { throw e })
        }
    }

    @Test
    fun `only a key the Keystore doesn't have is absent`() {
        assertEquals(DeviceKey.State.ABSENT, KeystoreHmacKey.stateOf { null })
        assertEquals(DeviceKey.State.PRESENT, KeystoreHmacKey.stateOf { Any() })
    }
}
