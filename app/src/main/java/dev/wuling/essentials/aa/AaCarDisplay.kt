package dev.wuling.essentials.aa

import android.app.Presentation
import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.InputDevice
import android.view.MotionEvent
import android.view.Surface
import android.view.WindowManager
import java.util.concurrent.atomic.AtomicInteger

/**
 * Owns the app-private VirtualDisplay (flags = 0, invisible to DeX) backed by QingLink's
 * Stream 0 encoder Surface and renders either [AaStatusPresentation] or [AaCarPresentation].
 *
 * Adapted from alimorgaan/AA-Bridge (GPL-3.0).
 */
class AaCarDisplay(
    private val context: Context,
    private val onOpenAa: () -> Unit,
) {
    enum class Mode { STATUS, AA }

    private val main = Handler(Looper.getMainLooper())
    private var carDisplay: VirtualDisplay? = null
    private var presentation: Presentation? = null
    private var currentWidth = 0
    private var currentHeight = 0

    @Volatile var mode = Mode.STATUS
        private set

    @Volatile var screen = CarScreen.STARTING
        private set

    private var aaConfig: AaServiceDiscovery.Config? = null
    private var aaOnSurface: ((Surface?) -> Unit)? = null
    private var aaOnTouch: ((pointers: List<Triple<Int, Int, Int>>, actionIndex: Int, action: Int) -> Unit)? = null
    private val dispatchLogCount = AtomicInteger(0)

    fun attach(surface: Surface?, w: Int, h: Int) = main.post {
        val dpi = (minOf(w, h) / 720f * 213).toInt().coerceIn(120, 320)
        val existing = carDisplay
        if (existing == null) {
            val dm = context.getSystemService(DisplayManager::class.java)
            carDisplay = dm?.createVirtualDisplay("WulingAA", w, h, dpi, surface, 0)
            currentWidth = w
            currentHeight = h
            if (carDisplay == null) {
                Log.e(TAG, "createVirtualDisplay returned null")
                return@post
            }
            Log.i(TAG, "Created private VirtualDisplay WulingAA ${w}x${h} dpi=$dpi surface=${surface != null}")
            showCurrent()
        } else {
            if (w != currentWidth || h != currentHeight) {
                existing.resize(w, h, dpi)
                currentWidth = w
                currentHeight = h
                Log.i(TAG, "Resized VirtualDisplay WulingAA ${w}x${h} dpi=$dpi")
            }
            existing.surface = surface
            if (presentation == null) {
                showCurrent()
            } else {
                presentation?.window?.decorView?.invalidate()
            }
        }
    }

    fun showStatus(screen: CarScreen) = main.post {
        if (mode == Mode.STATUS && this.screen == screen && presentation != null) return@post
        this.screen = screen
        mode = Mode.STATUS
        showCurrent()
    }

    fun showAa(
        config: AaServiceDiscovery.Config,
        onSurface: (Surface?) -> Unit,
        onTouch: (pointers: List<Triple<Int, Int, Int>>, actionIndex: Int, action: Int) -> Unit,
    ) = main.post {
        aaConfig = config
        aaOnSurface = onSurface
        aaOnTouch = onTouch
        mode = Mode.AA
        showCurrent()
    }

    private fun showCurrent() {
        val display = carDisplay?.display ?: return
        presentation?.dismiss()
        presentation = try {
            val cfg = aaConfig
            when {
                mode == Mode.AA && cfg != null -> aaPresentation(display, cfg)
                else -> {
                    mode = Mode.STATUS
                    val (topInset, bottomInset) = AaSettings.safeInsetsPx(context, currentWidth, currentHeight)
                    AaStatusPresentation(context, display, screen, onOpenAa, topInset, bottomInset)
                }
            }.also { it.show() }
        } catch (e: WindowManager.InvalidDisplayException) {
            Log.w(TAG, "Presentation failed on virtual display", e)
            null
        }
    }

    private fun aaPresentation(display: Display, cfg: AaServiceDiscovery.Config): Presentation {
        val (topInset, bottomInset) = AaSettings.safeInsetsPx(context, currentWidth, currentHeight)
        Log.i(
            TAG,
            "Presenting AA ${cfg.resolution.width}x${cfg.resolution.height} margins=${cfg.widthMargin}x${cfg.heightMargin} " +
                "insets=$topInset/$bottomInset on ${currentWidth}x${currentHeight}",
        )
        return AaCarPresentation(
            context = context,
            display = display,
            videoWidth = cfg.resolution.width,
            videoHeight = cfg.resolution.height,
            widthMargin = cfg.widthMargin,
            heightMargin = cfg.heightMargin,
            topInsetPx = topInset,
            bottomInsetPx = bottomInset,
            onSurface = { s -> aaOnSurface?.invoke(s) },
            onTouch = { pointers, actionIndex, action ->
                aaOnTouch?.invoke(pointers, actionIndex, action)
            },
        )
    }

    fun dispatchMotionEvent(copy: MotionEvent) {
        main.post {
            try {
                val masked = copy.actionMasked
                if (masked == MotionEvent.ACTION_DOWN || masked == MotionEvent.ACTION_UP) {
                    val seq = dispatchLogCount.incrementAndGet()
                    if (seq <= 5 || seq % 50 == 0) {
                        Log.i(
                            TAG,
                            "Display dispatch #$seq action=$masked pos=(${copy.x},${copy.y}) pres=${presentation?.javaClass?.simpleName}",
                        )
                    }
                }
                val p = presentation
                if (p is AaCarPresentation) {
                    p.handleCarTouch(copy, currentWidth, currentHeight)
                } else if (p is AaStatusPresentation) {
                    p.handleCarTouch(copy)
                } else if (p != null) {
                    copy.source = InputDevice.SOURCE_TOUCHSCREEN
                    p.window?.decorView?.dispatchTouchEvent(copy)
                }
            } finally {
                copy.recycle()
            }
        }
    }

    fun redraw() = main.post {
        presentation?.window?.decorView?.invalidate()
    }

    fun release() = main.post {
        presentation?.dismiss()
        presentation = null
        carDisplay?.release()
        carDisplay = null
        currentWidth = 0
        currentHeight = 0
    }

    private companion object {
        const val TAG = "WulingAA"
    }
}
