package com.example.gpstracker.data.telematics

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
import com.example.gpstracker.MainActivity
import com.example.gpstracker.R
import com.example.gpstracker.tracing.Tracing
import com.example.gpstracker.ui.model.CarSource

/**
 * Keeps trips recording with the phone's GPS while the screen is off or another app is open.
 *
 * Android only lets an app use the GPS in the background while it shows a notification, so
 * this service does nothing but that: the GPS itself is read by [PhoneTelemetrySource], which
 * keeps running in the app as long as the app is alive. The service starts only while the app
 * is on screen (Android does not allow starting it from the background).
 */
class TripRecordingService : Service() {
    private val tracer = Tracing.tracer("app")

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.recording_channel), NotificationManager.IMPORTANCE_LOW).apply {
                    description = getString(R.string.recording_channel_description)
                },
            )
        }
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification_car)
            .setContentTitle(getString(R.string.recording_title))
            .setContentText(getString(R.string.recording_text))
            .setContentIntent(openApp)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
            tracer.info("trip recording in the background is on")
        } catch (e: SecurityException) {
            // the location permission was taken away; recording goes on only while the app is open
            tracer.warn("background trip recording not allowed", "error" to e.javaClass.simpleName)
            stopSelf()
        }
        // not restarted by the system after being stopped: it could not use the GPS from the background
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        tracer.info("trip recording in the background is off")
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "trip_recording"
        private const val NOTIFICATION_ID = 1

        /** Starts or stops the service to match [source]. Call while the app is on screen. */
        fun sync(context: Context, source: CarSource) {
            val intent = Intent(context, TripRecordingService::class.java)
            if (source == CarSource.Phone && PhonePermissions.locationAllowed(context)) {
                try {
                    ContextCompat.startForegroundService(context, intent)
                } catch (e: IllegalStateException) {
                    // the app was not on screen after all; it is tried again when it is
                    Tracing.tracer("app").warn("could not start background trip recording", "error" to e.javaClass.simpleName)
                }
            } else {
                context.stopService(intent)
            }
        }
    }
}
