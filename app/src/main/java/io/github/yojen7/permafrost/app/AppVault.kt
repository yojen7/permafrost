package io.github.yojen7.permafrost.app

import android.content.Context
import io.github.yojen7.permafrost.core.storage.AndroidAppData
import io.github.yojen7.permafrost.core.storage.DeviceKeyFactory
import io.github.yojen7.permafrost.core.storage.SystemCredentialPrompt
import io.github.yojen7.permafrost.core.storage.Vault
import io.github.yojen7.permafrost.core.storage.VaultStore
import io.github.yojen7.permafrost.domain.manager.WalletCreationManager
import io.github.yojen7.permafrost.domain.service.bitcoin.BitcoinService
import java.io.File

/**
 * The process's one [Vault] (it owns the file lock): the vault file in the no-backup directory, the
 * device key of this build (DeviceKeyFactory, by source set), the system credential prompt, and
 * the stand-in wallet setup seals into the duress slot.
 */
object AppVault {
    private const val FILE_NAME = "vault"

    @Volatile
    private var instance: Vault? = null

    fun get(context: Context): Vault = instance ?: synchronized(this) {
        instance ?: build(context.applicationContext).also { instance = it }
    }

    private fun build(context: Context): Vault {
        val bitcoinService = BitcoinService()
        return Vault(
            store = VaultStore(File(context.noBackupFilesDir, FILE_NAME)),
            deviceKey = DeviceKeyFactory.create(context),
            prompt = SystemCredentialPrompt,
            appData = AndroidAppData(context),
            standInWallet = { WalletCreationManager.standInWallet(bitcoinService) },
        )
    }
}
