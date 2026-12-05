package com.convoy.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import org.json.JSONObject

/**
 * Keeps the trip alive while the phone is locked or Android Auto is on screen:
 * a foreground service that streams GPS to the web app and keeps the mic usable from the car.
 */
class ConvoyService : Service(), LocationListener {

    companion object {
        private const val CHANNEL = "convoy_trip"
        private const val NOTIF_ID = 18
        private const val ACTION_STOP = "com.convoy.app.STOP"

        fun canRun(ctx: Context): Boolean = hasLocation(ctx) || hasMic(ctx)

        fun hasLocation(ctx: Context) =
            ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

        fun hasMic(ctx: Context) =
            ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        fun start(ctx: Context, code: String, title: String, gps: Boolean) {
            if (!canRun(ctx)) return
            val i = Intent(ctx, ConvoyService::class.java)
                .putExtra("code", code).putExtra("title", title).putExtra("gps", gps)
            ctx.startForegroundService(i)
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, ConvoyService::class.java))
        }
    }

    private var lm: LocationManager? = null
    private var gps = true
    private var lastGpsFix = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // Ask the web app to leave the room; it stops this service when done.
            if (!ConvoyStore.command(JSONObject().put("t", "leave"))) stopSelf()
            return START_NOT_STICKY
        }
        val code = intent?.getStringExtra("code") ?: ""
        val title = intent?.getStringExtra("title") ?: "Road trip"
        gps = intent?.getBooleanExtra("gps", true) ?: true

        val notif = buildNotification(code, title)
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                var types = 0
                if (hasLocation(this)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                if (Build.VERSION.SDK_INT >= 30 && hasMic(this)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                startForeground(NOTIF_ID, notif, types)
            } else {
                startForeground(NOTIF_ID, notif)
            }
        } catch (e: Exception) {
            stopSelf()
            return START_NOT_STICKY
        }
        Audio.init(this)
        startLocation()
        return START_NOT_STICKY
    }

    private fun startLocation() {
        val m = getSystemService(LocationManager::class.java) ?: return
        lm = m
        m.removeUpdates(this)
        if (!gps || !hasLocation(this)) return
        try {
            if (m.isProviderEnabled(LocationManager.GPS_PROVIDER))
                m.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000L, 5f, this, Looper.getMainLooper())
            if (m.isProviderEnabled(LocationManager.NETWORK_PROVIDER))
                m.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 5000L, 10f, this, Looper.getMainLooper())
        } catch (e: SecurityException) { /* permission revoked */ }
    }

    override fun onLocationChanged(location: Location) {
        val now = SystemClock.elapsedRealtime()
        if (location.provider == LocationManager.GPS_PROVIDER) lastGpsFix = now
        else if (now - lastGpsFix < 10_000) return // prefer GPS when we have it
        val o = JSONObject()
            .put("t", "pos")
            .put("lat", location.latitude)
            .put("lng", location.longitude)
            .put("acc", location.accuracy.toDouble())
        if (location.hasSpeed()) o.put("spd", location.speed * 3.6)
        if (location.hasBearing()) o.put("hdg", location.bearing.toDouble())
        ConvoyStore.command(o)
    }

    // Older Android versions call these; they're optional on newer ones.
    override fun onProviderEnabled(provider: String) { startLocation() }
    override fun onProviderDisabled(provider: String) {}
    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}

    private fun buildNotification(code: String, title: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Active trip", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, ConvoyService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_flag)
            .setContentTitle("$title · $code")
            .setContentText("Sharing your live location with the convoy")
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_x), "End trip", stop).build())
            .build()
    }

    override fun onDestroy() {
        lm?.removeUpdates(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
