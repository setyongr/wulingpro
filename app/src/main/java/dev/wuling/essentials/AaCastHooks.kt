package dev.wuling.essentials

import android.content.Intent
import android.util.Log
import android.view.MotionEvent
import android.view.Surface
import java.util.concurrent.atomic.AtomicInteger

/**
 * Static entry points injected into the pinned PATEO/QingLink DEX methods by DexExtract.
 * Mode-gated so normal phone-screen sharing falls back to original SDK behavior.
 */
object AaCastHooks {
    private const val TAG = "WulingAA"
    private val touchHookLogCount = AtomicInteger(0)

    @JvmStatic
    fun onCastConnect(connected: Boolean) {
        try {
            AaCastBridge.onCastConnect(connected)
        } catch (e: Exception) {
            Log.e(TAG, "onCastConnect hook failed", e)
        }
    }

    @JvmStatic
    fun onEncoderInit(streamId: Int, width: Int, height: Int) {
        try {
            AaCastBridge.onEncoderInit(streamId, width, height)
        } catch (e: Exception) {
            Log.e(TAG, "onEncoderInit hook failed", e)
        }
    }

    @JvmStatic
    fun onPresentationManagerCreate(
        carInfo: String?,
        streamId: Int,
        surface: Surface?,
        config: Any?,
        displayState: Any?,
    ): Boolean {
        if (streamId != 0 || !AaCastBridge.isEnabled()) return false
        try {
            AaCastBridge.onStreamCreated(surface, displayState)
        } catch (e: Exception) {
            Log.e(TAG, "onPresentationManagerCreate hook failed", e)
        }
        return true
    }

    @JvmStatic
    fun onUpdateSurface(streamId: Int, surface: Surface?) {
        if (streamId != 0 || !AaCastBridge.isSessionOwned()) return
        try {
            AaCastBridge.onSurfaceUpdated(surface)
        } catch (e: Exception) {
            Log.e(TAG, "onUpdateSurface hook failed", e)
        }
    }

    @JvmStatic
    fun onDestroyStream(streamId: Int): Boolean {
        if (streamId != 0 || !AaCastBridge.isSessionOwned()) return false
        try {
            AaCastBridge.onStreamDestroyed()
        } catch (e: Exception) {
            Log.e(TAG, "onDestroyStream hook failed", e)
        }
        return true
    }

    @JvmStatic
    fun hasActivePresentation(manager: Any?): Boolean {
        if (!AaCastBridge.isSessionOwned() || manager == null) return false
        return try {
            val mainMgr = SdkBridge.call(
                SdkBridge.type("com.qinggan.app.castlib.AppCastLibManager"),
                "getMainPresentationManager",
                emptyArray(),
            )
            manager === mainMgr
        } catch (_: Exception) {
            false
        }
    }

    @JvmStatic
    fun onShowCastContent(): Boolean {
        if (!AaCastBridge.isSessionOwned()) return false
        try {
            AaCastBridge.onStreamResumed()
        } catch (e: Exception) {
            Log.e(TAG, "onShowCastContent hook failed", e)
        }
        return true
    }

    @JvmStatic
    fun dispatchTouch(event: MotionEvent?): Boolean {
        val owned = AaCastBridge.isSessionOwned()
        if (!owned) return false
        if (event == null || event.action < 0) return true
        if (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_UP) {
            val n = touchHookLogCount.incrementAndGet()
            if (n <= 5) {
                Log.i(TAG, "Hook dispatchTouch #$n action=${event.actionMasked} pos=(${event.x},${event.y}) raw=(${event.rawX},${event.rawY}) src=${event.source}")
            }
        }
        try {
            AaCastBridge.dispatchTouch(MotionEvent.obtain(event))
        } catch (e: Exception) {
            Log.e(TAG, "dispatchTouch hook failed", e)
        }
        return true
    }

    @JvmStatic
    fun keepPhoneUsable(): Boolean = AaCastBridge.isEnabled()

    @JvmStatic
    fun ignorePhoneHome(intent: Intent?): Boolean =
        AaCastBridge.isSessionOwned() &&
            intent?.action == Intent.ACTION_CLOSE_SYSTEM_DIALOGS &&
            intent.getStringExtra("reason") == "homekey"
}
