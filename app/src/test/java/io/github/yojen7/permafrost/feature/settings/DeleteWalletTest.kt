package io.github.yojen7.permafrost.feature.settings

import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.run.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The wallet goes only after the right password, and what went wrong is said. */
class DeleteWalletTest {

    private var deleted = 0

    private fun delete(typed: String, works: Boolean = true): Int? = runBlocking {
        deleteWallet(typed.toCharArray(), check = { String(it) == "test-pass-1" }, delete = { deleted++; works })
    }

    @Test
    fun `a wrong password deletes nothing`() {
        for (wrong in listOf("", "test-pass-2", "test-pass-11")) assertEquals(R.string.confirm_password_wrong, delete(wrong))
        assertEquals(0, deleted)
    }

    @Test
    fun `the right password deletes once, and a wallet that is still there is said to be`() {
        assertNull(delete("test-pass-1"))
        assertEquals(1, deleted)
        assertEquals(R.string.delete_wallet_failed, delete("test-pass-1", works = false))
    }
}
