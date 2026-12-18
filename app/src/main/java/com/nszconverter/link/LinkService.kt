package com.nszconverter.link

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.nszconverter.MainActivity
import com.nszconverter.NSZConverterApp
import com.nszconverter.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Runs while files go between devices, so leaving the screen or turning the display off doesn't stop them. */
class LinkService : Service() {
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(ID, n)
        if (wake == null) wake = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kumquat:link").apply { setReferenceCounted(false); acquire(12 * 60 * 60 * 1000L) }
        @Suppress("DEPRECATION")
        if (wifi == null) wifi = runCatching {
            (applicationContext.getSystemService(WIFI_SERVICE) as WifiManager).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "kumquat:link")
                .apply { setReferenceCounted(false); acquire() }
        }.getOrNull()
        scope.launch {
            val nm = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
            while (isActive) { delay(1500); nm.notify(ID, build()) }
        }
        return START_NOT_STICKY
    }

    private fun build(): Notification {
        val (text0, pct) = Link.headline()
        val idle = text0.isEmpty()
        val text = if (idle) com.nszconverter.util.Tr.s(R.string.link_notify_visible) else text0
        val tap = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, NSZConverterApp.NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(com.nszconverter.util.Tr.s(if (idle) R.string.link_notify_visible_title else R.string.link_notify_title))
            .setContentText(text.take(90))
            .setProgress(if (idle) 0 else 100, pct.coerceIn(0, 100), false)
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(tap)
            .build()
    }

    override fun onDestroy() {
        scope.coroutineContext[Job]?.cancel()
        runCatching { wake?.release() }; runCatching { wifi?.release() }
        super.onDestroy()
    }

    companion object { const val ID = 2043 }
}
