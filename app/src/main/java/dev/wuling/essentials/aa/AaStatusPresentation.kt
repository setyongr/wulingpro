package dev.wuling.essentials.aa

import android.app.Presentation
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

enum class CarScreen { STARTING, WAITING, NOT_RESPONDING, CLOSED }

/**
 * Full-screen head-unit message shown while Android Auto is starting, waiting for the
 * phone's head unit server, or closed by the driver.
 *
 * Adapted from alimorgaan/AA-Bridge (GPL-3.0).
 */
class AaStatusPresentation(
    context: Context,
    display: Display,
    private val screen: CarScreen,
    private val onOpenAa: () -> Unit,
    private val topInsetPx: Int = 0,
    private val bottomInsetPx: Int = 0,
) : Presentation(context, display) {

    private var actionButtonView: TextView? = null
    private var buttonPressed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setCancelable(false)
        window?.apply {
            decorView.setPadding(0, 0, 0, 0)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        }
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(40), dp(24), dp(40), dp(24))
        }
        val title = when (screen) {
            CarScreen.WAITING -> "Start Android Auto server on phone"
            CarScreen.STARTING -> "Starting Android Auto…"
            CarScreen.NOT_RESPONDING -> "Android Auto server not responding"
            CarScreen.CLOSED -> "Android Auto closed"
        }
        val needsDriver = screen == CarScreen.WAITING || screen == CarScreen.NOT_RESPONDING
        column.addView(text(title, 26f, if (needsDriver) AMBER else TEXT, bold = true))

        when (screen) {
            CarScreen.WAITING -> {
                column.addView(text("On your phone, open Android Auto settings → ⋮ → Start head unit server.", 17f, MUTED))
                val btn = openButton("Retry connection").also { actionButtonView = it }
                column.addView(btn, spaced())
            }
            CarScreen.NOT_RESPONDING -> {
                column.addView(text("In Android Auto settings, tap ⋮ → Stop head unit server, then Start head unit server.", 17f, MUTED))
                val btn = openButton("Retry connection").also { actionButtonView = it }
                column.addView(btn, spaced())
            }
            CarScreen.STARTING -> {
                column.addView(
                    ProgressBar(context).apply { indeterminateTintList = ColorStateList.valueOf(ACCENT) },
                    spaced(dp(44), dp(44)),
                )
            }
            CarScreen.CLOSED -> {
                val btn = openButton("Open Android Auto").also { actionButtonView = it }
                column.addView(btn, spaced())
            }
        }

        val root = FrameLayout(context).apply { setBackgroundColor(Color.BLACK) }
        val safeArea = FrameLayout(context).apply {
            setBackgroundColor(BACKGROUND)
            addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        root.addView(
            safeArea,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply {
                topMargin = topInsetPx.coerceAtLeast(0)
                bottomMargin = bottomInsetPx.coerceAtLeast(0)
            },
        )
        setContentView(root)
    }

    /** Direct QingLink touch handling for the status button, bypassing VirtualDisplay Presentation hit-testing. */
    fun handleCarTouch(ev: MotionEvent) {
        val btn = actionButtonView ?: return
        val loc = IntArray(2)
        btn.getLocationInWindow(loc)
        val left = loc[0]
        val top = loc[1]
        val right = left + btn.width
        val bottom = top + btn.height
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                buttonPressed = hitTestButton(ev.getX(0), ev.getY(0), left, top, right, bottom, slopPx = dp(16))
                btn.alpha = if (buttonPressed) 0.72f else 1f
            }
            MotionEvent.ACTION_MOVE -> {
                if (buttonPressed) {
                    val inside = hitTestButton(ev.getX(0), ev.getY(0), left, top, right, bottom, slopPx = dp(24))
                    btn.alpha = if (inside) 0.72f else 1f
                }
            }
            MotionEvent.ACTION_UP -> {
                val wasPressed = buttonPressed
                buttonPressed = false
                btn.alpha = 1f
                if (wasPressed && hitTestButton(ev.getX(0), ev.getY(0), left, top, right, bottom, slopPx = dp(24))) {
                    onOpenAa()
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                buttonPressed = false
                btn.alpha = 1f
            }
        }
    }

    private fun text(label: String, size: Float, color: Int, bold: Boolean = false) = TextView(context).apply {
        text = label
        textSize = size
        setTextColor(color)
        gravity = Gravity.CENTER
        if (bold) typeface = Typeface.DEFAULT_BOLD
        layoutParams = spaced()
    }

    private fun openButton(label: String) = TextView(context).apply {
        text = label
        textSize = 19f
        setTextColor(Color.WHITE)
        typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(32), dp(14), dp(32), dp(14))
        background = GradientDrawable().apply {
            setColor(BRAND)
            cornerRadius = dp(32).toFloat()
        }
        isClickable = true
        setOnClickListener { onOpenAa() }
    }

    private fun spaced(
        width: Int = ViewGroup.LayoutParams.WRAP_CONTENT,
        height: Int = ViewGroup.LayoutParams.WRAP_CONTENT,
        top: Int = dp(14),
    ) = LinearLayout.LayoutParams(width, height).apply { topMargin = top }

    private fun dp(v: Int) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        v.toFloat(),
        context.resources.displayMetrics,
    ).toInt()

    companion object {
        private const val BACKGROUND = 0xFF0A0E12.toInt()
        private const val ACCENT = 0xFF5EEAD4.toInt()
        private const val BRAND = 0xFF0D9488.toInt()
        private const val MUTED = 0xFF8AA3A8.toInt()
        private const val TEXT = 0xFFE8F1F2.toInt()
        private const val AMBER = 0xFFFBBF24.toInt()

        fun hitTestButton(
            x: Float,
            y: Float,
            left: Int,
            top: Int,
            right: Int,
            bottom: Int,
            slopPx: Int = 24,
        ): Boolean = right > left && bottom > top &&
            x >= (left - slopPx) && x <= (right + slopPx) &&
            y >= (top - slopPx) && y <= (bottom + slopPx)
    }
}
