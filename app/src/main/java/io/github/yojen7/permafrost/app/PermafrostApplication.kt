package io.github.yojen7.permafrost.app

import android.app.Application
import io.github.yojen7.permafrost.core.crypto.SecureMemoryManager
import io.github.yojen7.permafrost.domain.Wallet

class PermafrostApplication : Application() {

    lateinit var wallet: Wallet
        private set

    lateinit var secureMemoryManager: SecureMemoryManager
        private set

    override fun onCreate() {
        super.onCreate()

        wallet = Wallet.getInstance(this)

        secureMemoryManager = SecureMemoryManager.initialize(this)
        secureMemoryManager.setWallet(wallet)
    }

    override fun onTerminate() {
        super.onTerminate()

        secureMemoryManager.performEmergencyWipe()
    }
}