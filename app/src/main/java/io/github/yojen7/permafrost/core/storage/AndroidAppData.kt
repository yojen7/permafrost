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
class AndroidAppData internal constructor(
    private val context: Context,
    private val inputEnvironment: InputEnvironmentBaseline,
) : AppData {
    constructor(context: Context) : this(context, InputEnvironmentBaseline.from(context))

    override fun recordInputEnvironment() {
        inputEnvironment.record()
    }

    override fun wipe() {
        val prefs = File(context.dataDir, "shared_prefs")
        var complete = true
        for (dir in listOf(prefs, context.filesDir, context.cacheDir, context.noBackupFilesDir)) {
            if (!dir.exists()) continue
            val files = dir.listFiles()
            if (files == null) {
                complete = false
                continue
            }
            for (file in files) {
                if (dir == context.noBackupFilesDir && file.name == VaultStore.WIPE_MARKER) continue
                if (dir == prefs && file.name.endsWith(".xml")) {
                    val cleared = runCatching {
                        context.getSharedPreferences(file.name.removeSuffix(".xml"), Context.MODE_PRIVATE)
                            .edit().clear().commit()
                    }.getOrDefault(false)
                    if (!cleared) {
                        complete = false
                        continue
                    }
                }
                if (!runCatching { file.deleteRecursively() }.getOrDefault(false)) complete = false
            }
        }
        check(complete) { "Could not clear all app data" }
    }
}
