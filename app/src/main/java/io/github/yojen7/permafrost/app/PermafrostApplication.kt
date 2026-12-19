package io.github.yojen7.permafrost.app

import android.app.Application
import io.github.yojen7.permafrost.domain.Wallet

class PermafrostApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // Made first, so its session-end listener is there before any session opens
        Wallet.getInstance(this)
    }
}
