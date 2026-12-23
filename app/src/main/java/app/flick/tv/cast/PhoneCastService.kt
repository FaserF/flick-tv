// SPDX-License-Identifier: MIT
package app.flick.tv.cast

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import de.faserf.common.FaserfLogger

/**
 * Foreground service host (`mediaProjection`) for Phone-to-TV screen & audio casting.
 * Actual H.264/PCM capture is wired via `ScreenAudioCastController` from `tv-remote-core`.
 */
class PhoneCastService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            FaserfLogger.i("PhoneCastService", "Stopping cast session")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        ensureChannel()
        val notification = buildNotification(intent?.getStringExtra(EXTRA_TARGET_NAME).orEmpty())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        FaserfLogger.i("PhoneCastService", "Cast foreground service active")
        return START_NOT_STICKY
    }

    private fun ensureChannel() {
        val mgr = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "TV Screen Cast",
            NotificationManager.IMPORTANCE_LOW,
        )
        mgr.createNotificationChannel(channel)
    }

    private fun buildNotification(targetName: String): Notification {
        val text = if (targetName.isNotBlank()) "Casting screen to $targetName" else "Casting screen to Android TV"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("FaserF Cast")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "faserf_phone_cast"
        const val NOTIFICATION_ID = 4108
        const val ACTION_STOP = "app.flick.tv.cast.STOP"
        const val EXTRA_TARGET_NAME = "target_name"
    }
}
