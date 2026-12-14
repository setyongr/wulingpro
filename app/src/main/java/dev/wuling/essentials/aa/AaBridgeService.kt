package dev.wuling.essentials.aa

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import android.view.MotionEvent
import android.view.Surface
import dev.wuling.essentials.AaCastBridge
import dev.wuling.essentials.MainActivity
import dev.wuling.essentials.R

/**
 * Foreground host service keeping the local Android Auto session and private car VirtualDisplay
 * alive while QingLink Stream 0 is streaming, even when the phone screen turns off or switches apps.
 */
class AaBridgeService : Service() {
    companion object {
        private const val TAG = "WulingAA"
        private const val CHANNEL_ID = "aa_bridge_session"
        private const val NOTIFICATION_ID = 302
        private const val SERVER_POLL_MS = 2_000L
        private const val NOT_RESPONDING_RETRY_MS = 10_000L
        private const val WATCHDOG_CHECK_MS = 5_000L
        private const val WATCHDOG_STARTUP_MS = 60_000L
        private const val WATCHDOG_STALL_MS = 15_000L
        private const val WATCHDOG_STALL_MAX_MS = 120_000L
        private const val SERVER_LOST_MS = 30_000L

        const val ACTION_START = "dev.wuling.essentials.aa.START"
        const val ACTION_STOP = "dev.wuling.essentials.aa.STOP"

        @Volatile
        var active: AaBridgeService? = null
            private set

        fun start(context: Context) {
            val intent = Intent(context, AaBridgeService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            active?.stopSession() ?: runCatching {
                context.stopService(Intent(context, AaBridgeService::class.java))
            }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null
    private lateinit var display: AaCarDisplay
    private var decoder: AaVideoDecoder? = null
    @Volatile private var released = false
    @Volatile private var openingAa = false
    @Volatile private var pollThread: Thread? = null
    private var watchdogRestartStreak = 0
    private var inactiveSince = 0L
    private var foregroundStarted = false

    private val watchdogTick = object : Runnable {
        override fun run() {
            if (released) return
            val session = AaSession.active
            if (display.mode == AaCarDisplay.Mode.AA) {
                if (session == null) {
                    Log.i(TAG, "Watchdog: AA session ended -- showing Closed screen")
                    watchdogRestartStreak = 0
                    display.showStatus(CarScreen.CLOSED)
                    updateStatus("Android Auto closed on head unit")
                } else {
                    val staleMs = System.currentTimeMillis() - session.lastVideoFrameAt
                    if (session.isConnectionActive) inactiveSince = 0L
                    if (session.hasReceivedVideo && !session.isConnectionActive) {
                        val now = System.currentTimeMillis()
                        if (inactiveSince == 0L) inactiveSince = now
                        if (now - inactiveSince > SERVER_LOST_MS) {
                            Log.w(TAG, "Watchdog: AA connection lost >${SERVER_LOST_MS}ms -- restarting")
                            inactiveSince = 0L
                            session.stop()
                            openAndroidAuto()
                            return
                        }
                    } else if (!session.hasReceivedVideo) {
                        if (staleMs > WATCHDOG_STARTUP_MS) {
                            Log.w(TAG, "Watchdog: no AA video after ${staleMs}ms")
                            session.stop()
                            onAaNotResponding()
                            return
                        }
                    } else {
                        val threshold = (WATCHDOG_STALL_MS * (1 shl watchdogRestartStreak.coerceAtMost(3)))
                            .coerceAtMost(WATCHDOG_STALL_MAX_MS)
                        if (staleMs > threshold) {
                            Log.w(TAG, "Watchdog: AA video stalled ${staleMs}ms -- restarting")
                            watchdogRestartStreak++
                            session.stop()
                            openAndroidAuto()
                            return
                        } else if (staleMs < WATCHDOG_CHECK_MS) {
                            watchdogRestartStreak = 0
                            updateStatus("Android Auto streaming (${session.videoFrames} frames)")
                        }
                    }
                }
            } else {
                display.redraw()
            }
            main.postDelayed(this, WATCHDOG_CHECK_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        active = this
        display = AaCarDisplay(this, onOpenAa = { openAndroidAuto() })
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WulingEssentials:AaBridge")?.apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSession()
            return START_NOT_STICKY
        }
        startForegroundCompat()
        syncFromBridge()
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        cleanup()
        if (active === this) active = null
        super.onDestroy()
    }

    fun syncFromBridge() {
        if (released) return
        val w = AaCastBridge.currentWidth()
        val h = AaCastBridge.currentHeight()
        val surface = AaCastBridge.currentSurface()
        if (w > 0 && h > 0) {
            display.attach(surface, w, h)
        }
        if (surface != null && surface.isValid && AaSession.active == null &&
            display.mode != AaCarDisplay.Mode.AA && display.screen != CarScreen.CLOSED
        ) {
            openAndroidAuto()
        }
    }

    fun onSurfaceUpdated(surface: Surface?, w: Int, h: Int) {
        if (released) return
        display.attach(surface, w, h)
        if (surface != null && surface.isValid) {
            if (AaSession.active == null && display.mode != AaCarDisplay.Mode.AA && display.screen != CarScreen.CLOSED) {
                openAndroidAuto()
            } else {
                display.redraw()
            }
        }
    }

    fun onStreamResumed() {
        if (released) return
        display.redraw()
    }

    fun dispatchTouch(copy: MotionEvent) {
        if (released) {
            copy.recycle()
            return
        }
        display.dispatchMotionEvent(copy)
    }

    fun openAndroidAuto() {
        if (released) return
        if (AaSession.active != null) {
            showAaSurface()
            return
        }
        synchronized(this) {
            if (openingAa) return
            openingAa = true
        }
        display.showStatus(CarScreen.STARTING)
        updateStatus("Starting Android Auto…")
        Thread({
            try {
                if (!AndroidAutoServer.isListening()) {
                    Log.i(TAG, "AA head unit server not listening on :${AndroidAutoServer.PORT}")
                    openingAa = false
                    main.post {
                        if (released) return@post
                        display.showStatus(CarScreen.WAITING)
                        AndroidAutoServer.notifyNeedsTap(this)
                        updateStatus("Waiting for Android Auto head unit server")
                        startServerPoll(SERVER_POLL_MS)
                    }
                    return@Thread
                }
                Thread.sleep(2000)
                if (released || (display.screen == CarScreen.CLOSED && display.mode == AaCarDisplay.Mode.STATUS)) {
                    return@Thread
                }
                val session = AaSession(this, AaSession.Config(preview = false))
                session.onEstablished = {
                    AndroidAutoServer.cancelNeedsTap(this)
                    updateStatus("Android Auto connected")
                }
                session.onGaveUp = {
                    main.post { onAaNotResponding() }
                }
                session.onEnded = {
                    main.post {
                        if (!released) {
                            display.showStatus(CarScreen.CLOSED)
                            updateStatus("Android Auto closed")
                        }
                    }
                }
                session.start()
                main.post {
                    if (!released) showAaSurface()
                }
            } finally {
                openingAa = false
            }
        }, "AA-server-check").start()
    }

    private fun onAaNotResponding() {
        if (released || display.screen == CarScreen.CLOSED) return
        display.showStatus(CarScreen.NOT_RESPONDING)
        AndroidAutoServer.notifyNeedsTap(this, notResponding = true)
        updateStatus("Android Auto server not responding")
        startServerPoll(NOT_RESPONDING_RETRY_MS)
    }

    private fun startServerPoll(intervalMs: Long) {
        if (released || pollThread?.isAlive == true) return
        pollThread = Thread({
            try {
                while (!released) {
                    Thread.sleep(intervalMs)
                    val screen = display.screen
                    val waiting = screen == CarScreen.WAITING || screen == CarScreen.NOT_RESPONDING
                    if (display.mode != AaCarDisplay.Mode.STATUS || !waiting) return@Thread
                    if (AndroidAutoServer.isListening()) {
                        main.post {
                            if (!released && display.mode == AaCarDisplay.Mode.STATUS &&
                                (display.screen == CarScreen.WAITING || display.screen == CarScreen.NOT_RESPONDING)
                            ) {
                                openAndroidAuto()
                            }
                        }
                        return@Thread
                    }
                }
            } catch (_: InterruptedException) {
            }
        }, "AA-server-poll").apply {
            isDaemon = true
            start()
        }
    }

    private fun showAaSurface() {
        main.removeCallbacks(watchdogTick)
        main.postDelayed(watchdogTick, WATCHDOG_CHECK_MS)
        val config = AaServiceDiscovery.configFromSettings(this, preview = false)
        val mySession = AaSession.active
        display.showAa(
            config = config,
            onSurface = { surface ->
                if (surface != null) {
                    val dec = AaVideoDecoder(config.resolution.width, config.resolution.height)
                    dec.start(surface)
                    decoder = dec
                    mySession?.attachVideoSink { ts, nal -> decoder?.feed(ts, nal) }
                } else {
                    if (display.mode != AaCarDisplay.Mode.AA && AaSession.active === mySession) {
                        mySession?.stop()
                    }
                    decoder?.stop()
                    decoder = null
                }
            },
            onTouch = { pointers, actionIndex, action ->
                AaSession.active?.sendTouch(pointers, actionIndex, action)
            },
        )
    }

    fun stopSession() {
        cleanup()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    /** Stops the active AA session/decoder cleanly and launches a fresh session on the car display. */
    fun restartAaSession() {
        if (released) return
        Log.i(TAG, "Restarting Android Auto session to apply updated settings")
        main.removeCallbacks(watchdogTick)
        AaSession.active?.stop()
        decoder?.stop()
        decoder = null
        display.showStatus(CarScreen.STARTING)
        updateStatus("Restarting Android Auto…")
        main.postDelayed({
            if (!released && AaCastBridge.isSessionOwned()) {
                openAndroidAuto()
            }
        }, 300L)
    }

    private fun cleanup() {
        if (released) return
        released = true
        main.removeCallbacksAndMessages(null)
        pollThread?.interrupt()
        pollThread = null
        AndroidAutoServer.cancelNeedsTap(this)
        AaSession.active?.stop()
        decoder?.stop()
        decoder = null
        display.release()
        runCatching { wakeLock?.release() }
        wakeLock = null
        foregroundStarted = false
    }

    private fun updateStatus(text: String) {
        AaCastBridge.updateServiceStatus(text)
        if (foregroundStarted && !released) {
            val nm = getSystemService(NotificationManager::class.java)
            runCatching { nm?.notify(NOTIFICATION_ID, buildNotification(text)) }
        }
    }

    private fun startForegroundCompat() {
        val notification = buildNotification(AaCastBridge.status)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val hasMic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            val types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or
                (if (hasMic) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
            try {
                startForeground(NOTIFICATION_ID, notification, types)
            } catch (e: SecurityException) {
                Log.w(TAG, "startForeground with microphone failed; falling back to mediaPlayback", e)
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            }
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        foregroundStarted = true
    }

    @Suppress("DEPRECATION")
    private fun buildNotification(statusText: String): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Android Auto bridge", NotificationManager.IMPORTANCE_LOW),
            )
        }
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopPending = PendingIntent.getService(
            this,
            1,
            Intent(this, AaBridgeService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            Notification.Builder(this)
        }
        return builder
            .setSmallIcon(R.drawable.ic_aa_bridge)
            .setContentTitle("Wuling Essentials · Android Auto")
            .setContentText(statusText)
            .setContentIntent(openApp)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stopPending).build())
            .build()
    }
}
