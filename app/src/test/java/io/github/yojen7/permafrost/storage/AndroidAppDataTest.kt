package io.github.yojen7.permafrost.storage

import android.content.ContextWrapper
import io.github.yojen7.permafrost.core.storage.AndroidAppData
import io.github.yojen7.permafrost.core.storage.VaultStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AndroidAppDataTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `app data cleanup retains the pending wipe marker until the vault finishes`() {
        val data = tmp.newFolder()
        val files = File(data, "files").apply { mkdir() }
        val cache = File(data, "cache").apply { mkdir() }
        val noBackup = File(data, "no_backup").apply { mkdir() }
        val context = object : ContextWrapper(null) {
            override fun getDataDir() = data
            override fun getFilesDir() = files
            override fun getCacheDir() = cache
            override fun getNoBackupFilesDir() = noBackup
        }
        for (dir in listOf(files, cache, noBackup)) File(dir, "old").writeText("throwaway")
        val marker = File(noBackup, VaultStore.WIPE_MARKER).apply { writeText("") }
        AndroidAppData(context).wipe()
        assertTrue(marker.isFile)
        assertEquals(listOf(marker), noBackup.listFiles()!!.toList())
        assertTrue(files.listFiles()!!.isEmpty())
        assertTrue(cache.listFiles()!!.isEmpty())
    }
}
