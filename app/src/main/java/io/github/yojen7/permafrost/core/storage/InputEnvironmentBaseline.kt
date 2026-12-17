package io.github.yojen7.permafrost.core.storage

import android.content.Context
import android.provider.Settings
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Public component names only. This baseline is readable before the vault opens. */
internal class InputEnvironmentBaseline(
    private val file: File,
    private val current: () -> Snapshot,
) {
    data class Snapshot(val keyboard: String, val accessibility: List<String>)

    fun capture(): Snapshot? = storageAttempt(current).getOrNull()

    fun record(snapshot: Snapshot? = capture()): Boolean = storageAttempt {
        val taken = snapshot ?: return false
        check(taken.accessibility.size <= MAX_SERVICES)
        file.parentFile!!.mkdirs()
        val pending = File(file.path + ".new")
        FileOutputStream(pending).use { raw ->
            val out = DataOutputStream(raw)
            out.writeByte(1)
            out.writeUTF(taken.keyboard)
            out.writeInt(taken.accessibility.size)
            taken.accessibility.forEach(out::writeUTF)
            out.flush()
            raw.fd.sync()
        }
        check(pending.length() <= MAX_BYTES)
        Files.move(pending.toPath(), file.toPath(),
            StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        true
    }.getOrDefault(false)

    /** Missing, unreadable and changed baselines all show the same fixed warning. */
    fun changed(): Boolean = storageAttempt {
        if (!file.isFile || file.length() > MAX_BYTES) return true
        DataInputStream(file.inputStream()).use { input ->
            if (input.readUnsignedByte() != 1) return true
            val keyboard = input.readUTF()
            val count = input.readInt()
            if (count !in 0..MAX_SERVICES) return true
            val services = List(count) { input.readUTF() }
            if (input.read() != -1) return true
            Snapshot(keyboard, services) != current()
        }
    }.getOrDefault(true)

    companion object {
        private const val MAX_SERVICES = 128
        private const val MAX_BYTES = 16 * 1024

        internal fun snapshot(keyboard: String?, accessibility: String?) =
            Snapshot(keyboard.orEmpty(), accessibility.orEmpty().split(':')
                .filter { it.isNotEmpty() }.distinct().sorted())

        fun from(context: Context): InputEnvironmentBaseline = InputEnvironmentBaseline(
            File(context.noBackupFilesDir, "input-environment.v1"),
        ) {
            val keyboard = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            check(!keyboard.isNullOrBlank()) { "The keyboard setting could not be read" }
            snapshot(
                keyboard,
                Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
            )
        }
    }
}
