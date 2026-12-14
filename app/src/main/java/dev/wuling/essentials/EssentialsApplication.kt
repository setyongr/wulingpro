package dev.wuling.essentials

import android.app.Application
import android.os.Build

/** Own application; the original Wuling host Application is excluded. */
class EssentialsApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT < 28 || getProcessName() == packageName) {
            AaCastBridge.initialize(this)
        }
        // The SDK stays dormant until the user explicitly enables it. The :ble
        // process reads the same choice and initializes its own SDK instance.
        if (getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(ENABLED, false)) {
            SdkBridge.initialize(this)
        }
    }

    companion object {
        const val PREFS = "essentials"
        const val ENABLED = "sdk_enabled"
    }
}
