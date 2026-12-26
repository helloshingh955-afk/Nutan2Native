package com.abhishek.nutan2

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat

class TimerForegroundService : Service() {

    private val channelId = "nutan2_timer_channel"
    private val notifId = 1001
    private val handler = Handler(Looper.getMainLooper())
    private var subjectCode = "M"
    private var isRunning = false
    private val prefs by lazy { getSharedPreferences("nutan2_store", Context.MODE_PRIVATE) }

    private val ticker = object : Runnable {
        override fun run() {
            if (isRunning) {
                val secs = prefs.getLong("sec_$subjectCode", 0L) + 1L
                prefs.edit().putLong("sec_$subjectCode", secs).apply()
                updateNotification("[$subjectCode] Study Timer Running", NativeEngine.formatTime(secs))
                handler.postDelayed(this, 1000)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "START" -> {
                subjectCode = intent.getStringExtra("sub") ?: "M"
                isRunning = true
                val secs = prefs.getLong("sec_$subjectCode", 0L)
                try { startForeground(notifId, buildNotification("[$subjectCode] Study Timer Running", NativeEngine.formatTime(secs))) } catch (_: SecurityException) { stopSelf() }
                handler.removeCallbacks(ticker)
                handler.postDelayed(ticker, 1000)
            }
            "STOP" -> {
                isRunning = false
                handler.removeCallbacks(ticker)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_STICKY
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(channelId, "Nutan 2 Live Timer", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
        }
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE)
        val stopIntent = Intent(this, TimerForegroundService::class.java).apply { action = "STOP" }
        val stopPi = PendingIntent.getService(this, 1, stopIntent, PendingIntent.FLAG_IMMUTABLE)

        return NotificationCompat.Builder(this, channelId)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentIntent(pi)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopPi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun updateNotification(title: String, text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(notifId, buildNotification(title, text))
    }

    override fun onDestroy() {
        isRunning = false
        handler.removeCallbacks(ticker)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
