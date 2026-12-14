package dev.wuling.essentials.aa

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import dev.wuling.essentials.R
import java.net.BindException
import java.net.InetAddress
import java.net.ServerSocket

/**
 * Helpers for Google Android Auto's developer head unit server (127.0.0.1:5277).
 *
 * Adapted from alimorgaan/AA-Bridge (GPL-3.0) without androidx dependencies.
 */
object AndroidAutoServer {
    const val PORT = 5277
    const val ANDROID_AUTO_PACKAGE = "com.google.android.projection.gearhead"
    private const val CHANNEL_ID = "aa_needs_tap"
    private const val NOTIFICATION_ID = 301

    /**
     * Probes whether Android Auto's head unit server is listening on [port] by attempting to bind
     * 127.0.0.1:[port] rather than opening a TCP connection. AA's developer head unit server
     * stops answering subsequent connections after an ungracefully closed client socket.
     * Must be called off the main thread.
     */
    fun isListening(port: Int = PORT): Boolean = runCatching {
        ServerSocket(port, 1, InetAddress.getByName("127.0.0.1")).close()
        false
    }.getOrElse { it is BindException }

    fun isInstalled(context: Context): Boolean = runCatching {
        context.packageManager.getPackageInfo(ANDROID_AUTO_PACKAGE, 0)
        true
    }.getOrDefault(false)

    fun settingsIntent(context: Context): Intent? = listOfNotNull(
        Intent("com.google.android.projection.gearhead.SETTINGS").setPackage(ANDROID_AUTO_PACKAGE),
        Intent().setClassName(
            ANDROID_AUTO_PACKAGE,
            "com.google.android.projection.gearhead.companion.settings.DefaultSettingsActivity",
        ),
        context.packageManager.getLaunchIntentForPackage(ANDROID_AUTO_PACKAGE),
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$ANDROID_AUTO_PACKAGE")),
    ).firstOrNull { it.resolveActivity(context.packageManager) != null }
        ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun openSettings(context: Context): Boolean {
        val intent = settingsIntent(context) ?: return false
        return runCatching { context.startActivity(intent) }.isSuccess
    }

    @Suppress("DEPRECATION")
    fun notifyNeedsTap(context: Context, notResponding: Boolean = false) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Android Auto status", NotificationManager.IMPORTANCE_HIGH),
            )
        }
        val openIntent = settingsIntent(context)
        val open = openIntent?.let {
            PendingIntent.getActivity(
                context,
                0,
                it,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
        val title = if (notResponding) {
            "Android Auto server not responding"
        } else {
            "Start Android Auto head unit server"
        }
        val text = if (notResponding) {
            "Tap to open Android Auto settings, stop and restart the head unit server (⋮ → Start head unit server)."
        } else {
            "Tap to open Android Auto settings, then tap ⋮ → Start head unit server."
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CHANNEL_ID)
        } else {
            Notification.Builder(context).setPriority(Notification.PRIORITY_HIGH)
        }
        builder.setSmallIcon(R.drawable.ic_aa_bridge)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
        if (open != null) {
            builder.setContentIntent(open)
            builder.addAction(Notification.Action.Builder(null, "Open Android Auto", open).build())
        }
        runCatching { manager.notify(NOTIFICATION_ID, builder.build()) }
    }

    fun cancelNeedsTap(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
    }
}
