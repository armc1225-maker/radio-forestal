package gt.forestal.radio

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * Mantiene la radio viva con la pantalla apagada (servicio en primer plano).
 */
class RadioService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            RadioEngine.stop()
            if (Build.VERSION.SDK_INT >= 24) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
            stopSelf()
            return START_NOT_STICKY
        }

        val nick = intent?.getStringExtra(EXTRA_NICK) ?: "Radio"
        val channel = intent?.getStringExtra(EXTRA_CHANNEL) ?: "forestal"
        val secret = intent?.getStringExtra(EXTRA_SECRET) ?: ""

        val notification = buildNotification(channel)
        if (Build.VERSION.SDK_INT >= 29) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            if (Build.VERSION.SDK_INT >= 30) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            // El tipo "ubicacion" solo se declara si el permiso ya fue concedido (Android 14 lo exige).
            val hasLocation =
                checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                    checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            if (hasLocation) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            startForeground(NOTIF_ID, notification, type)
        } else {
            startForeground(NOTIF_ID, notification)
        }

        RadioEngine.start(this, nick, channel, secret)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        RadioEngine.stop()
        super.onDestroy()
    }

    private fun buildNotification(channel: String): Notification {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Radio activa", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, RadioService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("Radio Forestal activa")
            .setContentText("Canal «$channel» · sin internet")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(
                @Suppress("DEPRECATION")
                Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "Desconectar", stop).build()
            )
            .build()
    }

    companion object {
        const val ACTION_STOP = "gt.forestal.radio.STOP"
        const val EXTRA_NICK = "nick"
        const val EXTRA_CHANNEL = "channel"
        const val EXTRA_SECRET = "secret"
        private const val CHANNEL_ID = "radio_activa"
        private const val NOTIF_ID = 7
    }
}
