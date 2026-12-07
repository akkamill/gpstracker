package com.example.gpstracker.telematics.phone

import com.example.gpstracker.domain.geo.GeoMath
import com.example.gpstracker.model.geo.LatLon
import com.example.gpstracker.model.telemetry.GnssQuality
import com.example.gpstracker.model.telemetry.TelemetryPoint
import kotlin.math.abs
import kotlin.math.max

/**
 * One position from the phone's GPS.
 *
 * @property timeMs when it arrived, in epoch milliseconds (the phone's clock)
 * @property speedMps the receiver's own speed (measured from the satellite signal, more precise
 * than comparing positions); null when the phone does not give one
 * @property bearingDeg direction of travel, 0 = north, clockwise; null when unknown
 * @property accuracyM radius in metres the true position is likely within; null when unknown
 */
data class LocationFix(
    val timeMs: Long,
    val latitude: Double,
    val longitude: Double,
    val speedMps: Double? = null,
    val bearingDeg: Double? = null,
    val accuracyM: Double? = null,
)

/**
 * Turns the phone's own readings into the same [TelemetryPoint]s a vehicle tracker produces,
 * so the driving rules do not care where the data comes from. Holds a little state between
 * readings and does no I/O; the app feeds it from the GPS and the motion sensors.
 *
 * A phone can lie anywhere in the car, in any position, so nothing here depends on how it is
 * held:
 * - **Speed** comes from the GPS (or from the distance between two positions).
 * - **Forward acceleration** is the change of speed between two positions, about a second apart.
 *   Harsh braking and acceleration last longer than that, so a second is fine enough. A change
 *   no car can make (a GPS glitch) counts as none.
 * - **Sideways acceleration** in a corner is `speed × turn rate`. The turn rate comes from the
 *   gyroscope's rotation around the vertical (which way is down is known from gravity), or from
 *   the change of GPS direction when the phone has no gyroscope.
 * - **A hard knock** (a possible crash) is the biggest acceleration the accelerometer saw since
 *   the last position. Only a knock while moving counts; a phone dropped in a parked car does not.
 * - **No ignition**: a phone cannot tell, so trips start and end from movement alone.
 */
class PhoneSampleBuilder(
    /** Without a position for this long, the GPS counts as lost. */
    private val lostAfterMs: Long = LOST_AFTER_MS,
) {
    private var last: LocationFix? = null
    private var lastSpeedMps = 0.0
    private var lastSentMs = 0L
    private var turnRateSum = 0.0
    private var turnRateCount = 0
    private var knockPeakMps2 = 0.0

    /**
     * The gyroscope's rotation around the vertical, in radians per second; positive is a turn
     * to the left (counter-clockwise seen from above).
     */
    fun onTurnRate(radPerSecond: Double) {
        turnRateSum += radPerSecond
        turnRateCount++
    }

    /** The size of one accelerometer reading without gravity, in m/s². Only the biggest is kept. */
    fun onAcceleration(mps2: Double) {
        knockPeakMps2 = max(knockPeakMps2, mps2)
    }

    /** A new GPS position; returns the sample it makes. */
    fun onFix(fix: LocationFix): TelemetryPoint {
        val previous = last
        val dtS = previous?.let { (fix.timeMs - it.timeMs) / MS_PER_S }
        val usable = dtS != null && dtS in MIN_STEP_S..MAX_STEP_S
        val speed = speedOf(fix, previous, dtS)
        // a change no car can make is a GPS glitch (a jump in the reported speed), not driving
        val forward = if (usable) ((speed - lastSpeedMps) / dtS!!).takeIf { abs(it) <= MAX_CAR_MPS2 } ?: 0.0 else 0.0
        val turnRate = turnRateOf(fix, previous, dtS, speed)
        val knock = knockPeakMps2.takeIf { it >= KNOCK_MPS2 && max(speed, lastSpeedMps) >= KNOCK_MIN_SPEED_MPS }

        last = fix
        lastSpeedMps = speed
        lastSentMs = fix.timeMs
        turnRateSum = 0.0
        turnRateCount = 0
        knockPeakMps2 = 0.0

        return TelemetryPoint(
            timestampMs = fix.timeMs,
            latitude = fix.latitude,
            longitude = fix.longitude,
            speedMps = speed,
            headingDeg = fix.bearingDeg ?: previous?.let { headingBetween(it, fix, speed) } ?: 0.0,
            // a knock is reported as a sudden stop, which is what a crash looks like to a tracker
            accelerationMps2 = knock?.let { -it } ?: forward,
            lateralAccelerationMps2 = speed * turnRate,
            ignitionOn = null,
            gnss = qualityOf(fix.accuracyM),
        )
    }

    /**
     * Called every second or so. When the GPS has been silent too long, returns a sample at the
     * last known position marked as lost, so the trip can still end; otherwise null.
     */
    fun onSilence(nowMs: Long): TelemetryPoint? {
        val fix = last ?: return null
        if (nowMs - fix.timeMs < lostAfterMs || nowMs - lastSentMs < SILENT_STEP_MS) return null
        lastSentMs = nowMs
        lastSpeedMps = 0.0
        // without a position the speed is unknown; 0 lets a trip end when the phone is left indoors
        return TelemetryPoint(nowMs, fix.latitude, fix.longitude, speedMps = 0.0, gnss = GnssQuality.Lost)
    }

    private fun speedOf(fix: LocationFix, previous: LocationFix?, dtS: Double?): Double {
        fix.speedMps?.let { return it.coerceAtLeast(0.0) }
        if (previous == null || dtS == null || dtS !in MIN_STEP_S..MAX_STEP_S) return 0.0
        val metres = GeoMath.distanceM(previous.position(), fix.position())
        // a move smaller than the position's own error is noise, not driving
        val noise = max(fix.accuracyM ?: 0.0, previous.accuracyM ?: 0.0)
        return if (metres <= noise) 0.0 else metres / dtS
    }

    private fun turnRateOf(fix: LocationFix, previous: LocationFix?, dtS: Double?, speed: Double): Double {
        if (turnRateCount > 0) return turnRateSum / turnRateCount
        // no gyroscope: the change of direction between two positions (only meaningful when moving)
        val before = previous?.bearingDeg
        val now = fix.bearingDeg
        val moving = speed >= TURN_MIN_SPEED_MPS && dtS != null && dtS in MIN_STEP_S..MAX_STEP_S
        if (before == null || now == null || !moving) return 0.0
        var change = now - before
        if (change > HALF_TURN) change -= FULL_TURN
        if (change < -HALF_TURN) change += FULL_TURN
        // a direction grows clockwise (to the right); a left turn is positive here
        return -Math.toRadians(change) / dtS
    }

    private fun headingBetween(from: LocationFix, to: LocationFix, speed: Double): Double? =
        if (speed < TURN_MIN_SPEED_MPS || abs(to.latitude - from.latitude) + abs(to.longitude - from.longitude) == 0.0) {
            null
        } else {
            GeoMath.bearingDeg(from.position(), to.position())
        }

    private fun qualityOf(accuracyM: Double?): GnssQuality = when {
        accuracyM == null || accuracyM <= GOOD_ACCURACY_M -> GnssQuality.Good
        else -> GnssQuality.Weak
    }

    private fun LocationFix.position() = LatLon(latitude, longitude)

    companion object {
        /** A sample is lost after this long without a position. */
        const val LOST_AFTER_MS = 5_000L

        /** About 2 g: harder than any braking, so most likely a knock or a crash. */
        const val KNOCK_MPS2 = 20.0

        /** 15 km/h. */
        const val KNOCK_MIN_SPEED_MPS = 15 / 3.6

        /** About 1.1 g: more than a car's emergency braking on dry asphalt (about 1 g). */
        const val MAX_CAR_MPS2 = 11.0

        /** Positions closer than this are trusted fully. */
        const val GOOD_ACCURACY_M = 20.0

        private const val SILENT_STEP_MS = 1_000L
        private const val MIN_STEP_S = 0.2
        private const val MAX_STEP_S = 5.0
        private const val TURN_MIN_SPEED_MPS = 2.0
        private const val MS_PER_S = 1_000.0
        private const val FULL_TURN = 360.0
        private const val HALF_TURN = 180.0
    }
}
