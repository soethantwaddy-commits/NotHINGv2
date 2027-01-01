package com.nothing.meshlink

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build

class NotificationHelper(private val context: Context) {
    private val preferences = context.getSharedPreferences("nothing_prefs", Context.MODE_PRIVATE)
    private val isMyanmar: Boolean get() = preferences.getString("app_lang", "en-GB") == "my"
    private val channelId: String
        get() = if (preferences.getBoolean("notification_vibration", true)) {
            "nothing_messages_vibration"
        } else {
            "nothing_messages_silent"
        }

    fun showIncomingMessage(message: String) {
        if (!preferences.getBoolean("notifications_enabled", false) ||
            !preferences.getBoolean("notify_new_message", true) ||
            preferences.getBoolean("notification_dnd", false)) return
        val hidden = preferences.getBoolean("hide_notification_content", false) ||
            !preferences.getBoolean("notification_preview", true)
        show(
            title = if (isMyanmar) "NotHING • မက်ဆေ့ချ်အသစ်" else "NotHING • New message",
            body = if (hidden) {
                if (isMyanmar) "မက်ဆေ့ချ်အသစ် ရရှိထားသည်" else "You received a message"
            } else message.take(180),
            notificationId = (System.currentTimeMillis() and 0x7fffffff).toInt()
        )
    }

    fun showConnection(peerName: String) {
        if (!preferences.getBoolean("notifications_enabled", false) ||
            !preferences.getBoolean("notify_connection", true) ||
            preferences.getBoolean("notification_dnd", false)) return
        val hidden = preferences.getBoolean("hide_notification_content", false)
        show(
            title = if (isMyanmar) "ဘလူးတုသ် ချိတ်ဆက်ပြီးပါပြီ" else "Bluetooth connected",
            body = if (hidden) {
                if (isMyanmar) "Bluetooth ချိတ်ဆက်မှု အသက်ဝင်နေသည်" else "Bluetooth connection is active"
            } else if (isMyanmar) "$peerName နှင့် ချိတ်ဆက်ထားသည်" else "Connected to $peerName",
            notificationId = 2002
        )
    }

    fun showDisconnected(peerName: String) {
        if (!preferences.getBoolean("notifications_enabled", false) ||
            !preferences.getBoolean("notify_connection", true) ||
            preferences.getBoolean("notification_dnd", false)) return
        val hidden = preferences.getBoolean("hide_notification_content", false)
        show(
            title = if (isMyanmar) "ဘလူးတုသ် ပြတ်တောက်သွားသည်" else "Bluetooth disconnected",
            body = if (hidden) {
                if (isMyanmar) "Bluetooth ချိတ်ဆက်မှု ပြတ်တောက်သွားသည်" else "Bluetooth connection was lost"
            } else if (isMyanmar) "$peerName နှင့် ချိတ်ဆက်မှု ပြတ်တောက်သွားသည်" else "Connection to $peerName was lost",
            notificationId = 2003
        )
    }

    fun prepareForUserOptIn() {
        ensureChannel()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(channelId) == null) {
            val vibration = preferences.getBoolean("notification_vibration", true)
            val channel = NotificationChannel(
                channelId,
                "NotHING messages and connections",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "New message and Bluetooth connection alerts"
                setSound(null, null)
                enableVibration(vibration)
                if (vibration) vibrationPattern = longArrayOf(0, 120, 80, 120)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun show(title: String, body: String, notificationId: Int) {
        ensureChannel()
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("open_chat", true)
        }
        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        val pendingIntent = PendingIntent.getActivity(
            context, notificationId, intent, pendingFlags
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(context, channelId)
        } else {
            Notification.Builder(context).setPriority(Notification.PRIORITY_DEFAULT)
        }
        val notification = builder
            .setSmallIcon(R.drawable.launcher_mark)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setDefaults(if (Build.VERSION.SDK_INT < 26 &&
                preferences.getBoolean("notification_vibration", true)) Notification.DEFAULT_VIBRATE else 0)
            .build()
        try {
            manager.notify(notificationId, notification)
        } catch (_: SecurityException) {
            // Permission can be revoked while the app is running.
        }
    }
}
