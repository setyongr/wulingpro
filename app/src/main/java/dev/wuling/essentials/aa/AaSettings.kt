package dev.wuling.essentials.aa

import android.content.Context

/** Preferences and car-screen geometry for the local Android Auto head-unit bridge. */
object AaSettings {
    enum class CarOrientation(val key: String, val label: String) {
        AUTO("auto", "Auto (follow head unit)"),
        PORTRAIT("portrait", "Portrait"),
        LANDSCAPE("landscape", "Landscape"),
    }

    enum class FitMode(val key: String, val label: String) {
        AUTO_CROP("auto_crop", "Auto-crop margins"),
        FIT("fit", "Fit (letterbox)"),
        FILL("fill", "Fill (crop overflow)"),
    }

    enum class AudioRoute(val key: String, val label: String) {
        PHONE_DIRECT("phone_direct", "Phone / Car Bluetooth direct (recommended)"),
        BT_PREFERRED("bt_preferred", "AA media stream -> Bluetooth / speaker"),
        DEVICE_ONLY("device_only", "AA media stream -> phone speaker only"),
    }

    enum class SafeInsets(val key: String, val label: String, val topPercent: Int, val bottomPercent: Int) {
        AUTO("auto", "Auto (Almaz RS top 6% / bottom 11%)", 6, 11),
        COMPACT("compact", "Compact (top 5% / bottom 9%)", 5, 9),
        EXTRA("extra", "Extra clearance (top 8% / bottom 14%)", 8, 14),
        NONE("none", "Full screen (no bar clearance)", 0, 0),
    }

    private const val PREFS = "essentials_aa"
    private const val KEY_ENABLED = "aa_enabled"
    private const val KEY_ORIENTATION = "aa_orientation"
    private const val KEY_DOWNSCALE_720P = "aa_downscale_720p"
    private const val KEY_FIT_MODE = "aa_fit_mode"
    private const val KEY_SAFE_INSETS = "aa_safe_insets"
    private const val KEY_AUDIO_ROUTE = "aa_audio_route"
    private const val KEY_DPI = "aa_dpi"
    private const val KEY_FRAME_RATE = "aa_frame_rate"

    @Volatile var carWidth: Int = 0
    @Volatile var carHeight: Int = 0

    val carIsPortrait: Boolean?
        get() {
            val w = carWidth
            val h = carHeight
            return if (w > 0 && h > 0) h > w else null
        }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, value).apply()
    }

    fun orientation(context: Context): CarOrientation {
        val raw = prefs(context).getString(KEY_ORIENTATION, CarOrientation.AUTO.key)
        return CarOrientation.values().firstOrNull { it.key == raw } ?: CarOrientation.AUTO
    }

    fun setOrientation(context: Context, value: CarOrientation) {
        prefs(context).edit().putString(KEY_ORIENTATION, value.key).apply()
    }

    fun downscale720p(context: Context): Boolean = prefs(context).getBoolean(KEY_DOWNSCALE_720P, false)

    fun setDownscale720p(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_DOWNSCALE_720P, value).apply()
    }

    fun fitMode(context: Context): FitMode {
        val raw = prefs(context).getString(KEY_FIT_MODE, FitMode.AUTO_CROP.key)
        return FitMode.values().firstOrNull { it.key == raw } ?: FitMode.AUTO_CROP
    }

    fun setFitMode(context: Context, value: FitMode) {
        prefs(context).edit().putString(KEY_FIT_MODE, value.key).apply()
    }

    fun safeInsets(context: Context): SafeInsets {
        val raw = prefs(context).getString(KEY_SAFE_INSETS, SafeInsets.AUTO.key)
        return SafeInsets.values().firstOrNull { it.key == raw } ?: SafeInsets.AUTO
    }

    fun setSafeInsets(context: Context, value: SafeInsets) {
        prefs(context).edit().putString(KEY_SAFE_INSETS, value.key).apply()
    }

    fun computeSafeInsetsPx(preset: SafeInsets, carWidth: Int, carHeight: Int): Pair<Int, Int> {
        if (carWidth <= 0 || carHeight <= 0) return 0 to 0
        if (preset == SafeInsets.AUTO && carHeight <= carWidth) return 0 to 0
        val top = (carHeight * preset.topPercent / 100).coerceAtLeast(0)
        val bottom = (carHeight * preset.bottomPercent / 100).coerceAtLeast(0)
        return top to bottom
    }

    fun safeInsetsPx(context: Context, carWidth: Int = this.carWidth, carHeight: Int = this.carHeight): Pair<Int, Int> =
        computeSafeInsetsPx(safeInsets(context), carWidth, carHeight)

    fun audioRoute(context: Context): AudioRoute {
        val raw = prefs(context).getString(KEY_AUDIO_ROUTE, AudioRoute.PHONE_DIRECT.key)
        return AudioRoute.values().firstOrNull { it.key == raw } ?: AudioRoute.PHONE_DIRECT
    }

    fun setAudioRoute(context: Context, value: AudioRoute) {
        prefs(context).edit().putString(KEY_AUDIO_ROUTE, value.key).apply()
    }

    const val MIN_PORTRAIT_KEYBOARD_HEIGHT_DP = 808

    val DPI_PRESETS: IntArray = intArrayOf(0, 140, 160, 180, 200, 220, 230)

    /** Returns 0 for auto DPI, or an explicit DPI value (e.g. 140, 160, 180, 200, 220, 230). */
    fun configuredDpi(context: Context): Int = prefs(context).getInt(KEY_DPI, 0)

    fun setConfiguredDpi(context: Context, dpi: Int) {
        prefs(context).edit().putInt(KEY_DPI, dpi).apply()
    }

    fun computeAutoDpi(width: Int, height: Int): Int =
        (minOf(width, height) / 720f * 120).toInt().coerceIn(140, 200)

    /**
     * Returns the maximum density on a portrait AA viewport before Gearhead switches into compact
     * short-portrait mode (`< 800 dp` logical height) where the on-screen keyboard does not open.
     */
    fun maxPortraitKeyboardSafeDpi(contentWidth: Int, contentHeight: Int): Int? {
        if (contentHeight <= contentWidth || contentHeight <= 0) return null
        return (contentHeight * 160 / MIN_PORTRAIT_KEYBOARD_HEIGHT_DP).coerceAtLeast(120)
    }

    fun clampDpiForViewport(dpi: Int, contentWidth: Int, contentHeight: Int): Int {
        val cap = maxPortraitKeyboardSafeDpi(contentWidth, contentHeight)
        return if (cap != null) dpi.coerceAtMost(cap) else dpi
    }

    fun dpiPresetLabels(autoDpi: Int): Array<String> = arrayOf(
        "Auto ($autoDpi DPI)",
        "140 DPI (extra compact)",
        "160 DPI (compact)",
        "180 DPI (sharp · Almaz 10.4\")",
        "200 DPI (balanced)",
        "220 DPI (large · recommended max)",
        "230 DPI (extra large · 1080p max)",
    )

    fun effectiveDpi(context: Context, width: Int, height: Int): Int {
        val manual = configuredDpi(context)
        if (manual > 0) return manual
        return computeAutoDpi(width, height)
    }

    fun frameRate(context: Context): Int =
        if (prefs(context).getInt(KEY_FRAME_RATE, 30) >= 60) 60 else 30

    fun setFrameRate(context: Context, fps: Int) {
        prefs(context).edit().putInt(KEY_FRAME_RATE, if (fps >= 60) 60 else 30).apply()
    }
}
