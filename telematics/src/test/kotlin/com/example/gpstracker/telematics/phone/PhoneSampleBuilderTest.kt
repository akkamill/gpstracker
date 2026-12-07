package com.example.gpstracker.telematics.phone

import com.example.gpstracker.model.telemetry.GnssQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneSampleBuilderTest {
    private val builder = PhoneSampleBuilder()

    /** About 1 metre north in degrees of latitude. */
    private val metreNorth = 1 / 111_195.0

    private fun fix(
        seconds: Double,
        metresNorth: Double = 0.0,
        speed: Double? = null,
        bearing: Double? = null,
        accuracy: Double? = 5.0,
    ) = LocationFix((seconds * 1000).toLong(), 54.9 + metresNorth * metreNorth, 23.9, speed, bearing, accuracy)

    @Test
    fun `uses the GPS speed when the phone gives one`() {
        val point = builder.onFix(fix(0.0, speed = 13.9))
        assertEquals(13.9, point.speedMps, 1e-9)
        assertEquals(50.0, point.speedKmh, 0.1)
        assertNull(point.ignitionOn)
    }

    @Test
    fun `without a GPS speed the speed comes from the distance between positions`() {
        builder.onFix(fix(0.0, metresNorth = 0.0))
        val point = builder.onFix(fix(1.0, metresNorth = 15.0))
        assertEquals(15.0, point.speedMps, 0.1)
        assertEquals(0.0, point.headingDeg, 0.5) // going north
    }

    @Test
    fun `a jump smaller than the position error is not movement`() {
        builder.onFix(fix(0.0, accuracy = 12.0))
        val point = builder.onFix(fix(1.0, metresNorth = 8.0, accuracy = 12.0))
        assertEquals(0.0, point.speedMps, 1e-9)
    }

    @Test
    fun `forward acceleration is the change of speed per second`() {
        builder.onFix(fix(0.0, speed = 15.0))
        val braking = builder.onFix(fix(1.0, speed = 10.0))
        assertEquals(-5.0, braking.accelerationMps2, 1e-9)
        val speedingUp = builder.onFix(fix(2.0, speed = 13.0))
        assertEquals(3.0, speedingUp.accelerationMps2, 1e-9)
    }

    @Test
    fun `a speed jump no car can make is a GPS glitch, not harsh braking`() {
        builder.onFix(fix(0.0, speed = 13.9))
        val glitch = builder.onFix(fix(1.0, speed = 0.0)) // 50 → 0 km/h in one second
        assertEquals(0.0, glitch.accelerationMps2, 1e-9)

        // real emergency braking (about 1 g) still counts
        builder.onFix(fix(2.0, speed = 20.0))
        val hard = builder.onFix(fix(3.0, speed = 10.5))
        assertEquals(-9.5, hard.accelerationMps2, 1e-9)
    }

    @Test
    fun `a long gap between positions gives no acceleration`() {
        builder.onFix(fix(0.0, speed = 15.0))
        val point = builder.onFix(fix(30.0, speed = 0.0))
        assertEquals(0.0, point.accelerationMps2, 1e-9)
    }

    @Test
    fun `sideways acceleration is speed times the gyroscope turn rate`() {
        builder.onFix(fix(0.0, speed = 10.0))
        builder.onTurnRate(0.4)
        builder.onTurnRate(0.6)
        val left = builder.onFix(fix(1.0, speed = 10.0))
        assertEquals(5.0, left.lateralAccelerationMps2, 1e-9) // 10 m/s × 0.5 rad/s, to the left

        builder.onTurnRate(-0.3)
        val right = builder.onFix(fix(2.0, speed = 10.0))
        assertEquals(-3.0, right.lateralAccelerationMps2, 1e-9)
    }

    @Test
    fun `without a gyroscope the turn rate comes from the GPS direction`() {
        builder.onFix(fix(0.0, speed = 10.0, bearing = 350.0))
        // 350° to 10° is 20° to the right, across north
        val point = builder.onFix(fix(1.0, speed = 10.0, bearing = 10.0))
        assertEquals(-10.0 * Math.toRadians(20.0), point.lateralAccelerationMps2, 1e-9)
    }

    @Test
    fun `a hard knock while moving looks like a sudden stop`() {
        builder.onFix(fix(0.0, speed = 14.0))
        builder.onAcceleration(5.0)
        builder.onAcceleration(31.0)
        builder.onAcceleration(12.0)
        val point = builder.onFix(fix(1.0, speed = 14.0))
        assertEquals(-31.0, point.accelerationMps2, 1e-9)

        // it is reported once; the next sample is back to normal
        val next = builder.onFix(fix(2.0, speed = 14.0))
        assertEquals(0.0, next.accelerationMps2, 1e-9)
    }

    @Test
    fun `a knock in a parked car is ignored`() {
        builder.onFix(fix(0.0, speed = 0.0))
        builder.onAcceleration(40.0) // the phone fell on the floor
        val point = builder.onFix(fix(1.0, speed = 0.0))
        assertEquals(0.0, point.accelerationMps2, 1e-9)
    }

    @Test
    fun `position quality follows the GPS accuracy`() {
        assertEquals(GnssQuality.Good, builder.onFix(fix(0.0, accuracy = 8.0)).gnss)
        assertEquals(GnssQuality.Weak, builder.onFix(fix(1.0, accuracy = 60.0)).gnss)
        assertEquals(GnssQuality.Good, builder.onFix(fix(2.0, accuracy = null)).gnss)
    }

    @Test
    fun `a silent GPS gives lost samples at the last position, once a second`() {
        assertNull(builder.onSilence(1_000)) // nothing known yet
        builder.onFix(fix(0.0, metresNorth = 100.0, speed = 12.0))
        assertNull(builder.onSilence(3_000)) // not long enough

        val lost = builder.onSilence(6_000)!!
        assertEquals(GnssQuality.Lost, lost.gnss)
        assertEquals(0.0, lost.speedMps, 1e-9)
        assertEquals(54.9 + 100 * metreNorth, lost.latitude, 1e-9)
        assertNull(builder.onSilence(6_500))
        assertTrue(builder.onSilence(7_000) != null)

        // the first position after the silence makes no acceleration out of the "0" speed while lost
        val back = builder.onFix(fix(8.0, speed = 12.0))
        assertEquals(GnssQuality.Good, back.gnss)
        assertEquals(0.0, back.accelerationMps2, 1e-9)
    }
}
