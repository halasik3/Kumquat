package com.nszconverter

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class NSZConverterApp : Application(), Configuration.Provider {

    @Inject lateinit var workerFactory: HiltWorkerFactory

    override fun attachBaseContext(base: Context) = super.attachBaseContext(com.nszconverter.util.Lang.wrap(base))

    override fun onCreate() {
        super.onCreate()
        com.nszconverter.util.Tr.ctx = this   // first: everything below may show translated text (Tr), e.g. the notification channels
        com.nszconverter.util.DateStyle.load(this)
        com.nszconverter.util.Opts.load(this)
        com.nszconverter.link.Link.init(this)
        initPython()
        runCatching { createNotificationChannel() }
        com.nszconverter.util.TranslationPreview.init(this)
        com.nszconverter.tasks.TaskQueue.init(this)
        com.nszconverter.ui.cleanup.CleanupSummary.init(this)
        com.nszconverter.util.Leftovers.sweepOnStart(this)
    }

    /** In the background: the first screen doesn't wait for it (Py.get waits where Python is needed). */
    private fun initPython() = com.nszconverter.util.Py.start(this)

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.notif_channel_desc)
                setShowBadge(false)
            }
            mgr.createNotificationChannel(channel)
            mgr.createNotificationChannel(
                NotificationChannel(DONE_CHANNEL_ID, com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_notif_done_channel), NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { description = com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_notif_done_desc) },
            )
        }
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .setMinimumLoggingLevel(android.util.Log.INFO)
            .build()

    companion object {
        const val NOTIFICATION_CHANNEL_ID = "nsz_conversion_channel"
        const val DONE_CHANNEL_ID = "finished_jobs"
    }
}
