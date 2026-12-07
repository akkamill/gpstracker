package com.example.gpstracker.data.telematics

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import com.example.gpstracker.domain.telemetry.ConnectionState
import com.example.gpstracker.domain.telemetry.TelemetrySource
import com.example.gpstracker.model.telemetry.TelemetryPoint
import com.example.gpstracker.telematics.phone.LocationFix
import com.example.gpstracker.telematics.phone.PhoneSampleBuilder
import com.example.gpstracker.tracing.Tracing
import kotlin.math.sqrt
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** What the phone needs to be allowed to do to record trips by itself. */
object PhonePermissions {
    /** Asked for together: precise location, and on Android 13+ showing the "recording" notification. */
    val REQUEST: Array<String> = buildList {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()

    /** Precise location is needed: "approximate" is only good to a few kilometres. */
    fun locationAllowed(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
}

/**
 * The phone itself as the car's sensor: its GPS gives position and speed once a second, the
 * gyroscope how fast the car turns and the accelerometer hard knocks. [PhoneSampleBuilder]
 * turns them into the same samples a vehicle tracker sends.
 *
 * Collecting [points] switches the GPS and sensors on; stopping it switches them off. Without
 * the location permission it waits until the driver allows it. [onPosition] gets every
 * position, so place names can be looked up ahead of the trip's start and end.
 */
class PhoneTelemetrySource(
    private val context: Context,
    private val onPosition: (latitude: Double, longitude: Double) -> Unit = { _, _ -> },
    private val clock: () -> Long = System::currentTimeMillis,
) : TelemetrySource {
    private val tracer = Tracing.tracer("app")
    private val _connection = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val connection: StateFlow<ConnectionState> = _connection.asStateFlow()

    override val points: Flow<TelemetryPoint> = callbackFlow {
        _connection.value = ConnectionState.Connecting
        while (!PhonePermissions.locationAllowed(context)) {
            _connection.value = ConnectionState.Disconnected
            delay(PERMISSION_CHECK_MS)
        }
        _connection.value = ConnectionState.Connecting

        val builder = PhoneSampleBuilder()
        val lock = Any()
        val location = object : LocationListenerCompat {
            override fun onLocationChanged(location: Location) {
                val point = synchronized(lock) { builder.onFix(location.toFix(clock())) }
                if (_connection.value != ConnectionState.Connected) tracer.info("phone GPS has a position")
                _connection.value = ConnectionState.Connected
                onPosition(point.latitude, point.longitude)
                trySend(point)
            }

            override fun onProviderDisabled(provider: String) {
                tracer.warn("phone location is switched off")
                _connection.value = ConnectionState.Disconnected
            }

            override fun onProviderEnabled(provider: String) {
                _connection.value = ConnectionState.Connecting
            }
        }
        val motion = MotionListener(
            onTurnRate = { synchronized(lock) { builder.onTurnRate(it) } },
            onAcceleration = { synchronized(lock) { builder.onAcceleration(it) } },
        )
        val manager = context.getSystemService(LocationManager::class.java)
        val sensors = context.getSystemService(SensorManager::class.java)
        val started = manager != null && startGps(manager, location)
        if (!started) _connection.value = ConnectionState.Disconnected
        sensors?.let(motion::register)
        tracer.info("phone sensors on", "gps" to started, "gyroscope" to (sensors?.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null))

        // without a position for a while, the GPS counts as lost (indoors, in a tunnel)
        launch {
            while (isActive) {
                delay(SILENCE_CHECK_MS)
                synchronized(lock) { builder.onSilence(clock()) }?.let { trySend(it) }
            }
        }

        awaitClose {
            manager?.let { stopGps(it, location) }
            sensors?.unregisterListener(motion)
            _connection.value = ConnectionState.Disconnected
            tracer.info("phone sensors off")
        }
    }

    // the permission is checked just before; a SecurityException means it was taken away meanwhile
    @SuppressLint("MissingPermission")
    private fun startGps(manager: LocationManager, listener: LocationListenerCompat): Boolean = try {
        val request = LocationRequestCompat.Builder(GPS_INTERVAL_MS)
            .setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY)
            .setMinUpdateIntervalMillis(GPS_INTERVAL_MS)
            .build()
        LocationManagerCompat.requestLocationUpdates(
            manager,
            LocationManager.GPS_PROVIDER,
            request,
            ContextCompat.getMainExecutor(context),
            listener,
        )
        true
    } catch (e: SecurityException) {
        tracer.warn("phone GPS not allowed", "error" to e.javaClass.simpleName)
        false
    } catch (e: IllegalArgumentException) {
        tracer.warn("this phone has no GPS", "error" to e.javaClass.simpleName)
        false
    }

    // switching updates off needs no permission (lint cannot tell it apart from switching them on)
    @SuppressLint("MissingPermission")
    private fun stopGps(manager: LocationManager, listener: LocationListenerCompat) =
        LocationManagerCompat.removeUpdates(manager, listener)

    private fun Location.toFix(arrivedMs: Long) = LocationFix(
        timeMs = arrivedMs,
        latitude = latitude,
        longitude = longitude,
        speedMps = if (hasSpeed()) speed.toDouble() else null,
        bearingDeg = if (hasBearing()) bearing.toDouble() else null,
        accuracyM = if (hasAccuracy()) accuracy.toDouble() else null,
    )

    /**
     * Reads the gyroscope (turning), gravity (which way is down) and the accelerometer without
     * gravity (knocks). The rotation around "down" is the car's turn rate, whatever way the
     * phone lies.
     */
    private class MotionListener(
        private val onTurnRate: (Double) -> Unit,
        private val onAcceleration: (Double) -> Unit,
    ) : SensorEventListener {
        private var gravity: FloatArray? = null

        fun register(sensors: SensorManager) {
            listOf(Sensor.TYPE_GRAVITY, Sensor.TYPE_GYROSCOPE, Sensor.TYPE_LINEAR_ACCELERATION).forEach { type ->
                sensors.getDefaultSensor(type)?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
            }
        }

        override fun onSensorChanged(event: SensorEvent) {
            val v = event.values
            when (event.sensor.type) {
                Sensor.TYPE_GRAVITY -> gravity = v.copyOf(AXES)

                Sensor.TYPE_GYROSCOPE -> gravity?.let { g ->
                    val length = sqrt(g[0] * g[0] + g[1] * g[1] + g[2] * g[2])
                    // gravity points up in the phone's axes; rotation around it counter-clockwise is a left turn
                    if (length > MIN_GRAVITY) onTurnRate(((v[0] * g[0] + v[1] * g[1] + v[2] * g[2]) / length).toDouble())
                }

                Sensor.TYPE_LINEAR_ACCELERATION -> onAcceleration(sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]).toDouble())
            }
        }

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit

        private companion object {
            const val AXES = 3
            const val MIN_GRAVITY = 1f
        }
    }

    private companion object {
        const val GPS_INTERVAL_MS = 1_000L
        const val SILENCE_CHECK_MS = 1_000L
        const val PERMISSION_CHECK_MS = 2_000L
    }
}
