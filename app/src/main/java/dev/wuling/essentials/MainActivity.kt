package dev.wuling.essentials

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import dev.wuling.essentials.aa.AaPreviewActivity
import dev.wuling.essentials.aa.AaServiceDiscovery
import dev.wuling.essentials.aa.AaSettings
import dev.wuling.essentials.aa.AndroidAutoServer
import java.util.concurrent.atomic.AtomicBoolean

/** Independent daily-use dashboard. Vehicle protocols and control screens remain SDK-owned. */
class MainActivity : Activity() {
    private lateinit var palette: DashboardPalette
    private lateinit var scroll: ScrollView
    private lateinit var pageHost: FrameLayout
    private lateinit var navigation: LinearLayout
    private var selectedTab = VEHICLE
    private val scrollPositions = IntArray(3)
    private var ui = PageViews()
    private val handler = Handler(Looper.getMainLooper())
    private var lifecycleCreated = false
    private var loginShowing = false
    @Volatile private var serverListening: Boolean? = null
    private val probingServer = AtomicBoolean(false)
    private val refresh = object : Runnable {
        override fun run() {
            probeAaServer()
            updateStatus()
            handler.postDelayed(this, 2000)
        }
    }

    private class PageViews {
        var vehicle: TextView? = null
        var vin: TextView? = null
        var key: TextView? = null
        var lock: Button? = null
        var unlock: Button? = null
        var scan: Button? = null
        var session: TextView? = null
        var signIn: Button? = null
        var signOut: Button? = null
        var sdk: TextView? = null
        var enable: Button? = null
        var setup: View? = null
        var mirrorIntro: TextView? = null
        var aaReadinessCard: View? = null
        var aaServerBadge: TextView? = null
        var aaBtBadge: TextView? = null
        var aaCarBadge: TextView? = null
        var aaSummary: TextView? = null
        var aaStatus: TextView? = null
        var aaLaunch: Button? = null
        var aaActionsGrid: View? = null
        var aaSettings: Button? = null
        var aaPreview: Button? = null
        var aaOptions: Button? = null
        var aaRestart: Button? = null
        var aaToggle: Button? = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        setTheme(if (night) android.R.style.Theme_Material_NoActionBar else android.R.style.Theme_Material_Light_NoActionBar)
        super.onCreate(savedInstanceState)
        palette = DashboardPalette(night)
        selectedTab = savedInstanceState?.getInt("tab", VEHICLE)?.coerceIn(VEHICLE, ACCOUNT) ?: VEHICLE
        window.statusBarColor = palette.background
        window.navigationBarColor = palette.surface
        window.decorView.systemUiVisibility = if (night) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
            (if (Build.VERSION.SDK_INT >= 26) View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0)

        val root = column().apply { setBackgroundColor(palette.background) }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(8))
            minimumHeight = dp(60)
        }
        header.addView(text("Wuling", 23, palette.ink, true))
        header.addView(text("ESSENTIALS", 11, palette.muted, true).apply {
            letterSpacing = 0.13f
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12) })
        root.addView(header)
        pageHost = FrameLayout(this)
        scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            addView(pageHost)
        }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        navigation = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), dp(4), dp(12), dp(4))
            setBackgroundColor(palette.surface)
            elevation = dp(4).toFloat()
        }
        root.addView(navigation)
        setContentView(root)
        renderPage()
        initializeActivityLifecycle()
        updateStatus()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("tab", selectedTab)
        super.onSaveInstanceState(outState)
    }

    private fun selectTab(tab: Int) {
        if (tab == selectedTab) return
        scrollPositions[selectedTab] = scroll.scrollY
        selectedTab = tab
        renderPage()
        updateStatus()
        scroll.post { scroll.scrollTo(0, scrollPositions[selectedTab]) }
    }

    private fun renderPage() {
        ui = PageViews()
        pageHost.removeAllViews()
        val page = column().apply { setPadding(dp(20), dp(8), dp(20), dp(24)) }
        pageHost.addView(page, FrameLayout.LayoutParams(minOf(resources.displayMetrics.widthPixels, dp(640)), -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        page.addView(text(arrayOf("Your vehicle", "Stay connected", "Account & settings")[selectedTab], 27, palette.ink, true).apply {
            setPadding(0, dp(4), 0, dp(18))
            accessibilityHeadingCompat()
        })
        when (selectedTab) {
            VEHICLE -> vehiclePage(page)
            CONNECT -> connectPage(page)
            ACCOUNT -> accountPage(page)
        }
        renderNavigation()
    }

    private fun renderNavigation() {
        navigation.removeAllViews()
        val labels = arrayOf("Vehicle", "Connect", "Account")
        val icons = arrayOf(Glyph.VEHICLE, Glyph.SCREEN, Glyph.USER)
        for (tab in labels.indices) {
            val selected = tab == selectedTab
            val item = button(labels[tab], icons[tab], topIcon = true) { selectTab(tab) }.apply {
                textSize = 12f
                minHeight = dp(64)
                isSelected = selected
                setTextColor(if (selected) palette.accent else palette.muted)
                background = RippleDrawable(ColorStateList.valueOf(palette.ripple),
                    rounded(if (selected) palette.tint else palette.surface, 16), null)
                setCompoundDrawablesRelativeWithIntrinsicBounds(null, glyph(icons[tab], if (selected) palette.accent else palette.muted), null, null)
            }
            navigation.addView(item, LinearLayout.LayoutParams(0, -2, 1f).apply {
                marginStart = dp(4); marginEnd = dp(4)
            })
        }
    }

    private fun vehiclePage(page: LinearLayout) {
        val hero = card(page, tinted = true)
        hero.addView(eyebrow("YOUR GARAGE"))
        val vehicleRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        ui.vehicle = text("Your Wuling", 23, palette.ink, true)
        vehicleRow.addView(ui.vehicle, LinearLayout.LayoutParams(0, -2, 1f))
        vehicleRow.addView(button("Change", Glyph.CHEVRON, quiet = true) { chooseVehicle() }, LinearLayout.LayoutParams(-2, -2))
        hero.addView(vehicleRow)
        ui.vin = text("Select your vehicle to get started", 14, palette.muted)
        hero.addView(ui.vin)
        hero.addView(VehicleArtwork(this, palette), LinearLayout.LayoutParams(-1, dp(98)).apply { topMargin = dp(4) })

        val setup = card(page)
        setup.addView(text("Make it yours", 18, palette.ink, true))
        setup.addView(text("Enable vehicle services, then sign in to your Wuling account.", 14, palette.muted))
        setup.addView(button("Set up your vehicle", Glyph.USER, primary = true) { selectTab(ACCOUNT) })
        ui.setup = setup

        val keyCard = card(page)
        val keyHeader = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        keyHeader.addView(text("Bluetooth key", 18, palette.ink, true), LinearLayout.LayoutParams(0, -2, 1f))
        keyHeader.addView(button("Manage", quiet = true) { guarded { SdkBridge.keys(this) } }, LinearLayout.LayoutParams(-2, -2))
        keyCard.addView(keyHeader)
        ui.key = text("Checking key connection…", 14, palette.muted).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setPadding(0, 0, 0, dp(12))
        }
        keyCard.addView(ui.key)
        val actions = LinearLayout(this)
        ui.lock = button("Lock", Glyph.LOCK, topIcon = true) { confirmDoor(true) }.apply {
            minHeight = dp(80); contentDescription = "Lock vehicle via Bluetooth"
        }
        ui.unlock = button("Unlock", Glyph.UNLOCK, topIcon = true) { confirmDoor(false) }.apply {
            minHeight = dp(80); contentDescription = "Unlock vehicle via Bluetooth"
        }
        actions.addView(ui.lock, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(10) })
        actions.addView(ui.unlock, LinearLayout.LayoutParams(0, -2, 1f))
        keyCard.addView(actions)
        ui.scan = button("Connect key", Glyph.KEY, primary = true) { guarded { SdkBridge.scan(this); updateStatus() } }
        keyCard.addView(ui.scan)

        page.addView(sectionTitle("Remote services"))
        val remote = LinearLayout(this)
        remote.addView(button("IOV controls", Glyph.CLOUD, topIcon = true) {
            guarded { IovClient.open(this) }
        }.apply { minHeight = dp(84) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(10) })
        remote.addView(button("Engine & climate", Glyph.POWER, topIcon = true) {
            guarded { IovClient.remoteStart(this) }
        }.apply {
            minHeight = dp(84); contentDescription = "Remote start and climate controls"
        }, LinearLayout.LayoutParams(0, -2, 1f))
        page.addView(remote)
        page.addView(button("Screen mirroring", Glyph.SCREEN) { startMirroring() })
        page.addView(text("Bluetooth actions require confirmation.", 12, palette.muted).apply { setPadding(0, dp(12), 0, 0) })
    }

    private fun connectPage(page: LinearLayout) {
        val mirror = card(page, tinted = true)
        mirror.addView(iconView(Glyph.SCREEN))
        mirror.addView(text("Your apps, in the car", 23, palette.ink, true).apply { setPadding(0, dp(12), 0, dp(8)) })
        ui.mirrorIntro = text("", 15, palette.muted).also { mirror.addView(it) }

        val readiness = column().apply {
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = rounded(palette.surface, 16)
        }
        val (serverRow, serverBadge) = readinessRow("AA head unit server") { openAaSettings() }
        val (btRow, btBadge) = readinessRow("Car Bluetooth audio") {
            runCatching { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
        }
        val (carRow, carBadge) = readinessRow("Car display link")
        ui.aaServerBadge = serverBadge
        ui.aaBtBadge = btBadge
        ui.aaCarBadge = carBadge
        readiness.addView(serverRow)
        readiness.addView(btRow)
        readiness.addView(carRow)
        readiness.addView(
            View(this).apply { setBackgroundColor(palette.border) },
            LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(6); bottomMargin = dp(8) },
        )
        ui.aaSummary = text("", 12, palette.accent, bold = true).apply {
            setPadding(0, dp(2), 0, dp(2))
            setOnClickListener { showAaOptionsDialog() }
        }.also { readiness.addView(it) }
        ui.aaReadinessCard = readiness
        mirror.addView(readiness, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        mirror.addView(button("Start mirroring", Glyph.SCREEN, primary = true) { startMirroring() })
        ui.aaLaunch = button("Launch Android Auto on car", Glyph.SCREEN) { toggleCarAa() }.also { mirror.addView(it) }
        ui.aaStatus = text("", 12, palette.muted).apply {
            setPadding(dp(2), dp(8), dp(2), 0)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }.also { mirror.addView(it) }

        val actionsGrid = column()
        val row1 = LinearLayout(this)
        ui.aaOptions = compactActionButton("Display & audio", Glyph.SETTINGS) { showAaOptionsDialog() }
        ui.aaPreview = compactActionButton("Preview on phone", Glyph.SCREEN) {
            startActivity(Intent(this, AaPreviewActivity::class.java))
        }
        row1.addView(ui.aaOptions, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        row1.addView(ui.aaPreview, LinearLayout.LayoutParams(0, -2, 1f))

        val row2 = LinearLayout(this)
        ui.aaSettings = compactActionButton("AA settings", Glyph.SETTINGS) { openAaSettings() }
        ui.aaRestart = compactActionButton("Restart car AA", Glyph.POWER) {
            AaCastBridge.restartAaSession()
            Toast.makeText(this, "Restarting Android Auto…", Toast.LENGTH_SHORT).show()
        }
        row2.addView(ui.aaSettings, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        row2.addView(ui.aaRestart, LinearLayout.LayoutParams(0, -2, 1f))

        actionsGrid.addView(row1, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        actionsGrid.addView(row2, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        ui.aaActionsGrid = actionsGrid
        mirror.addView(actionsGrid)

        ui.aaToggle = button("Switch to phone-screen sharing", Glyph.SETTINGS, quiet = true) { toggleAaMode() }.also { mirror.addView(it) }
        page.addView(
            text(
                "Use while parked. If car audio is silent over Bluetooth, open the Music / Bluetooth audio app on the head unit once to switch its audio source. To dismiss the SDK connection sheet, swipe down from its top handle.",
                14,
                palette.muted,
            ).apply { setPadding(dp(4), 0, dp(4), dp(20)) },
        )
        val key = card(page)
        key.addView(text("Bluetooth key", 19, palette.ink, true))
        ui.key = text("Checking connection…", 14, palette.muted).apply { setPadding(0, dp(8), 0, dp(8)) }
        key.addView(ui.key)
        ui.scan = button("Connect key", Glyph.KEY, primary = true) { guarded { SdkBridge.scan(this); updateStatus() } }
        key.addView(ui.scan)
        key.addView(button("Manage keys", Glyph.SETTINGS) { guarded { SdkBridge.keys(this) } })
        page.addView(text("Keep your physical key available, especially during new-key provisioning.", 14, palette.muted).apply { setPadding(dp(4), 0, dp(4), 0) })
    }

    private fun accountPage(page: LinearLayout) {
        val account = card(page)
        account.addView(text("Wuling account", 19, palette.ink, true))
        ui.session = text("Checking account…", 15, palette.muted).apply { setPadding(0, dp(8), 0, dp(8)) }
        account.addView(ui.session)
        ui.signIn = button("Sign in", Glyph.USER, primary = true) { if (SdkBridge.isReady()) showLogin() else explainEnable() }
        account.addView(ui.signIn)
        val vehicle = card(page)
        vehicle.addView(text("Selected vehicle", 19, palette.ink, true))
        ui.vin = text("No vehicle selected", 14, palette.muted).apply {
            setPadding(0, dp(8), 0, dp(8)); setTextIsSelectable(true)
        }
        vehicle.addView(ui.vin)
        vehicle.addView(button("Choose vehicle", Glyph.VEHICLE) { chooseVehicle() })
        vehicle.addView(button("Manage Bluetooth keys", Glyph.KEY) { guarded { SdkBridge.keys(this) } })
        val services = card(page)
        services.addView(text("Vehicle services", 19, palette.ink, true))
        ui.sdk = text("", 14, palette.muted).apply { setPadding(0, dp(8), 0, dp(8)) }
        services.addView(ui.sdk)
        ui.enable = button("Enable vehicle services", Glyph.SETTINGS) { explainEnable() }
        services.addView(ui.enable)
        page.addView(button("Compatibility & privacy", Glyph.SETTINGS, quiet = true) {
            message("About Wuling Essentials", "Independent client using the PATEO SDK from your APK. Normal Wuling login is supported; Google sign-in is not available in this build.\n\nThis development build retains native libraries with known 16 KB compatibility issues. A release build does not fix them.\n\nWuling’s legacy login API puts the password in the HTTPS URL. This app does not log or save it. The SDK manages your session, keys and its own networking.\n\nKeep your physical key available. Only start a parked vehicle in a safe, well-ventilated area.")
        })
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            page.addView(button("Cast control (debug)", Glyph.SCREEN, quiet = true) {
                startActivity(Intent().setClassName(packageName, "dev.wuling.essentials.CastControlActivity"))
            })
        }
        ui.signOut = button("Sign out", quiet = true) {
            AlertDialog.Builder(this)
                .setTitle("Sign out?")
                .setMessage("This removes this app’s account session and disconnects its provisioned key. It does not delete your Wuling account.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Sign out") { _, _ -> guarded { SdkBridge.logout(); updateStatus() } }.show()
        }.apply {
            setTextColor(ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
                intArrayOf(palette.disabledInk, palette.danger)))
        }
        page.addView(ui.signOut)
        page.addView(text("Independent client · ${packageManager.getPackageInfo(packageName, 0).versionName}", 12, palette.muted).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(16), 0, 0)
        })
    }

    private fun chooseVehicle() = guarded {
        when {
            !SdkBridge.isReady() -> explainEnable()
            !SdkBridge.signedIn() -> showLogin()
            else -> SdkBridge.vehicles(this)
        }
    }

    private fun initializeActivityLifecycle() {
        if (!lifecycleCreated && SdkBridge.isReady()) {
            guarded {
                val splash = SdkBridge.singleton("com.qinggan.app.sdk.api.PateoSplashInApi")
                SdkBridge.call(splash, "onActivityCreate", arrayOf<Class<*>>(Activity::class.java), this)
                SdkBridge.lifecycle(this, "onActivityCreate")
                lifecycleCreated = true
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (lifecycleCreated) guarded { SdkBridge.lifecycle(this, "onActivityResume") }
        handler.post(refresh)
        if (intent.getBooleanExtra("show_login", false) && SdkBridge.isReady()) {
            intent.removeExtra("show_login")
            showLogin()
        }
        if (intent.hasExtra("unsupported_iov")) {
            intent.removeExtra("unsupported_iov")
            message("Original Wuling content", "Dealer, manual, charging-directory and web-report pages belong to the original host app and are not included. Vehicle state and supported remote controls are available under IOV.")
        }
    }

    override fun onPause() {
        handler.removeCallbacks(refresh)
        if (lifecycleCreated) guarded { SdkBridge.lifecycle(this, "onActivityPause") }
        super.onPause()
    }

    override fun onStop() {
        if (lifecycleCreated) guarded { SdkBridge.lifecycle(this, "onActivityStop") }
        super.onStop()
    }

    override fun onDestroy() {
        handler.removeCallbacks(refresh)
        if (lifecycleCreated) guarded { SdkBridge.lifecycle(this, "onActivityDestroy") }
        super.onDestroy()
    }

    override fun onNewIntent(newIntent: Intent) {
        super.onNewIntent(newIntent)
        setIntent(newIntent)
        if (lifecycleCreated) guarded { SdkBridge.lifecycle(this, "onActivityNewIntent") }
    }

    @Deprecated("SDK uses the platform activity-result contract")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        guarded { SdkBridge.result(this, requestCode, resultCode, data) }
    }

    @Deprecated("Platform back contract for this native activity")
    override fun onBackPressed() {
        if (selectedTab != VEHICLE) selectTab(VEHICLE) else super.onBackPressed()
    }

    private fun explainEnable() {
        if (SdkBridge.isReady()) { requestSdkPermissions(); return }
        AlertDialog.Builder(this)
            .setTitle("Enable vehicle services?")
            .setMessage("The embedded PATEO SDK can contact its services and use Bluetooth, Wi-Fi, location, phone state, audio, and notifications. Android permission requests follow. Account sign-in and vehicle provisioning are still required for a Bluetooth key. No credentials are copied from the original app.")
            .setNegativeButton("Not now", null)
            .setPositiveButton("Enable") { _, _ -> requestSdkPermissions() }.show()
    }

    private fun requiredPermissions(): Array<String> {
        val permissions = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.READ_PHONE_STATE, Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT <= 32) permissions.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        if (Build.VERSION.SDK_INT <= 28) permissions.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        if (Build.VERSION.SDK_INT >= 31) {
            permissions.add(Manifest.permission.BLUETOOTH_SCAN)
            permissions.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            permissions.add(Manifest.permission.NEARBY_WIFI_DEVICES)
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return permissions.toTypedArray()
    }

    private fun requestSdkPermissions() {
        val missing = requiredPermissions().filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 41) else enableSdk()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 41) {
            if (requiredPermissions().all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) enableSdk()
            else message("Permissions not granted", "The legacy vehicle SDK requires these permissions. You can grant them from app settings and try again.")
        }
    }

    private fun enableSdk() {
        val wasReady = SdkBridge.isReady()
        getSharedPreferences(EssentialsApplication.PREFS, MODE_PRIVATE).edit()
            .putBoolean(EssentialsApplication.ENABLED, true).commit()
        SdkBridge.initialize(application)
        if (!SdkBridge.isReady()) {
            getSharedPreferences(EssentialsApplication.PREFS, MODE_PRIVATE).edit()
                .putBoolean(EssentialsApplication.ENABLED, false).apply()
            updateStatus()
            message("Vehicle services unavailable", SdkBridge.error() ?: "Initialization failed.")
        } else {
            if (!wasReady) guarded {
                SdkBridge.attachCurrentActivity(this)
                initializeActivityLifecycle()
                SdkBridge.lifecycle(this, "onActivityResume")
            }
            updateStatus()
        }
    }

    private fun showLogin() {
        if (loginShowing || isFinishing) return
        loginShowing = true
        val panel = column().apply { setPadding(dp(24), dp(8), dp(24), dp(8)) }
        panel.addView(text("Use the same account and password as My Wuling.", 15, palette.muted))
        panel.addView(text("Email / account", 14, palette.ink, true).apply { setPadding(0, dp(20), 0, 0) })
        val account = loginField("Email or account", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        panel.addView(account)
        panel.addView(text("Password", 14, palette.ink, true).apply { setPadding(0, dp(16), 0, 0) })
        val password = loginField("Password", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        panel.addView(password)
        panel.addView(text("Wuling’s legacy API sends the password in the HTTPS URL. This app does not log or save it.", 13, palette.muted).apply { setPadding(0, dp(14), 0, 0) })
        val feedback = text("", 14, palette.danger).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        panel.addView(feedback)
        val dialog = AlertDialog.Builder(this).setTitle("Sign in to Wuling")
            .setView(ScrollView(this).apply { addView(panel) })
            .setNegativeButton("Cancel", null).setPositiveButton("Sign in", null).create()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.setOnDismissListener { password.text.clear(); loginShowing = false }
        dialog.setOnShowListener {
            dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(palette.accent)
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(palette.muted)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val email = account.text.toString().trim()
                val secret = password.text.toString()
                if (email.isEmpty() || secret.isEmpty()) {
                    feedback.text = "Enter both your account and password."
                    (if (email.isEmpty()) account else password).requestFocus()
                    return@setOnClickListener
                }
                val submit = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                submit.isEnabled = false
                password.text.clear()
                feedback.setTextColor(palette.muted)
                feedback.text = "Signing in…"
                AccountClient.login(applicationContext, email, secret, object : AccountClient.Callback {
                    override fun success(userInfoJson: String) {
                        runOnUiThread {
                            if (isFinishing || isDestroyed || !dialog.isShowing) return@runOnUiThread
                            try {
                                SdkBridge.acceptAccount(userInfoJson)
                                dialog.dismiss()
                                updateStatus()
                                message("Signed in", "Select your authorized vehicle to provision its Bluetooth key. Existing keys are not automatically migrated from the original app.")
                            } catch (e: Exception) {
                                submit.isEnabled = true
                                feedback.setTextColor(palette.danger)
                                feedback.text = "Could not install the account session: ${e.javaClass.simpleName}"
                            }
                        }
                    }
                    override fun failure(error: String) {
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed && dialog.isShowing) {
                                submit.isEnabled = true
                                feedback.setTextColor(palette.danger)
                                feedback.text = error
                            }
                        }
                    }
                })
            }
        }
        dialog.show()
    }

    private fun loginField(label: String, type: Int) = EditText(this).apply {
        inputType = type
        setSingleLine(true)
        textSize = 16f
        minHeight = dp(54)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        setTextColor(palette.ink)
        background = rounded(palette.background, 12, palette.border)
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        contentDescription = label
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
    }

    private fun confirmDoor(shouldLock: Boolean) {
        guarded {
            if (!SdkBridge.authenticated(this)) throw IllegalStateException("Connect and authenticate the selected vehicle’s key first.")
            val vin = SdkBridge.vin()
            val action = if (shouldLock) "Lock" else "Unlock"
            AlertDialog.Builder(this).setTitle("$action vehicle?")
                .setMessage("$action the vehicle with VIN $vin now? Keep your physical key with you.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton(action) { _, _ -> guarded {
                    SdkBridge.door(this, shouldLock, vin)
                    Toast.makeText(this, "Command submitted. Check the vehicle for confirmation.", Toast.LENGTH_LONG).show()
                } }.show()
        }
    }

    private fun startMirroring() = guarded {
        SdkBridge.mirror(this)
    }

    private fun probeAaServer() {
        if (!probingServer.compareAndSet(false, true)) return
        Thread({
            try {
                val up = AndroidAutoServer.isListening()
                if (serverListening != up) {
                    serverListening = up
                    runOnUiThread { if (!isFinishing && !isDestroyed) updateStatus() }
                }
            } finally {
                probingServer.set(false)
            }
        }, "AA-status-probe").apply { isDaemon = true }.start()
    }

    private fun toggleCarAa() = guarded {
        if (AaCastBridge.isSessionOwned()) {
            AaCastBridge.stopOnCar()
        } else {
            AaCastBridge.launchOnCar(this)
        }
        updateStatus()
    }

    private fun openAaSettings() {
        if (!AndroidAutoServer.openSettings(this)) {
            message(
                "Android Auto unavailable",
                "Google Android Auto (com.google.android.projection.gearhead) was not found on this phone.",
            )
        }
    }

    private fun toggleAaMode() {
        if (AaSettings.isEnabled(this)) {
            AlertDialog.Builder(this).setTitle("Use phone-screen sharing?")
                .setMessage("This stops Android Auto on the car display and uses Android’s standard app/screen sharing prompt again.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Switch mode") { _, _ ->
                    AaCastBridge.stopOnCar()
                    AaSettings.setEnabled(this, false)
                    updateStatus()
                }.show()
        } else {
            AaSettings.setEnabled(this, true)
            updateStatus()
            if (serverListening != true) {
                message(
                    "Android Auto mode enabled",
                    "To use Android Auto on your car display:\n1. Open Android Auto settings and tap Version 10 times to enable developer mode.\n2. Tap ⋮ → Start head unit server.\n3. Connect to the car via USB or Start mirroring.",
                )
            }
        }
    }

    private fun effectiveCarConfigForUi(): AaServiceDiscovery.Config = AaServiceDiscovery.buildCarSimConfig(
        orientation = AaSettings.orientation(this),
        downscale720p = AaSettings.downscale720p(this),
        fitMode = AaSettings.fitMode(this),
        safeInsets = AaSettings.safeInsets(this),
        configuredDpi = AaSettings.configuredDpi(this),
        frameRateFps = AaSettings.frameRate(this),
        phoneMediaAudio = AaSettings.audioRoute(this) == AaSettings.AudioRoute.PHONE_DIRECT,
        carWidth = AaSettings.carWidth,
        carHeight = AaSettings.carHeight,
    )

    private fun showAaOptionsDialog() {
        val orientation = AaSettings.orientation(this)
        val downscale = AaSettings.downscale720p(this)
        val resLabel = if (downscale) "720p" else "1080p"
        val fitMode = AaSettings.fitMode(this)
        val safeInsets = AaSettings.safeInsets(this)
        val audioRoute = AaSettings.audioRoute(this)
        val dpi = AaSettings.configuredDpi(this)
        val effDpi = effectiveCarConfigForUi().density
        val dpiLabel = when {
            dpi == 0 -> "Auto ($effDpi DPI)"
            effDpi < dpi -> "$effDpi DPI (capped from $dpi for keyboard)"
            else -> "$effDpi DPI"
        }
        val itemsList = mutableListOf(
            "Orientation: ${orientation.label}",
            "Video resolution: $resLabel",
            "Screen fit: ${fitMode.label}",
            "HU bar clearance: ${safeInsets.label}",
            "Audio route: ${audioRoute.label}",
            "Display DPI: $dpiLabel",
        )
        if (AaCastBridge.isSessionOwned()) {
            itemsList.add("Restart Android Auto to apply")
        }
        AlertDialog.Builder(this).setTitle("Android Auto settings")
            .setItems(itemsList.toTypedArray()) { _, which ->
                when (which) {
                    0 -> pickOrientation()
                    1 -> {
                        AaSettings.setDownscale720p(this, !downscale)
                        showAaOptionsDialog()
                    }
                    2 -> pickFitMode()
                    3 -> pickSafeInsets()
                    4 -> pickAudioRoute()
                    5 -> pickDpi()
                    6 -> {
                        AaCastBridge.restartAaSession()
                        Toast.makeText(this, "Restarting Android Auto…", Toast.LENGTH_SHORT).show()
                    }
                }
            }.setNegativeButton("Done", null).show()
    }

    private fun pickOrientation() {
        val values = AaSettings.CarOrientation.values()
        val current = values.indexOf(AaSettings.orientation(this)).coerceAtLeast(0)
        AlertDialog.Builder(this).setTitle("Car screen orientation")
            .setSingleChoiceItems(values.map { it.label }.toTypedArray(), current) { d, idx ->
                AaSettings.setOrientation(this, values[idx])
                d.dismiss()
                showAaOptionsDialog()
            }.setNegativeButton("Back", null).show()
    }

    private fun pickFitMode() {
        val values = AaSettings.FitMode.values()
        val current = values.indexOf(AaSettings.fitMode(this)).coerceAtLeast(0)
        AlertDialog.Builder(this).setTitle("Car screen fit")
            .setSingleChoiceItems(values.map { it.label }.toTypedArray(), current) { d, idx ->
                AaSettings.setFitMode(this, values[idx])
                d.dismiss()
                showAaOptionsDialog()
            }.setNegativeButton("Back", null).show()
    }

    private fun pickSafeInsets() {
        val values = AaSettings.SafeInsets.values()
        val current = values.indexOf(AaSettings.safeInsets(this)).coerceAtLeast(0)
        AlertDialog.Builder(this).setTitle("HU bar clearance")
            .setSingleChoiceItems(values.map { it.label }.toTypedArray(), current) { d, idx ->
                AaSettings.setSafeInsets(this, values[idx])
                d.dismiss()
                showAaOptionsDialog()
            }.setNegativeButton("Back", null).show()
    }

    private fun pickAudioRoute() {
        val values = AaSettings.AudioRoute.values()
        val current = values.indexOf(AaSettings.audioRoute(this)).coerceAtLeast(0)
        AlertDialog.Builder(this).setTitle("Android Auto audio")
            .setSingleChoiceItems(values.map { it.label }.toTypedArray(), current) { d, idx ->
                AaSettings.setAudioRoute(this, values[idx])
                d.dismiss()
                showAaOptionsDialog()
            }.setNegativeButton("Back", null).show()
    }

    private fun pickDpi() {
        val downscale = AaSettings.downscale720p(this)
        val autoDpi = AaSettings.computeAutoDpi(
            if (downscale) 720 else 1080,
            if (downscale) 1280 else 1920,
        )
        val choices = AaSettings.DPI_PRESETS
        val labels = AaSettings.dpiPresetLabels(autoDpi)
        val current = choices.indexOf(AaSettings.configuredDpi(this))
        AlertDialog.Builder(this).setTitle("Android Auto DPI")
            .setSingleChoiceItems(labels, current) { d, idx ->
                AaSettings.setConfiguredDpi(this, choices[idx])
                d.dismiss()
                showAaOptionsDialog()
            }.setNegativeButton("Back", null).show()
    }

    private fun connectedA2dpName(): String? = runCatching {
        val am = getSystemService(AudioManager::class.java) ?: return null
        am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
            ?.productName
            ?.toString()
            ?.takeIf { it.isNotBlank() }
    }.getOrNull()

    private fun updateStatus() {
        val aaEnabled = AaSettings.isEnabled(this)
        ui.mirrorIntro?.showValue(
            if (aaEnabled) {
                "Connect over USB or Start mirroring to run Android Auto independently on your car screen while keeping your phone free."
            } else {
                "Connect to the head unit’s projection, then approve Android’s app/screen-sharing prompt."
            },
        )
        val aaVisibility = if (aaEnabled) View.VISIBLE else View.GONE
        ui.aaReadinessCard?.visibility = aaVisibility
        ui.aaActionsGrid?.visibility = aaVisibility
        ui.aaLaunch?.apply {
            visibility = aaVisibility
            showValue(if (AaCastBridge.isSessionOwned()) "Stop Android Auto on car" else "Launch Android Auto on car")
            isEnabled = AaCastBridge.isCarConnected() || AaCastBridge.isSessionOwned()
        }
        ui.aaRestart?.isEnabled = AaCastBridge.isSessionOwned()
        if (aaEnabled) {
            ui.aaServerBadge?.let { badge ->
                when (serverListening) {
                    true -> styleBadge(badge, "Running", 1)
                    false -> styleBadge(badge, "Stopped · tap", 2)
                    null -> styleBadge(badge, "Checking…", 0)
                }
            }
            ui.aaBtBadge?.let { badge ->
                val btName = connectedA2dpName()
                if (btName != null) styleBadge(badge, btName, 1)
                else styleBadge(badge, "Not connected", 2)
            }
            ui.aaCarBadge?.let { badge ->
                when {
                    AaCastBridge.isSessionOwned() -> styleBadge(badge, "Streaming AA", 1)
                    AaCastBridge.isCarConnected() -> styleBadge(badge, "Connected", 1)
                    else -> styleBadge(badge, "Waiting for car", 0)
                }
            }
            val downscale = AaSettings.downscale720p(this)
            val res = if (downscale) "720p" else "1080p"
            val dpi = AaSettings.configuredDpi(this)
            val effDpi = effectiveCarConfigForUi().density
            val dpiText = when {
                dpi == 0 -> "Auto ($effDpi DPI)"
                effDpi < dpi -> "$effDpi DPI (capped)"
                else -> "$effDpi DPI"
            }
            val routeText = when (AaSettings.audioRoute(this)) {
                AaSettings.AudioRoute.PHONE_DIRECT -> "BT direct"
                AaSettings.AudioRoute.BT_PREFERRED -> "AA→BT"
                AaSettings.AudioRoute.DEVICE_ONLY -> "Speaker"
            }
            val barsText = if (AaSettings.safeInsets(this) == AaSettings.SafeInsets.NONE) "Full screen" else "Safe bars"
            ui.aaSummary?.showValue("$res · $dpiText · $routeText · $barsText · Tap to adjust ›")
            ui.aaStatus?.showValue(AaCastBridge.status)
        } else {
            ui.aaStatus?.showValue("Phone-screen sharing mode active")
        }
        ui.aaToggle?.showValue(if (aaEnabled) "Switch to phone-screen sharing" else "Enable Android Auto mode")
        val ready = SdkBridge.isReady()
        ui.enable?.showValue(if (ready) "Review permissions" else "Enable vehicle services")
        ui.sdk?.showValue(SdkBridge.error() ?: if (ready) "Enabled on this phone" else "Off until you enable them")
        if (!ready) {
            ui.lock?.isEnabled = false
            ui.unlock?.isEnabled = false
            ui.scan?.isEnabled = false
            ui.vehicle?.showValue("Your Wuling")
            ui.vin?.showValue("No vehicle selected")
            ui.key?.showValue("Enable vehicle services to connect")
            ui.session?.showValue("Sign in after enabling vehicle services")
            ui.signIn?.showValue("Sign in")
            ui.signOut?.isEnabled = false
            ui.setup?.visibility = View.VISIBLE
            return
        }
        try {
            val signedIn = SdkBridge.signedIn()
            val vin = if (signedIn) SdkBridge.vin() else ""
            ui.vehicle?.showValue(if (vin.isEmpty()) "Your Wuling" else "My Wuling")
            ui.vin?.showValue(if (vin.isEmpty()) "No vehicle selected" else if (selectedTab == ACCOUNT) "VIN  $vin" else "VIN  ··· ${vin.takeLast(6)}")
            ui.session?.showValue(if (signedIn) "Signed in to your Wuling account" else "Use your existing My Wuling account")
            ui.signIn?.showValue(if (signedIn) "Switch account" else "Sign in")
            ui.signOut?.isEnabled = signedIn
            ui.setup?.visibility = if (signedIn && vin.isNotEmpty()) View.GONE else View.VISIBLE
            val state = SdkBridge.keyState(this)
            ui.key?.showValue(when (state) {
                -2 -> "Bluetooth is off"
                -1 -> "Key service unavailable · check permissions"
                0 -> "No key provisioned for this installation"
                1 -> "Key available · not connected"
                2, 14 -> "Searching for your vehicle…"
                3 -> "Vehicle detected"
                4 -> "Connecting to your vehicle…"
                5 -> "Connected · authenticating…"
                6 -> "Authenticated · ready to use"
                7 -> "Disconnected from your vehicle"
                8, 9, 10, 11 -> "Key provisioning in progress"
                12 -> "Updating the vehicle key…"
                13 -> "Key service sleeping"
                15 -> "Authentication pending"
                else -> "Key status: $state"
            })
            val canControl = signedIn && vin.isNotEmpty() && state == 6
            ui.lock?.isEnabled = canControl
            ui.unlock?.isEnabled = canControl
            ui.scan?.isEnabled = signedIn && vin.isNotEmpty() && state !in 2..6 && state != 14
            ui.scan?.showValue(when (state) {
                6 -> "Key connected"
                2, 3, 4, 5, 14 -> "Connecting…"
                else -> "Connect key"
            })
        } catch (e: Exception) {
            ui.lock?.isEnabled = false
            ui.unlock?.isEnabled = false
            ui.scan?.isEnabled = false
            ui.key?.showValue("Key status unavailable: ${e.javaClass.simpleName}")
        }
    }

    private fun guarded(block: () -> Unit) {
        try { block() }
        catch (e: Exception) { message("Unable to continue", e.message ?: e.javaClass.simpleName) }
        catch (e: LinkageError) { message("SDK compatibility error", e.javaClass.simpleName) }
    }

    private fun message(title: String, detail: String) {
        if (!isFinishing && !isDestroyed) AlertDialog.Builder(this).setTitle(title).setMessage(detail).setPositiveButton("OK", null).show()
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun text(value: String, size: Int, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value; textSize = size.toFloat(); setTextColor(color)
        setLineSpacing(dp(3).toFloat(), 1f)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }
    private fun TextView.showValue(value: String) { if (text != value) text = value }
    private fun View.accessibilityHeadingCompat() { if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true }
    private fun eyebrow(value: String) = text(value, 11, palette.muted, true).apply { letterSpacing = 0.1f }
    private fun sectionTitle(value: String) = text(value, 18, palette.ink, true).apply {
        setPadding(0, dp(6), 0, dp(12)); accessibilityHeadingCompat()
    }
    private fun rounded(fill: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(fill); cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }
    private fun card(page: LinearLayout, tinted: Boolean = false) = column().apply {
        setPadding(dp(18), dp(16), dp(18), dp(16))
        background = rounded(if (tinted) palette.tint else palette.surface, 22)
        page.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })
    }
    private fun glyph(icon: Glyph, color: Int = palette.accent) = GlyphDrawable(icon, color, palette.disabledInk, dp(23))
    private fun iconView(icon: Glyph) = View(this).apply {
        background = glyph(icon); layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private fun button(label: String, icon: Glyph? = null, primary: Boolean = false, topIcon: Boolean = false,
                       quiet: Boolean = false, action: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; textSize = 15f; letterSpacing = 0f
        minHeight = dp(52); minWidth = 0
        setPadding(dp(14), dp(12), dp(14), dp(12))
        gravity = Gravity.CENTER
        stateListAnimator = null
        backgroundTintList = null
        val enabledColor = if (primary) palette.onAccent else if (quiet) palette.accent else palette.ink
        setTextColor(ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()), intArrayOf(palette.disabledInk, enabledColor)))
        val states = StateListDrawable().apply {
            addState(intArrayOf(-android.R.attr.state_enabled), rounded(palette.disabledSurface, 14))
            addState(intArrayOf(), rounded(if (primary) palette.accent else palette.surface,
                14, if (primary || quiet) null else palette.border))
        }
        background = RippleDrawable(ColorStateList.valueOf(palette.ripple), states, null)
        if (icon != null) {
            val drawable = glyph(icon, if (primary) palette.onAccent else palette.accent)
            if (topIcon) setCompoundDrawablesRelativeWithIntrinsicBounds(null, drawable, null, null)
            else setCompoundDrawablesRelativeWithIntrinsicBounds(drawable, null, null, null)
            compoundDrawablePadding = dp(8)
        }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
        setOnClickListener { action() }
    }
    private fun compactActionButton(label: String, icon: Glyph, action: () -> Unit) =
        button(label, icon, topIcon = true, action = action).apply {
            minHeight = dp(68)
            textSize = 13f
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
    private fun readinessRow(title: String, onClick: (() -> Unit)? = null): Pair<LinearLayout, TextView> {
        val badge = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(170)
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(38)
            setPadding(0, dp(4), 0, dp(4))
            addView(text(title, 13, palette.ink), LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
            addView(badge, LinearLayout.LayoutParams(-2, -2))
            if (onClick != null) {
                background = RippleDrawable(ColorStateList.valueOf(palette.ripple), null, null)
                setOnClickListener { onClick() }
            }
        }
        return row to badge
    }
    private fun styleBadge(view: TextView, label: String, tone: Int) {
        view.showValue(label)
        if (view.tag == tone) return
        view.tag = tone
        val (fg, bg) = when (tone) {
            1 -> palette.ok to palette.okTint
            2 -> palette.warn to palette.warnTint
            else -> palette.muted to palette.disabledSurface
        }
        view.setTextColor(fg)
        view.background = rounded(bg, 12)
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        private const val VEHICLE = 0
        private const val CONNECT = 1
        private const val ACCOUNT = 2
    }
}
