package com.nothing.meshlink

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder

class BluetoothConnectionService : Service() {
    companion object {
        const val ACTION_START = "com.nothing.meshlink.action.START_BLUETOOTH_SESSION"
        const val ACTION_STOP = "com.nothing.meshlink.action.STOP_BLUETOOTH_SESSION"
        const val EXTRA_PEER_NAME = "peer_name"
        private const val CHANNEL_ID = "nothing_bluetooth_connection"
        private const val NOTIFICATION_ID = 3101
    }

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopForeground(true)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val peerName = intent?.getStringExtra(EXTRA_PEER_NAME) ?: "NotHING user"
                val isMyanmar = getSharedPreferences("nothing_prefs", Context.MODE_PRIVATE)
                    .getString("app_lang", "en-GB") == "my"
                val openChat = Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    putExtra("open_chat", true)
                }
                val pendingIntent = PendingIntent.getActivity(
                    this,
                    NOTIFICATION_ID,
                    openChat,
                    PendingIntent.FLAG_UPDATE_CURRENT or
                        (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
                )
                val notification = Notification.Builder(this, CHANNEL_ID)
                    .setSmallIcon(R.drawable.launcher_mark)
                    .setContentTitle(if (isMyanmar) "NotHING Bluetooth ချိတ်ဆက်ထားသည်" else "NotHING Bluetooth active")
                    .setContentText(
                        if (isMyanmar) "$peerName နှင့် ချိတ်ဆက်ထားသည် • Chat ဖွင့်ရန်နှိပ်ပါ"
                        else "Connected to $peerName • Tap to open Chat"
                    )
                    .setContentIntent(pendingIntent)
                    .setCategory(Notification.CATEGORY_SERVICE)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setDefaults(0)
                    .build()
                startForeground(NOTIFICATION_ID, notification)
            }
        }
        return START_NOT_STICKY
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Active Bluetooth connection",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps an active NotHING Bluetooth chat connection available"
                setSound(null, null)
                enableVibration(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        stopForeground(true)
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
