package com.gorunjinian.metrovault.app

import android.content.Context
import com.gorunjinian.metrovault.core.storage.AndroidAppData
import com.gorunjinian.metrovault.core.storage.DeviceKeyFactory
import com.gorunjinian.metrovault.core.storage.SystemCredentialPrompt
import com.gorunjinian.metrovault.core.storage.Vault
import com.gorunjinian.metrovault.core.storage.VaultStore
import com.gorunjinian.metrovault.domain.manager.WalletCreationManager
import com.gorunjinian.metrovault.domain.service.bitcoin.BitcoinService
import java.io.File

/**
 * The process's one [Vault] (it owns the file lock): the vault file in the no-backup directory, the
 * device key of this build (DeviceKeyFactory, by source set), the system credential prompt, and
 * the stand-in wallet a duress unlock shows.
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
