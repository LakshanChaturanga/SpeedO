package com.speedo.app

import android.annotation.SuppressLint
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.*
import android.location.*
import android.os.*
import java.util.Locale
import kotlin.math.sqrt

class SpeedService : Service(), LocationListener, SensorEventListener {
    private lateinit var lm: LocationManager
    private var wl: PowerManager.WakeLock? = null
    private var lastN = 0L
    private var started = false

    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int) = START_NOT_STICKY

    @SuppressLint("MissingPermission")
    override fun onCreate() {
        super.onCreate()
        Tracker.initVoice(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel("speedo", "SpeedO tracking", NotificationManager.IMPORTANCE_LOW)
        )
        val n = notif("Recording…")
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else {
                startForeground(1, n)
            }
        } catch (e: Exception) {
            stopSelf()
            return
        }
        started = true
        Tracker.svcRunning = true
        wl = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "speedo:track")
            .apply { acquire(12 * 60 * 60 * 1000L) }

        lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        try { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0f, this) } catch (_: Exception) { }
        try { lm.registerGnssStatusCallback(Tracker.gnssCb, Handler(Looper.getMainLooper())) } catch (_: Exception) { }

        val sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        sm.getDefaultSensor(Sensor.TYPE_PRESSURE)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
        sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        sm.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_PRESSURE -> Tracker.onPressure(e.values[0])
            Sensor.TYPE_GYROSCOPE -> Tracker.onGyro(e.values[2], e.timestamp)
            Sensor.TYPE_LINEAR_ACCELERATION -> {
                val mag = sqrt(e.values[0]*e.values[0] + e.values[1]*e.values[1] + e.values[2]*e.values[2])
                Tracker.onLinearAccel(mag)
            }
        }
    }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    private fun notif(t: String): Notification {
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val builder = Notification.Builder(this, "speedo")
            .setContentTitle("SpeedO")
            .setContentText(t)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(pi)
            .setOngoing(true)
        if (Build.VERSION.SDK_INT >= 31) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
        return builder.build()
    }

    override fun onLocationChanged(l: Location) {
        Tracker.onLocation(l)
        val now = SystemClock.elapsedRealtime()
        if (now - lastN > 2000) {
            lastN = now
            getSystemService(NotificationManager::class.java).notify(
                1,
                notif(String.format(Locale.US, "%.1f km/h  •  %.2f km  •  %s", Tracker.kmh, Tracker.distM / 1000, Tracker.state.name))
            )
        }
    }

    override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
    override fun onProviderEnabled(p: String) {}
    override fun onProviderDisabled(p: String) {}

    override fun onDestroy() {
        Tracker.svcRunning = false
        if (started) {
            lm.removeUpdates(this)
            try { lm.unregisterGnssStatusCallback(Tracker.gnssCb) } catch (_: Exception) { }
            (getSystemService(Context.SENSOR_SERVICE) as SensorManager).unregisterListener(this)
            wl?.let { if (it.isHeld) it.release() }
        }
        super.onDestroy()
    }
}
