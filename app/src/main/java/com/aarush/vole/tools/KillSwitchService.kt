package com.aarush.vole.tools

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import java.util.concurrent.atomic.AtomicBoolean

class KillSwitchService : Service() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_KILL -> {
                isKilled.set(true)
                VoleAccessibilityService.activeInstance?.abortPending()
                updateNotification(killed = true)
            }
            ACTION_RESET -> {
                isKilled.set(false)
                updateNotification(killed = false)
            }
            else -> {
                ensureChannel()
                startForeground(NOTIF_ID, buildNotification(isKilled.get()))
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(CHANNEL_ID, "Vole Kill Switch", NotificationManager.IMPORTANCE_LOW)
            nm.createNotificationChannel(ch)
        }
    }

    private fun updateNotification(killed: Boolean) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification(killed))
    }

    private fun buildNotification(killed: Boolean): Notification {
        val actionIntent = Intent(this, KillSwitchService::class.java).apply {
            action = if (killed) ACTION_RESET else ACTION_KILL
        }
        val pending = PendingIntent.getService(
            this,
            101,
            actionIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val label = if (killed) "Resume Bots" else "STOP ALL BOTS"
        val body = if (killed) "Kill switch active — all Termux & UI actions halted." else "Phone control armed. Tap STOP to halt all bots instantly."
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle("Vole Guard")
            .setContentText(body)
            .setOngoing(true)
            .addAction(0, label, pending)
            .build()
    }

    companion object {
        val isKilled = AtomicBoolean(false)
        const val CHANNEL_ID = "vole_kill_switch"
        const val NOTIF_ID = 4041
        const val ACTION_KILL = "com.aarush.vole.ACTION_KILL_ALL"
        const val ACTION_RESET = "com.aarush.vole.ACTION_RESET_KILL"
    }
}
