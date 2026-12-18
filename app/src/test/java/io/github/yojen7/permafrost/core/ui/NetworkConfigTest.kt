package io.github.yojen7.permafrost.core.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Paths

/** The network security config says what it does, and does it (F-066). */
class NetworkConfigTest {

    private val xml = String(Files.readAllBytes(Paths.get("src/main/res/xml/network_security_config.xml")), Charsets.UTF_8)
    private val manifest = String(Files.readAllBytes(Paths.get("src/main/AndroidManifest.xml")), Charsets.UTF_8)

    @Test
    fun cleartextIsOffAndNoCertificateAuthorityIsTrusted() {
        val body = xml.replace(Regex("(?s)<!--.*?-->"), "")
        assertTrue(body.contains("cleartextTrafficPermitted=\"false\""))
        assertEquals("no trust anchors listed", 0, Regex("<certificates").findAll(body).count())
    }

    @Test
    fun theCommentDoesNotClaimMoreThanTheSettingsDo() {
        assertFalse(xml.contains("deny all", ignoreCase = true))
        assertFalse(xml.contains("explicitly denies all network connections", ignoreCase = true))
        assertTrue(xml.contains("does not block a socket opened directly"))
    }

    @Test
    fun theManifestDeclaresNoNetworkPermission() {
        val body = manifest.replace(Regex("(?s)<!--.*?-->"), "")
        assertFalse(body.contains("android.permission.INTERNET"))
        assertFalse(body.contains("android.permission.ACCESS_NETWORK_STATE"))
    }
}
