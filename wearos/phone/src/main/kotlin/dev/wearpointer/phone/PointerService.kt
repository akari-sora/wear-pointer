package dev.wearpointer.phone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import dev.wearpointer.PointerRuntime

/**
 * Keeps sampling and the Bluetooth link alive while the screen is off or
 * another app is in front. The phone's counterpart of the watch's service,
 * with an ordinary ongoing notification instead of a Wear OS Ongoing Activity.
 * Stop is explicit: the notification action, the app's Stop button, or
 * [PointerRuntime.stop]. [START_NOT_STICKY] so a user stop is not undone.
 */
class PointerService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // The transport releases a held HID button as it closes; the BLE desktop
            // releases one after 300 ms without aim. Nothing holds it here any more.
            PhoneInput.leftButton.forget()
            PointerRuntime.teardown()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        return try {
            startForeground(
                NOTIFICATION_ID,
                notification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            )
            // Passing the service lets PointerRuntime.stop() stop it later.
            PointerRuntime.ensureStarted(this)
            START_NOT_STICKY
        } catch (err: Exception) {
            Log.e(TAG, "foreground service failed; not sampling", err)
            PointerRuntime.teardown()
            stopSelf()
            START_NOT_STICKY
        }
    }

    override fun onDestroy() {
        PhoneInput.leftButton.forget()
        PointerRuntime.teardown()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL,
            getString(R.string.notif_channel),
            NotificationManager.IMPORTANCE_LOW,
        )
        manager.createNotificationChannel(channel)
        val immutable = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val stop = PendingIntent.getService(
            this,
            0,
            Intent(this, PointerService::class.java).setAction(ACTION_STOP),
            immutable,
        )
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            immutable,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.notif_text))
            .setSmallIcon(R.drawable.ic_stat_pointer)
            .setContentIntent(open)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, getString(R.string.notif_stop), stop)
            .build()
    }

    companion object {
        const val ACTION_STOP = "dev.wearpointer.STOP"
        private const val CHANNEL = "wear-pointer"
        private const val NOTIFICATION_ID = 1
        private const val TAG = "wear-pointer"
    }
}
