package dev.wuling.essentials.aa

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.atomic.AtomicBoolean

/**
 * On-phone interactive Android Auto preview screen supporting both a WYSIWYG Almaz RS safe-area
 * simulation and full-screen phone mode, with cutout-safe controls and live DPI switching.
 *
 * Adapted from alimorgaan/AA-Bridge (GPL-3.0).
 */
class AaPreviewActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private var decoder: AaVideoDecoder? = null
    private var session: AaSession? = null
    private var currentSurface: Surface? = null
    private var textureView: TextureView? = null

    private lateinit var previewHost: FrameLayout
    private lateinit var previewStage: FrameLayout
    private lateinit var area: FrameLayout
    private lateinit var topBarLabel: TextView
    private lateinit var bottomBarLabel: TextView
    private lateinit var modePill: TextView
    private lateinit var dpiPill: TextView
    private lateinit var overlay: LinearLayout
    private lateinit var statusTitle: TextView
    private lateinit var statusBody: TextView
    private lateinit var openAaButton: Button
    private lateinit var retryButton: Button

    @Volatile private var carSimMode = true
    @Volatile private var currentConfig: AaServiceDiscovery.Config? = null
    @Volatile private var currentLayout: AaCarPresentation.ViewportLayout? = null
    @Volatile private var destroyed = false
    private val videoShown = AtomicBoolean(false)
    private var gestureActive = false
    private var lastMoveAt = 0L

    private val pendingRestart = Runnable {
        if (!isFinishing && !isDestroyed && !destroyed) {
            prepareFreshTextureAndStart()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0A0E12"))
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#11161C"))
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        topBar.setOnApplyWindowInsetsListener { v, insets ->
            val topInset = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                insets.getInsets(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()).top
            } else {
                @Suppress("DEPRECATION")
                insets.systemWindowInsetTop
            }
            v.setPadding(dp(12), topInset + dp(8), dp(12), dp(8))
            insets
        }

        modePill = topPillButton {
            carSimMode = !carSimMode
            reconfigurePreview()
        }
        dpiPill = topPillButton { pickPreviewDpi() }
        val closeButton = TextView(this).apply {
            text = "✕"
            textSize = 17f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#26323D"))
                cornerRadius = dp(18).toFloat()
            }
            setOnClickListener { finish() }
        }

        topBar.addView(modePill, LinearLayout.LayoutParams(-2, dp(36)).apply { marginEnd = dp(8) })
        topBar.addView(dpiPill, LinearLayout.LayoutParams(-2, dp(36)))
        topBar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        topBar.addView(closeButton, LinearLayout.LayoutParams(dp(36), dp(36)))
        root.addView(topBar, LinearLayout.LayoutParams(-1, -2))

        previewHost = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }
        previewStage = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            clipChildren = true
        }
        area = FrameLayout(this).apply {
            clipChildren = true
            setBackgroundColor(Color.BLACK)
        }
        topBarLabel = barStripLabel("Almaz top bar")
        bottomBarLabel = barStripLabel("Almaz bottom bar")

        previewStage.addView(area, FrameLayout.LayoutParams(-1, -1))
        previewStage.addView(topBarLabel, FrameLayout.LayoutParams(-1, 0, Gravity.TOP))
        previewStage.addView(bottomBarLabel, FrameLayout.LayoutParams(-1, 0, Gravity.BOTTOM))
        previewHost.addView(previewStage, FrameLayout.LayoutParams(1, 1, Gravity.CENTER))

        previewStage.setOnTouchListener { _, ev ->
            handleStageTouch(ev)
            true
        }
        previewHost.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            if (v.width > 0 && v.height > 0) {
                applyStageLayout(v.width, v.height)
            }
        }

        overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(28), dp(24), dp(28), dp(24))
            setBackgroundColor(Color.parseColor("#E60A0E12"))
        }
        statusTitle = TextView(this).apply {
            text = "Checking Android Auto server…"
            textSize = 21f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        statusBody = TextView(this).apply {
            text = "Connecting to 127.0.0.1:${AndroidAutoServer.PORT}"
            textSize = 15f
            setTextColor(Color.parseColor("#A0B6BA"))
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(20))
        }
        openAaButton = actionButton("Open Android Auto settings", primary = true) {
            if (!AndroidAutoServer.openSettings(this)) {
                statusBody.text = "Android Auto app (com.google.android.projection.gearhead) was not found."
            }
        }.apply { visibility = View.GONE }
        retryButton = actionButton("Retry", primary = false) {
            reconfigurePreview()
        }.apply { visibility = View.GONE }
        val closeOverlayButton = actionButton("Close", primary = false) { finish() }

        overlay.addView(statusTitle)
        overlay.addView(statusBody)
        overlay.addView(openAaButton, btnParams())
        overlay.addView(retryButton, btnParams())
        overlay.addView(closeOverlayButton, btnParams())
        previewHost.addView(overlay, FrameLayout.LayoutParams(-1, -1))

        root.addView(previewHost, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        prepareFreshTextureAndStart()
    }

    private fun prepareFreshTextureAndStart() {
        stopSession()
        videoShown.set(false)
        val config = AaServiceDiscovery.configFromSettings(this, preview = true, previewCarSim = carSimMode)
        currentConfig = config
        updateControlsUi()

        overlay.visibility = View.VISIBLE
        statusTitle.text = "Checking Android Auto server…"
        statusBody.text = "Probing 127.0.0.1:${AndroidAutoServer.PORT}"
        openAaButton.visibility = View.GONE
        retryButton.visibility = View.GONE

        val tv = TextureView(this)
        tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                st.setDefaultBufferSize(config.resolution.width, config.resolution.height)
                currentSurface?.release()
                val surface = Surface(st)
                currentSurface = surface
                checkAndStart(config, surface)
            }

            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = Unit

            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                stopPlaybackOnly()
                currentSurface?.release()
                currentSurface = null
                return true
            }

            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
                if (videoShown.compareAndSet(false, true)) {
                    runOnUiThread { overlay.visibility = View.GONE }
                }
            }
        }
        textureView = tv
        area.removeAllViews()
        area.addView(tv, FrameLayout.LayoutParams(1, 1, Gravity.CENTER))

        if (previewHost.width > 0 && previewHost.height > 0) {
            applyStageLayout(previewHost.width, previewHost.height)
        }
    }

    private fun reconfigurePreview() {
        main.removeCallbacks(pendingRestart)
        stopSession()
        currentConfig = null
        videoShown.set(false)
        updateControlsUi()
        overlay.visibility = View.VISIBLE
        statusTitle.text = "Applying preview settings…"
        statusBody.text = "Restarting Android Auto session"
        openAaButton.visibility = View.GONE
        retryButton.visibility = View.GONE
        main.postDelayed(pendingRestart, 300L)
    }

    private fun checkAndStart(config: AaServiceDiscovery.Config, surface: Surface) {
        if (destroyed || isFinishing || isDestroyed) return
        videoShown.set(false)
        overlay.visibility = View.VISIBLE
        statusTitle.text = "Checking Android Auto server…"
        statusBody.text = "Probing 127.0.0.1:${AndroidAutoServer.PORT}"
        openAaButton.visibility = View.GONE
        retryButton.visibility = View.GONE

        Thread({
            val listening = AndroidAutoServer.isListening()
            runOnUiThread {
                if (destroyed || isFinishing || isDestroyed || currentSurface !== surface || !surface.isValid) {
                    return@runOnUiThread
                }
                if (!listening) {
                    statusTitle.text = "Start Android Auto head unit server"
                    statusBody.text = if (AndroidAutoServer.isInstalled(this)) {
                        "1. Open Android Auto settings\n2. Enable Developer mode (tap Version 10 times)\n3. Tap ⋮ → Start head unit server, then return and tap Retry."
                    } else {
                        "Android Auto (com.google.android.projection.gearhead) is not installed or disabled on this phone."
                    }
                    openAaButton.visibility = View.VISIBLE
                    retryButton.visibility = View.VISIBLE
                    return@runOnUiThread
                }
                startPreviewSession(config, surface)
            }
        }, "AA-preview-probe").start()
    }

    private fun startPreviewSession(config: AaServiceDiscovery.Config, surface: Surface) {
        if (!surface.isValid) return
        stopPlaybackOnly()
        videoShown.set(false)
        statusTitle.text = "Starting Android Auto…"
        statusBody.text = "Negotiating ${config.resolution.width}×${config.resolution.height} @ ${config.density} DPI"
        val dec = AaVideoDecoder(config.resolution.width, config.resolution.height)
        dec.start(surface)
        decoder = dec

        val s = AaSession(this, AaSession.Config(preview = true, previewCarSim = carSimMode))
        s.onStatus = { msg ->
            if (!videoShown.get()) {
                runOnUiThread {
                    if (!destroyed && !isFinishing && !isDestroyed && !videoShown.get()) {
                        statusBody.text = msg
                    }
                }
            }
        }
        s.onAttemptFailed = { attempt, maxAttempts, error ->
            if (!videoShown.get()) {
                runOnUiThread {
                    if (!destroyed && !isFinishing && !isDestroyed && !videoShown.get()) {
                        overlay.visibility = View.VISIBLE
                        statusTitle.text = "Waiting for Android Auto…"
                        statusBody.text = "Attempt $attempt/$maxAttempts failed ($error).\nIf Android Auto is stuck, stop and restart its head unit server in AA settings, then tap Retry."
                        openAaButton.visibility = View.VISIBLE
                        retryButton.visibility = View.VISIBLE
                    }
                }
            }
        }
        s.onGaveUp = {
            runOnUiThread {
                if (!destroyed && !isFinishing && !isDestroyed) {
                    overlay.visibility = View.VISIBLE
                    statusTitle.text = "Android Auto did not respond"
                    statusBody.text = s.lastError ?: "Stop and restart Android Auto's head unit server, then tap Retry."
                    openAaButton.visibility = View.VISIBLE
                    retryButton.visibility = View.VISIBLE
                }
            }
        }
        s.onEnded = {
            runOnUiThread { if (!isFinishing) finish() }
        }
        s.attachVideoSink { ts, nal ->
            decoder?.feed(ts, nal)
        }
        session = s
        s.start()
    }

    private fun applyStageLayout(availW: Int, availH: Int) {
        val config = currentConfig ?: return
        val simW = if (AaSettings.carWidth > 0) AaSettings.carWidth else AaServiceDiscovery.DEFAULT_CAR_WIDTH
        val simH = if (AaSettings.carHeight > 0) AaSettings.carHeight else AaServiceDiscovery.DEFAULT_CAR_HEIGHT

        val stageW: Int
        val stageH: Int
        val layout: AaCarPresentation.ViewportLayout
        if (carSimMode) {
            val pad = dp(8)
            val usableW = (availW - pad).coerceAtLeast(1)
            val usableH = (availH - pad).coerceAtLeast(1)
            val scale = minOf(usableW.toFloat() / simW, usableH.toFloat() / simH)
            stageW = (simW * scale).toInt().coerceAtLeast(1)
            stageH = (simH * scale).toInt().coerceAtLeast(1)
            val (topInsetPx, bottomInsetPx) = AaSettings.safeInsetsPx(this, simW, simH)
            val scaledTop = (topInsetPx * scale).toInt()
            val scaledBottom = (bottomInsetPx * scale).toInt()
            val fillMode = AaSettings.fitMode(this) == AaSettings.FitMode.FILL
            layout = AaCarPresentation.computeLayout(
                displayWidth = stageW,
                displayHeight = stageH,
                topInsetPx = scaledTop,
                bottomInsetPx = scaledBottom,
                videoWidth = config.resolution.width,
                videoHeight = config.resolution.height,
                widthMargin = config.widthMargin,
                heightMargin = config.heightMargin,
                fillMode = fillMode,
            )
            previewStage.background = GradientDrawable().apply {
                setColor(Color.BLACK)
                setStroke(dp(1), Color.parseColor("#26323D"))
            }
        } else {
            val resW = config.resolution.width
            val resH = config.resolution.height
            val scale = minOf(availW.toFloat() / resW, availH.toFloat() / resH)
            stageW = (resW * scale).toInt().coerceAtLeast(1)
            stageH = (resH * scale).toInt().coerceAtLeast(1)
            layout = AaCarPresentation.computeLayout(
                displayWidth = stageW,
                displayHeight = stageH,
                topInsetPx = 0,
                bottomInsetPx = 0,
                videoWidth = resW,
                videoHeight = resH,
                widthMargin = 0,
                heightMargin = 0,
                fillMode = false,
            )
            previewStage.setBackgroundColor(Color.BLACK)
        }
        currentLayout = layout
        val desiredBottom = (stageH - layout.areaTop - layout.areaHeight).coerceAtLeast(0)

        previewStage.post {
            val stageLp = previewStage.layoutParams as FrameLayout.LayoutParams
            if (stageLp.width != stageW || stageLp.height != stageH) {
                stageLp.width = stageW
                stageLp.height = stageH
                previewStage.layoutParams = stageLp
            }
            val areaLp = area.layoutParams as FrameLayout.LayoutParams
            if (areaLp.topMargin != layout.areaTop || areaLp.bottomMargin != desiredBottom) {
                areaLp.topMargin = layout.areaTop
                areaLp.bottomMargin = desiredBottom
                area.layoutParams = areaLp
            }
            val tv = textureView
            if (tv != null) {
                val texLp = tv.layoutParams as FrameLayout.LayoutParams
                if (texLp.width != layout.textureWidth || texLp.height != layout.textureHeight) {
                    texLp.width = layout.textureWidth
                    texLp.height = layout.textureHeight
                    tv.layoutParams = texLp
                }
            }
            val showTopBar = carSimMode && layout.areaTop > 0
            topBarLabel.visibility = if (showTopBar) View.VISIBLE else View.GONE
            val topLp = topBarLabel.layoutParams as FrameLayout.LayoutParams
            if (topLp.height != layout.areaTop) {
                topLp.height = layout.areaTop
                topBarLabel.layoutParams = topLp
            }
            val showBottomBar = carSimMode && desiredBottom > 0
            bottomBarLabel.visibility = if (showBottomBar) View.VISIBLE else View.GONE
            val botLp = bottomBarLabel.layoutParams as FrameLayout.LayoutParams
            if (botLp.height != desiredBottom) {
                botLp.height = desiredBottom
                bottomBarLabel.layoutParams = botLp
            }
        }
    }

    private fun handleStageTouch(ev: MotionEvent) {
        if (ev.pointerCount <= 0) return
        val cfg = currentConfig ?: return
        val lay = currentLayout ?: return
        val masked = ev.actionMasked
        if (masked == MotionEvent.ACTION_DOWN) {
            val y0 = ev.getY(0)
            if (y0 < lay.areaTop || y0 > (lay.areaTop + lay.areaHeight)) {
                gestureActive = false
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
        val contentW = (cfg.resolution.width - cfg.widthMargin).coerceAtLeast(1)
        val contentH = (cfg.resolution.height - cfg.heightMargin).coerceAtLeast(1)
        val pointers = (0 until ev.pointerCount).map { i ->
            val (aaX, aaY) = AaCarPresentation.mapPointToAa(ev.getX(i), ev.getY(i), lay, contentW, contentH)
            Triple(aaX, aaY, ev.getPointerId(i))
        }
        if (masked == MotionEvent.ACTION_UP || masked == MotionEvent.ACTION_CANCEL) {
            gestureActive = false
        }
        session?.sendTouch(pointers, ev.actionIndex.coerceIn(0, pointers.lastIndex), action)
    }

    private fun updateControlsUi() {
        val simW = if (AaSettings.carWidth > 0) AaSettings.carWidth else AaServiceDiscovery.DEFAULT_CAR_WIDTH
        val simH = if (AaSettings.carHeight > 0) AaSettings.carHeight else AaServiceDiscovery.DEFAULT_CAR_HEIGHT
        modePill.text = if (carSimMode) "Almaz RS (${simW}×${simH})" else "Full phone"
        modePill.background = GradientDrawable().apply {
            setColor(Color.parseColor("#1D2830"))
            cornerRadius = dp(18).toFloat()
            if (carSimMode) setStroke(dp(1), Color.parseColor("#2DD4BF"))
        }

        val configuredDpi = AaSettings.configuredDpi(this)
        val effDpi = (currentConfig ?: AaServiceDiscovery.configFromSettings(this, preview = true, previewCarSim = carSimMode)).density
        dpiPill.text = when {
            configuredDpi == 0 -> "DPI: Auto ($effDpi)"
            effDpi < configuredDpi -> "DPI: $effDpi (capped)"
            else -> "DPI: $effDpi"
        }
        dpiPill.background = GradientDrawable().apply {
            setColor(Color.parseColor("#1D2830"))
            cornerRadius = dp(18).toFloat()
        }
    }

    private fun pickPreviewDpi() {
        val downscale = AaSettings.downscale720p(this)
        val autoDpi = AaSettings.computeAutoDpi(
            if (downscale) 720 else 1080,
            if (downscale) 1280 else 1920,
        )
        val choices = AaSettings.DPI_PRESETS
        val labels = AaSettings.dpiPresetLabels(autoDpi)
        val current = choices.indexOf(AaSettings.configuredDpi(this))
        AlertDialog.Builder(this).setTitle("Preview & car DPI")
            .setSingleChoiceItems(labels, current) { d, idx ->
                AaSettings.setConfiguredDpi(this, choices[idx])
                d.dismiss()
                reconfigurePreview()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun stopPlaybackOnly() {
        session?.stop()
        session = null
        decoder?.stop()
        decoder = null
    }

    private fun stopSession() {
        stopPlaybackOnly()
        textureView?.surfaceTextureListener = null
        area.removeAllViews()
        textureView = null
        currentSurface?.release()
        currentSurface = null
    }

    override fun onDestroy() {
        destroyed = true
        main.removeCallbacks(pendingRestart)
        stopSession()
        super.onDestroy()
    }

    private fun topPillButton(onClick: () -> Unit) = TextView(this).apply {
        textSize = 13f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        setPadding(dp(12), dp(6), dp(12), dp(6))
        isSingleLine = true
        setOnClickListener { onClick() }
    }

    private fun barStripLabel(label: String) = TextView(this).apply {
        text = label
        textSize = 10f
        setTextColor(Color.parseColor("#64748B"))
        gravity = Gravity.CENTER
        visibility = View.GONE
    }

    private fun actionButton(label: String, primary: Boolean, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 15f
        setTextColor(Color.WHITE)
        setPadding(dp(20), dp(12), dp(20), dp(12))
        background = GradientDrawable().apply {
            setColor(if (primary) Color.parseColor("#0D9488") else Color.parseColor("#1D2830"))
            cornerRadius = dp(12).toFloat()
        }
        setOnClickListener { onClick() }
    }

    private fun btnParams() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply { topMargin = dp(10) }

    private fun dp(v: Int) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        v.toFloat(),
        resources.displayMetrics,
    ).toInt()
}
