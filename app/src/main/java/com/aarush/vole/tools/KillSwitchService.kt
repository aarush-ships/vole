package com.aarush.vole.tools

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.aarush.vole.VoleApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

class KillSwitchService : Service() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_KILL -> setKilled(applicationContext, true, refreshNotification = false)
            ACTION_RESET -> setKilled(applicationContext, false, refreshNotification = false)
        }
        ensureChannel()
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(isKilled.get()), fgsType)
        _serviceActiveState.value = true
        return START_STICKY
    }

    override fun onDestroy() {
        _serviceActiveState.value = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(CHANNEL_ID, "Vole Kill Switch", NotificationManager.IMPORTANCE_LOW)
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(killed: Boolean): Notification {
        val actionIntent = Intent(this, KillSwitchService::class.java).apply {
            action = if (killed) ACTION_RESET else ACTION_KILL
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pending = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(this, 101, actionIntent, piFlags)
        } else {
            PendingIntent.getService(this, 101, actionIntent, piFlags)
        }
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

        private val _killedState = MutableStateFlow(false)
        val killedState: StateFlow<Boolean> = _killedState.asStateFlow()

        private val _serviceActiveState = MutableStateFlow(false)
        val serviceActiveState: StateFlow<Boolean> = _serviceActiveState.asStateFlow()

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        fun setKilled(ctx: Context, killed: Boolean, refreshNotification: Boolean = true) {
            isKilled.set(killed)
            _killedState.value = killed
            if (killed) {
                com.aarush.vole.engine.TurboSessionRegistry.revokeAll()
                com.aarush.vole.engine.AgentExecutionHudState.clear()
                VoleAccessibilityService.activeInstance?.abortPending()
            }
            val app = ctx.applicationContext as? VoleApp
            if (app != null) {
                scope.launch {
                    if (killed) app.termux.killAll() else app.termux.resetKill()
                }
            }
            if (refreshNotification) start(ctx)
        }

        fun start(ctx: Context) {
            runCatching {
                ContextCompat.startForegroundService(ctx, Intent(ctx, KillSwitchService::class.java))
            }
        }
        const val CHANNEL_ID = "vole_kill_switch"
        const val NOTIF_ID = 4041
        const val ACTION_KILL = "com.aarush.vole.ACTION_KILL_ALL"
        const val ACTION_RESET = "com.aarush.vole.ACTION_RESET_KILL"
    }
}
