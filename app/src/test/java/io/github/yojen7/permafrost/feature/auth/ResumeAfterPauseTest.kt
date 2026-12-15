package io.github.yojen7.permafrost.feature.auth

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The unsupported screen asks the vault's status again only when the app comes back to it, not as
 * it is shown: for a key the secure element refused, the status says Fresh, and asking at once sent
 * the app back to setup before the reason could be read.
 */
class ResumeAfterPauseTest {

    @Test
    fun `the resume that shows the screen does not count, one after a pause does, once`() {
        val r = ResumeAfterPause()
        assertFalse("shown", r.onResume())
        r.onPause()
        assertTrue("back after leaving", r.onResume())
        assertFalse("no pause since", r.onResume())
        r.onPause()
        r.onPause()
        assertTrue(r.onResume())
    }
}
