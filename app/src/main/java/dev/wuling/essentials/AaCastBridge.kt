package dev.wuling.essentials

import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.MotionEvent
import android.view.Surface
import dev.wuling.essentials.aa.AaBridgeService
import dev.wuling.essentials.aa.AaSettings

/**
 * Coordinates QingLink Stream 0 lifecycle callbacks with [AaBridgeService] so Android Auto
 * renders into an app-private VirtualDisplay backed by QingLink's Stream 0 encoder Surface.
 */
object AaCastBridge {
    private const val TAG = "WulingAA"
    private val main = Handler(Looper.getMainLooper())
    private val none = emptyArray<Class<*>>()

    @Volatile private var appContext: Context? = null
    @Volatile private var castConnected = false
    @Volatile private var streamOwned = false
    @Volatile private var streamSurface: Surface? = null
    @Volatile private var carWidth = 0
    @Volatile private var carHeight = 0
    @Volatile private var displayStateInterface: Any? = null

    @Volatile var status = "Not connected to car"
        private set

    fun initialize(app: Application) {
        appContext = app.applicationContext
    }

    fun isEnabled(): Boolean = appContext?.let { AaSettings.isEnabled(it) } ?: false

    fun isSessionOwned(): Boolean = streamOwned

    fun isCarConnected(): Boolean = castConnected || isSdkCasting() || isSdkStableMode()

    fun currentWidth(): Int = carWidth

    fun currentHeight(): Int = carHeight

    fun currentSurface(): Surface? = streamSurface

    fun updateServiceStatus(text: String) {
        status = text
    }

    fun onCastConnect(connected: Boolean) {
        castConnected = connected
        Log.i(TAG, "QingLink cast connected=$connected")
        if (!connected) {
            onStreamDestroyed()
            status = "Not connected to car"
        } else if (!streamOwned) {
            status = if (isEnabled()) {
                "Car connected · ready for Android Auto"
            } else {
                "Car connected · phone-screen sharing"
            }
        }
    }

    fun onEncoderInit(streamId: Int, width: Int, height: Int) {
        if (streamId != 0 || width <= 0 || height <= 0) return
        val alignedW = align8(width)
        val alignedH = align8(height)
        carWidth = alignedW
        carHeight = alignedH
        AaSettings.carWidth = alignedW
        AaSettings.carHeight = alignedH
        Log.i(TAG, "Stream 0 encoder init ${width}x${height} (aligned ${alignedW}x${alignedH})")
    }

    fun onStreamCreated(surface: Surface?, displayState: Any?) {
        val ctx = appContext ?: return
        val (w, h) = resolveDimensions()
        carWidth = w
        carHeight = h
        AaSettings.carWidth = w
        AaSettings.carHeight = h
        registerMainPresentationManager()
        ensureTouchStreamActive()
        hideHuOverlayChrome()

        streamOwned = true
        streamSurface = surface
        displayStateInterface = displayState
        status = "Starting car display (${w}×${h})…"
        Log.i(TAG, "Stream 0 created ${w}x${h} initialSurface=${surface != null}")

        AaBridgeService.start(ctx)
        AaBridgeService.active?.syncFromBridge()

        main.postDelayed({ notifyDisplayReady(displayState) }, 150L)
    }

    fun onSurfaceUpdated(surface: Surface?) {
        if (!streamOwned) return
        streamSurface = surface
        Log.i(TAG, "Stream 0 surface updated valid=${surface?.isValid ?: false}")
        val svc = AaBridgeService.active
        if (svc != null) {
            svc.onSurfaceUpdated(surface, carWidth, carHeight)
        } else if (surface != null && surface.isValid) {
            appContext?.let { AaBridgeService.start(it) }
        }
    }

    fun onStreamResumed() {
        if (!streamOwned) return
        Log.d(TAG, "Stream 0 resumed")
        AaBridgeService.active?.onStreamResumed()
    }

    fun onStreamDestroyed() {
        val wasOwned = streamOwned
        streamOwned = false
        streamSurface = null
        val ds = displayStateInterface
        displayStateInterface = null
        if (ds != null) {
            runCatching { SdkBridge.call(ds, "onDisplayDestory", none) }
        }
        if (wasOwned || AaBridgeService.active != null) {
            Log.i(TAG, "Stream 0 destroyed")
            appContext?.let { AaBridgeService.stop(it) }
        }
        status = if (castConnected) "Car connected · Android Auto stopped" else "Not connected to car"
    }

    fun dispatchTouch(copy: MotionEvent) {
        val svc = AaBridgeService.active
        if (!streamOwned || svc == null) {
            copy.recycle()
            return
        }
        svc.dispatchTouch(copy)
    }

    fun launchOnCar(context: Context) {
        SdkBridge.requireReady()
        check(AaSettings.isEnabled(context)) { "Enable Android Auto mode first." }
        check(isCarConnected()) { "Connect to the head unit via USB or Wi-Fi mirroring first." }
        if (streamOwned) {
            val svc = AaBridgeService.active
            if (svc != null) svc.openAndroidAuto() else AaBridgeService.start(context)
        } else {
            SdkBridge.call(
                SdkBridge.type("com.qinggan.app.arielapp.capability.cast.stable.StableAppSyncManager"),
                "pullUpQingCastDisplay",
                none,
            )
            status = "Requested car display (waiting for head unit…)"
        }
    }

    fun stopOnCar() {
        onStreamDestroyed()
        if (SdkBridge.isReady()) {
            runCatching {
                SdkBridge.call(
                    SdkBridge.type("com.qinggan.app.arielapp.capability.cast.stable.StableAppSyncManager"),
                    "backQingCastDisplay",
                    none,
                )
            }
        }
    }

    fun restartAaSession() {
        AaBridgeService.active?.restartAaSession()
    }

    private fun notifyDisplayReady(expectedState: Any?) {
        if (!streamOwned || expectedState == null || displayStateInterface !== expectedState) return
        runCatching {
            SdkBridge.call(expectedState, "onDisplayReady", none)
            Log.i(TAG, "Notified QingLink MainChannel display ready")
        }.onFailure {
            Log.w(TAG, "onDisplayReady failed: ${it.message}")
        }
    }

    private fun registerMainPresentationManager() {
        runCatching {
            val stableMgr = SdkBridge.singleton("com.qinggan.app.arielapp.capability.cast.stable.StablePresentationManager")
            val baseType = SdkBridge.type("com.qinggan.app.castlib.castview.AbstractCastViewManager")
            SdkBridge.call(
                SdkBridge.type("com.qinggan.app.castlib.AppCastLibManager"),
                "setPresentationManager",
                arrayOf(Int::class.javaPrimitiveType!!, baseType),
                0,
                stableMgr,
            )
        }.onFailure {
            Log.w(TAG, "Failed to register StablePresentationManager: ${it.message}")
        }
    }

    private fun ensureTouchStreamActive() {
        runCatching {
            val touchMgr = SdkBridge.singleton("com.qinggan.app.arielapp.capability.cast.ArielCastTouchManager")
            SdkBridge.call(
                touchMgr,
                "onPluginCastStart",
                arrayOf(String::class.java),
                "START_ON_STABLE_VERSION",
            )
            Log.i(TAG, "Ensured QingLink TouchStream listener is registered")
        }.onFailure {
            Log.w(TAG, "Failed to ensure TouchStream listener: ${it.message}")
        }
    }

    private fun hideHuOverlayChrome() {
        runCatching {
            val winMgr = SdkBridge.singleton("com.qinggan.litelib.syncvehicle.windowmodel.ArielWideWindowModelManager")
            val modelClass = SdkBridge.type("com.qinggan.castvehicleadapter.platform.base.DefaultViewModel")
            val ctor = modelClass.getConstructor(
                Boolean::class.javaPrimitiveType!!,
                Boolean::class.javaPrimitiveType!!,
                Boolean::class.javaPrimitiveType!!,
                Boolean::class.javaPrimitiveType!!,
            )
            val model = ctor.newInstance(false, false, false, false)
            winMgr.javaClass.getMethod("refreshWindowView", SdkBridge.type("com.qinggan.app.castlib.BaseControlViewModel"))
                .invoke(winMgr, model)
            Log.i(TAG, "Requested HU chrome hide via ArielWideWindowModelManager")
        }.onFailure {
            Log.w(TAG, "Failed to hide HU overlay chrome: ${it.message}")
        }
    }

    private fun resolveDimensions(): Pair<Int, Int> {
        if (carWidth > 0 && carHeight > 0) return carWidth to carHeight
        val fallback = runCatching {
            val constants = SdkBridge.type("com.qinggan.app.arielapp.capability.cast.contract.CastConstant")
            val w = constants.getField("VEHICLE_SCREEN_W").getInt(null)
            val h = constants.getField("VEHICLE_SCREEN_H").getInt(null)
            if (w > 0 && h > 0) align8(w) to align8(h) else null
        }.getOrNull()
        return fallback ?: (1280 to 720)
    }

    private fun align8(value: Int): Int = ((value + 7) / 8) * 8

    private fun isSdkCasting(): Boolean {
        if (!SdkBridge.isReady()) return false
        return runCatching {
            val mgr = SdkBridge.singleton("com.qinggan.app.arielapp.capability.cast.ArielCastManager")
            SdkBridge.call(mgr, "isCasting", none) as Boolean
        }.getOrDefault(false)
    }

    private fun isSdkStableMode(): Boolean {
        if (!SdkBridge.isReady()) return false
        return runCatching {
            val stable = SdkBridge.singleton("com.qinggan.castcore.stablemode.AppStableVersionManager")
            SdkBridge.call(stable, "inStableMode", none) as Boolean
        }.getOrDefault(false)
    }
}
