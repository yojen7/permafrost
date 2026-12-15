package io.github.yojen7.permafrost.app

import android.app.Application
import io.github.yojen7.permafrost.core.crypto.SecureMemoryManager
import io.github.yojen7.permafrost.domain.Wallet

/**
 * - SecureMemoryManager for lifecycle-based memory wiping
 * - Wallet singleton
 */
class PermafrostApplication : Application() {

    lateinit var wallet: Wallet
        private set

    lateinit var secureMemoryManager: SecureMemoryManager
        private set

    override fun onCreate() {
        super.onCreate()

        // Initialize Wallet
        wallet = Wallet.getInstance(this)

        // Initialize SecureMemoryManager
        secureMemoryManager = SecureMemoryManager.initialize(this)
        secureMemoryManager.setWallet(wallet)
    }

    override fun onTerminate() {
        super.onTerminate()

        // Emergency wipe on app termination
        secureMemoryManager.performEmergencyWipe()
    }
}