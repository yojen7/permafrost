package com.gorunjinian.metrovault.core.util

import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.WorkerThread
import com.gorunjinian.metrovault.BuildConfig
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale

/**
 * What the About screen shows to verify the installed build: what it was built from, and what is
 * installed. No UI here, so any screen can show it.
 *
 * The source commit, its date and the state of the source tree are passed in by the build script
 * as Gradle properties (`app/build.gradle.kts`), "unknown" when it passes none; the commit date,
 * not the clock, so that two builds of one commit stay the same. The signing certificate and the
 * APK are read at run time, from the package manager and from the installed file.
 */
class BuildVerification(private val context: Context) {

    /** One line of the About screen: what it is, and its value. */
    data class Fact(val label: String, val value: String)

    /** What the build was made from and with, fixed when it was built. */
    fun buildFacts(): List<Fact> = listOf(
        Fact("Version", "${BuildConfig.VERSION_NAME} (version code ${BuildConfig.VERSION_CODE})"),
        Fact("Build type", BuildConfig.BUILD_TYPE),
        Fact("Source commit", BuildConfig.SOURCE_COMMIT),
        Fact("Commit date", BuildConfig.SOURCE_COMMIT_DATE),
        Fact("Source tree", BuildConfig.SOURCE_TREE),
        Fact("bitcoin-kmp", BuildConfig.BITCOIN_KMP_VERSION),
        Fact("secp256k1-kmp", BuildConfig.SECP256K1_KMP_VERSION),
    )

    /**
     * The SHA-256 of each certificate the installed APK is signed with, as `apksigner verify
     * --print-certs` prints it: the current signers, not the past ones of a rotated key.
     */
    fun signingCertificateSha256(): List<String> {
        val info = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
        )
        val signers = info.signingInfo?.apkContentsSigners ?: return emptyList()
        return signers.map { sha256Hex(it.toByteArray().inputStream()) }
    }

    /** The SHA-256 of the installed APK file, as `sha256sum` prints it. Reads the whole file. */
    @WorkerThread
    fun apkSha256(): String = File(context.applicationInfo.sourceDir).inputStream().use { sha256Hex(it) }

    companion object {
        /** The SHA-256 of what [input] holds, in lowercase hex. */
        fun sha256Hex(input: InputStream): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
            return digest.digest().joinToString("") { String.format(Locale.US, "%02x", it) }
        }
    }
}
