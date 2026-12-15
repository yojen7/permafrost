package io.github.yojen7.permafrost.core.storage

import android.content.Context
import java.io.File

/**
 * Every file of the app besides the vault: shared preferences, files, cache and no-backup. A wipe
 * leaves the data directory as after a fresh install.
 *
 * Each preferences file is cleared through Android's process-wide cached instance before the file
 * goes, so an instance still held (the settings repository's) reads empty rather than its old
 * values, and a later write does not bring them back.
 */
class AndroidAppData(private val context: Context) : AppData {
    override fun wipe() {
        val prefs = File(context.dataDir, "shared_prefs")
        prefs.listFiles()?.filter { it.name.endsWith(".xml") }?.forEach { file ->
            runCatching {
                context.getSharedPreferences(file.name.removeSuffix(".xml"), Context.MODE_PRIVATE)
                    .edit().clear().commit()
            }
        }
        for (dir in listOf(prefs, context.filesDir, context.cacheDir, context.noBackupFilesDir)) {
            runCatching { dir.listFiles()?.forEach { it.deleteRecursively() } }
        }
    }
}
