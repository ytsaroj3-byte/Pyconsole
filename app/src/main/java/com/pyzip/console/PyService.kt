package com.pyzip.console

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.Process
import androidx.core.app.NotificationCompat
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import java.io.File

/** Runs in its own process (":py"). Destroying the service kills the process = hard STOP. */
class PyService : Service() {

    companion object {
        const val ACTION_RUN = "run"
        const val ACTION_INSTALL = "install"
        private const val CHANNEL = "pyrun"
        @Volatile private var active = false
    }

    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Script running", NotificationManager.IMPORTANCE_LOW)
            )
        }
        if (!Python.isStarted()) Python.start(AndroidPlatform(this))
    }

    private fun notification(title: String): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle(title)
            .setContentText("Tap to open the console")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        val dir = intent?.getStringExtra("dir")
        val entry = intent?.getStringExtra("entry") ?: "main.py"
        if (action == null || dir == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(1, notification(if (action == ACTION_RUN) "Running $entry" else "Installing requirements"))
        if (active) return START_NOT_STICKY
        active = true

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pyzip:run").apply { acquire(6 * 60 * 60 * 1000L) }

        Thread({
            try {
                val mod = Python.getInstance().getModule("runner")
                val runDir = File(filesDir, "run").absolutePath
                if (action == ACTION_RUN) mod.callAttr("run", dir, entry, runDir)
                else mod.callAttr("install", dir, runDir)
            } catch (t: Throwable) {
                RunLog.append(this, 'e', "[!] Python error: ${t.message}")
                try { File(File(filesDir, "run"), "running").delete() } catch (_: Exception) {}
            } finally {
                active = false
                stopSelf()
            }
        }, "py-runner").start()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        try { wake?.let { if (it.isHeld) it.release() } } catch (_: Exception) {}
        try { File(File(filesDir, "run"), "running").delete() } catch (_: Exception) {}
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
        Process.killProcess(Process.myPid())   // fresh interpreter next time
    }
}
