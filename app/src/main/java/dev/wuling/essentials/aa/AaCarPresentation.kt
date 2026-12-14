package dev.wuling.essentials.aa

import android.annotation.SuppressLint
import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import java.util.concurrent.atomic.AtomicInteger

/**
 * Car-side Presentation rendering decoded Android Auto H.264 video via TextureView inside an
 * unobstructed safe viewport and forwarding live multi-touch events into AA coordinate space.
 *
 * Adapted from alimorgaan/AA-Bridge (GPL-3.0).
 */
class AaCarPresentation(
    context: Context,
    display: Display,
    private val videoWidth: Int,
    private val videoHeight: Int,
    private val widthMargin: Int = 0,
    private val heightMargin: Int = 0,
    private val topInsetPx: Int = 0,
    private val bottomInsetPx: Int = 0,
    private val onSurface: (Surface?) -> Unit,
    private val onTouch: (pointers: List<Triple<Int, Int, Int>>, actionIndex: Int, action: Int) -> Unit,
) : Presentation(context, display) {

    data class ViewportLayout(
        val areaLeft: Int,
        val areaTop: Int,
        val areaWidth: Int,
        val areaHeight: Int,
        val textureWidth: Int,
        val textureHeight: Int,
        val contentLeft: Float,
        val contentTop: Float,
        val contentRight: Float,
        val contentBottom: Float,
    )

    companion object {
        private const val TAG = "WulingAA"

        fun computeLayout(
            displayWidth: Int,
            displayHeight: Int,
            topInsetPx: Int,
            bottomInsetPx: Int,
            videoWidth: Int,
            videoHeight: Int,
            widthMargin: Int,
            heightMargin: Int,
            fillMode: Boolean,
        ): ViewportLayout {
            val safeW = displayWidth.coerceAtLeast(1)
            val safeH = displayHeight.coerceAtLeast(1)
            val top = topInsetPx.coerceIn(0, (safeH - 1).coerceAtLeast(0))
            val bottom = bottomInsetPx.coerceIn(0, (safeH - top - 1).coerceAtLeast(0))
            val areaH = (safeH - top - bottom).coerceAtLeast(1)
            val contentW = (videoWidth - widthMargin).coerceAtLeast(1)
            val contentH = (videoHeight - heightMargin).coerceAtLeast(1)
            val scale = if (fillMode) {
                maxOf(safeW.toFloat() / contentW, areaH.toFloat() / contentH)
            } else {
                minOf(safeW.toFloat() / contentW, areaH.toFloat() / contentH)
            }
            val textureW = (videoWidth * scale).toInt().coerceAtLeast(1)
            val textureH = (videoHeight * scale).toInt().coerceAtLeast(1)
            val visW = contentW * scale
            val visH = contentH * scale
            val contentLeft = (safeW - visW) / 2f
            val contentTop = top + (areaH - visH) / 2f
            return ViewportLayout(
                areaLeft = 0,
                areaTop = top,
                areaWidth = safeW,
                areaHeight = areaH,
                textureWidth = textureW,
                textureHeight = textureH,
                contentLeft = contentLeft,
                contentTop = contentTop,
                contentRight = contentLeft + visW,
                contentBottom = contentTop + visH,
            )
        }

        fun mapPointToAa(
            huX: Float,
            huY: Float,
            layout: ViewportLayout,
            contentWidth: Int,
            contentHeight: Int,
        ): Pair<Int, Int> {
            val safeContentW = contentWidth.coerceAtLeast(1)
            val safeContentH = contentHeight.coerceAtLeast(1)
            val spanW = (layout.contentRight - layout.contentLeft).coerceAtLeast(1f)
            val spanH = (layout.contentBottom - layout.contentTop).coerceAtLeast(1f)
            val normX = (huX - layout.contentLeft) / spanW
            val normY = (huY - layout.contentTop) / spanH
            val aaX = (normX * safeContentW).toInt().coerceIn(0, safeContentW - 1)
            val aaY = (normY * safeContentH).toInt().coerceIn(0, safeContentH - 1)
            return aaX to aaY
        }
    }

    private var surface: Surface? = null
    @Volatile private var currentLayout: ViewportLayout? = null
    private var lastMoveAt = 0L
    private var gestureActive = false
    private val touchLogCount = AtomicInteger(0)

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setCancelable(false)
        window?.apply {
            decorView.setPadding(0, 0, 0, 0)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        }

        val root = FrameLayout(context).apply { setBackgroundColor(Color.BLACK) }
        val area = FrameLayout(context)
        val texture = TextureView(context)
        val starting = TextView(context).apply {
            text = "Starting Android Auto…"
            textSize = 22f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }

        texture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                st.setDefaultBufferSize(videoWidth, videoHeight)
                surface = Surface(st).also(onSurface)
            }

            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = Unit

            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                onSurface(null)
                surface?.release()
                surface = null
                return true
            }

            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
                if (starting.visibility != View.GONE) starting.visibility = View.GONE
            }
        }

        texture.setOnTouchListener { v, ev ->
            if (v.width <= 0 || v.height <= 0) return@setOnTouchListener true
            val action = when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> 0
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> 1
                MotionEvent.ACTION_MOVE -> {
                    val now = SystemClock.uptimeMillis()
                    if (now - lastMoveAt < 30) return@setOnTouchListener true
                    lastMoveAt = now
                    2
                }
                else -> return@setOnTouchListener true
            }
            val contentWidth = (videoWidth - widthMargin).coerceAtLeast(1)
            val contentHeight = (videoHeight - heightMargin).coerceAtLeast(1)
            val pointers = (0 until ev.pointerCount).map { i ->
                val fullX = (ev.getX(i) / v.width * videoWidth).toInt()
                val fullY = (ev.getY(i) / v.height * videoHeight).toInt()
                val x = (fullX - widthMargin / 2).coerceIn(0, contentWidth - 1)
                val y = (fullY - heightMargin / 2).coerceIn(0, contentHeight - 1)
                Triple(x, y, ev.getPointerId(i))
            }
            onTouch(pointers, ev.actionIndex.coerceIn(0, pointers.lastIndex), action)
            true
        }

        area.clipChildren = true
        area.addView(texture, FrameLayout.LayoutParams(0, 0, Gravity.CENTER))
        root.addView(
            area,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply {
                topMargin = topInsetPx
                bottomMargin = bottomInsetPx
            },
        )
        root.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
            val rw = r - l
            val rh = b - t
            if (rw <= 0 || rh <= 0) return@addOnLayoutChangeListener
            val fillMode = AaSettings.fitMode(context) == AaSettings.FitMode.FILL
            val layout = computeLayout(
                displayWidth = rw,
                displayHeight = rh,
                topInsetPx = topInsetPx,
                bottomInsetPx = bottomInsetPx,
                videoWidth = videoWidth,
                videoHeight = videoHeight,
                widthMargin = widthMargin,
                heightMargin = heightMargin,
                fillMode = fillMode,
            )
            currentLayout = layout
            val areaLp = area.layoutParams as FrameLayout.LayoutParams
            val desiredBottom = (rh - layout.areaTop - layout.areaHeight).coerceAtLeast(0)
            if (areaLp.topMargin != layout.areaTop || areaLp.bottomMargin != desiredBottom) {
                areaLp.topMargin = layout.areaTop
                areaLp.bottomMargin = desiredBottom
                area.post { area.layoutParams = areaLp }
            }
            val texLp = texture.layoutParams as FrameLayout.LayoutParams
            if (texLp.width != layout.textureWidth || texLp.height != layout.textureHeight) {
                texLp.width = layout.textureWidth
                texLp.height = layout.textureHeight
                texture.post { texture.layoutParams = texLp }
            }
        }

        area.addView(starting, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)
    }

    /** Routes QingLink car-display MotionEvents directly to AA without Presentation hit-testing. */
    fun handleCarTouch(ev: MotionEvent, carWidth: Int, carHeight: Int) {
        if (ev.pointerCount <= 0) return
        val fillMode = AaSettings.fitMode(context) == AaSettings.FitMode.FILL
        val fallbackW = if (carWidth > 0) carWidth else videoWidth
        val fallbackH = if (carHeight > 0) carHeight else videoHeight
        val layout = currentLayout ?: computeLayout(
            displayWidth = fallbackW,
            displayHeight = fallbackH,
            topInsetPx = topInsetPx,
            bottomInsetPx = bottomInsetPx,
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            widthMargin = widthMargin,
            heightMargin = heightMargin,
            fillMode = fillMode,
        )
        val rawY0 = ev.getY(0)
        val masked = ev.actionMasked
        if (masked == MotionEvent.ACTION_DOWN) {
            if (rawY0 < layout.areaTop || rawY0 > (layout.areaTop + layout.areaHeight)) {
                gestureActive = false
                val seq = touchLogCount.incrementAndGet()
                if (seq <= 5) {
                    Log.i(TAG, "Ignoring HU touch outside safe viewport y=$rawY0 areaY=${layout.areaTop}..${layout.areaTop + layout.areaHeight}")
                }
                return
            }
            gestureActive = true
        } else if (!gestureActive) {
            return
        }

        val action = when (masked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> 0
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> 1
            MotionEvent.ACTION_MOVE -> {
                val now = SystemClock.uptimeMillis()
                if (now - lastMoveAt < 30) return
                lastMoveAt = now
                2
            }
            else -> return
        }
        val contentWidth = (videoWidth - widthMargin).coerceAtLeast(1)
        val contentHeight = (videoHeight - heightMargin).coerceAtLeast(1)
        val pointers = (0 until ev.pointerCount).map { i ->
            val (aaX, aaY) = mapPointToAa(ev.getX(i), ev.getY(i), layout, contentWidth, contentHeight)
            Triple(aaX, aaY, ev.getPointerId(i))
        }
        if (masked == MotionEvent.ACTION_UP || masked == MotionEvent.ACTION_CANCEL) {
            gestureActive = false
        }
        if (action != 2 || touchLogCount.get() < 5) {
            val seq = touchLogCount.incrementAndGet()
            if (seq <= 5 || seq % 50 == 0) {
                val p0 = pointers.first()
                Log.i(
                    TAG,
                    "HU touch #$seq action=$action hu=(${ev.getX(0)},${ev.getY(0)}) " +
                        "area=${layout.areaLeft},${layout.areaTop}+${layout.areaWidth}x${layout.areaHeight} -> aa=(${p0.first},${p0.second})",
                )
            }
        }
        onTouch(pointers, ev.actionIndex.coerceIn(0, pointers.lastIndex), action)
    }
}
