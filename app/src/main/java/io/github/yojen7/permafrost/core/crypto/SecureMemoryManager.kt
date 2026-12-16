package io.github.yojen7.permafrost.core.crypto

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import io.github.yojen7.permafrost.domain.Wallet

/**
 * Manages memory security for the application.
 * Monitors lifecycle events and memory conditions to wipe sensitive data.
 */
class SecureMemoryManager internal constructor() : ComponentCallbacks2 {

    private var wallet: Wallet? = null

    fun setWallet(wallet: Wallet) {
        this.wallet = wallet
    }

    fun performEmergencyWipe() {
        wallet?.emergencyWipe()
    }

    override fun onTrimMemory(level: Int) {
        if (level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) performEmergencyWipe()
    }

    override fun onConfigurationChanged(newConfig: Configuration) = Unit

    @Deprecated("Required by ComponentCallbacks")
    override fun onLowMemory() = Unit

    companion object {
        @Volatile
        private var instance: SecureMemoryManager? = null

        fun initialize(application: Application): SecureMemoryManager {
            return instance ?: synchronized(this) {
                instance ?: SecureMemoryManager().also {
                    application.registerComponentCallbacks(it)
                    instance = it
                }
            }
        }
    }
}
