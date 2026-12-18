package com.nszconverter.util

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import java.util.concurrent.CountDownLatch

/**
 * Python, started in the background when the app starts (it took a noticeable moment on the main thread before the first screen).
 * [get] waits for it the first time, so anything that needs Python early simply waits as it did before.
 */
object Py {
    private val ready = CountDownLatch(1)

    fun start(ctx: Context) {
        val app = ctx.applicationContext
        Thread {
            try { if (!Python.isStarted()) Python.start(AndroidPlatform(app)) } finally { ready.countDown() }
        }.apply { name = "kumquat-python-start"; start() }
    }

    fun get(): Python {
        if (!Python.isStarted()) ready.await()
        return Python.getInstance()
    }
}
