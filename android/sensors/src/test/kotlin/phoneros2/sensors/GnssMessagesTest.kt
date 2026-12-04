package phoneros2.sensors

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import phoneros2.cdr.Header
import phoneros2.cdr.Time

class GnssMessagesTest {
    private val header = Header(Time(0, 0), "gnss")
    private val reading = GnssReading(
        latitude = 35.0, longitude = 139.0, altitude = 50.0,
        horizontalAccuracy = 3.0, verticalAccuracy = 4.0,
        speed = 2.0, bearingDegrees = 90.0, speedAccuracy = 0.5)

    @Test
    fun `covariance comes from the 68 percent accuracies`() {
        val fix = reading.toNavSatFix(header, service = 9)
        // 水平は2次元の68%半径なので、1軸の標準偏差は 半径 / 1.51
        assertEquals((3.0 / 1.5096).let { it * it }, fix.positionCovariance[0], 1e-3)
        assertEquals(fix.positionCovariance[0], fix.positionCovariance[4])
        assertEquals(16.0, fix.positionCovariance[8], 1e-9)
        assertEquals(1, fix.positionCovarianceType) // APPROXIMATED
        assertEquals(listOf(0, 9), listOf(fix.status, fix.service))
        assertEquals(listOf(35.0, 139.0, 50.0), listOf(fix.latitude, fix.longitude, fix.altitude))
    }

    @Test
    fun `unknown accuracy and altitude are not made up`() {
        val fix = reading.copy(horizontalAccuracy = null, altitude = null).toNavSatFix(header, 1)
        assertEquals(0, fix.positionCovarianceType) // UNKNOWN
        assertEquals(0.0, fix.positionCovariance.sum())
        assertEquals(Double.NaN, fix.altitude)
    }

    @Test
    fun `velocity is east north up`() {
        val east = reading.toTwist(header)!!.twist
        assertEquals(2.0, east.linear.x, 1e-9)
        assertEquals(0.0, east.linear.y, 1e-9)
        val north = reading.copy(bearingDegrees = 0.0).toTwist(header)!!.twist
        assertEquals(0.0, north.linear.x, 1e-9)
        assertEquals(2.0, north.linear.y, 1e-9)
        assertEquals(0.25, east.covariance[0], 1e-9)
        assertEquals(0.25, east.covariance[7], 1e-9)
    }

    @Test
    fun `a stationary phone has no bearing but still a velocity`() {
        val twist = reading.copy(speed = 0.0, bearingDegrees = null).toTwist(header)!!.twist
        assertEquals(0.0, twist.linear.x)
        assertNull(reading.copy(bearingDegrees = null).toTwist(header)) // 動いているのに向きが不明
        assertNull(reading.copy(speed = null).toTwist(header))
    }

    @Test
    fun `a nonsensical measurement time is replaced by now`() {
        // 起動からの時刻のつもりで、まったく違う基準の値を返す機種がある
        val now = 5_000_000_000_000L
        assertEquals(now - 300_000_000, plausibleElapsed(now - 300_000_000, now))
        assertEquals(now, plausibleElapsed(1_700_000_000_000_000_000, now))
        assertEquals(now, plausibleElapsed(12, now))
        assertEquals(now, plausibleElapsed(null, now))
    }
}
