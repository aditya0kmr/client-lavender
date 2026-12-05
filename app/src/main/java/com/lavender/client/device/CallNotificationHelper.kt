package com.lavender.client.device

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.lavender.client.MainActivity

object CallNotificationHelper {
    private const val CHANNEL_ID = "aadya_quick_call"
    private const val NOTIFICATION_ID = 1001

    fun showQuickCallNotification(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        runCatching {
            val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "AADYA Quick Access",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = "Quick access to call or message AADYA (AZ-001)"
                }
                mgr.createNotificationChannel(ch)
            }
            val callIntent = Intent(context, MainActivity::class.java).apply {
                action = "com.lavender.client.ACTION_CALL_AADYA"
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val callPi = PendingIntent.getActivity(context, 1, callIntent, pendingFlags)
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val openPi = PendingIntent.getActivity(context, 0, openIntent, pendingFlags)

            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.sym_action_call)
                .setContentTitle("AADYA (AZ-001)")
                .setContentText("Tap Call AADYA to start a voice session")
                .setOngoing(true)
                .setSilent(true)
                .setContentIntent(openPi)
                .addAction(android.R.drawable.sym_action_call, "Call AADYA", callPi)
                .build()
            mgr.notify(NOTIFICATION_ID, notification)
        }
    }

    fun showProactiveAlert(context: Context, title: String, body: String, isCall: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        runCatching {
            val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val chId = "aadya_proactive_alerts"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val ch = NotificationChannel(
                    chId,
                    "AADYA Proactive Alerts",
                    NotificationManager.IMPORTANCE_HIGH,
                )
                mgr.createNotificationChannel(ch)
            }
            val openIntent = Intent(context, MainActivity::class.java).apply {
                if (isCall) action = "com.lavender.client.ACTION_CALL_AADYA"
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val pi = PendingIntent.getActivity(
                context,
                if (isCall) 2 else 3,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = NotificationCompat.Builder(context, chId)
                .setSmallIcon(if (isCall) android.R.drawable.sym_action_call else android.R.drawable.sym_action_chat)
                .setContentTitle(title)
                .setContentText(body)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()
            mgr.notify(if (isCall) 1002 else 1003, notification)
        }
    }
}
