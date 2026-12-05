package com.lavender.client.mesh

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
import androidx.core.content.ContextCompat
import com.lavender.client.MainActivity
import com.lavender.client.device.CallNotificationHelper

/**
 * Optional always-on background MESH listener so proactive AADYA calls and
 * reminders surface on Redmi Note 7S even when Lavender is backgrounded.
 */
class MeshForegroundService : Service() {
    private val meshClient = MeshClient()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundNotification()
        val auth = MeshAuthStore.load(this)
        if (auth != null) {
            meshClient.connectWebSocket(
                hostInput = auth.first,
                bearerToken = auth.second,
                onEvent = { evt ->
                    if (evt.agentId == "AZ-001" && (evt.summary.startsWith("[") || evt.state == MeshRuntimeState.RUNNING)) {
                        CallNotificationHelper.showProactiveAlert(
                            this,
                            "AADYA (AZ-001)",
                            evt.summary,
                            isCall = evt.state == MeshRuntimeState.RUNNING,
                        )
                    }
                },
                onStateChange = { _, _ -> },
            )
        }
        return START_STICKY
    }

    private fun startForegroundNotification() {
        val chId = "lavender_mesh_bg"
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && mgr != null) {
            val ch = NotificationChannel(chId, "AADYA Background MESH", NotificationManager.IMPORTANCE_LOW)
            mgr.createNotificationChannel(ch)
        }
        val pi = PendingIntent.getActivity(
            this,
            10,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notif = NotificationCompat.Builder(this, chId)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("AADYA MESH Connected")
            .setContentText("Listening for proactive calls & reminders")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(pi)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1010, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(1010, notif)
        }
    }

    override fun onDestroy() {
        meshClient.disconnect()
        super.onDestroy()
    }

    companion object {
        @Volatile
        var isRunning: Boolean = false
            private set

        fun start(context: Context) {
            isRunning = true
            val i = Intent(context, MeshForegroundService::class.java)
            ContextCompat.startForegroundService(context, i)
        }

        fun stop(context: Context) {
            isRunning = false
            context.stopService(Intent(context, MeshForegroundService::class.java))
        }
    }
}
