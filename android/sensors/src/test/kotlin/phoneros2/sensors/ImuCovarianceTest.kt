package phoneros2.sensors

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Test

class ImuCovarianceTest {
    private fun diagonal(roll: Double, pitch: Double, yaw: Double) =
        doubleArrayOf(roll, 0.0, 0.0, 0.0, pitch, 0.0, 0.0, 0.0, yaw)

    @Test
    fun `an uncertain heading widens only the yaw variance`() {
        // 磁気が乱れていると、端末は方位の精度を±90度（1.57rad）と出す
        assertArrayEquals(diagonal(0.01, 0.01, 1.57 * 1.57), orientationCovariance(0.01, 1.57), 1e-12)
    }

    @Test
    fun `the configured variance stays when the heading is better or unknown`() {
        assertArrayEquals(diagonal(0.01, 0.01, 0.01), orientationCovariance(0.01, 0.05), 1e-12)
        assertArrayEquals(diagonal(0.01, 0.01, 0.01), orientationCovariance(0.01, null), 1e-12)
        assertArrayEquals(diagonal(0.01, 0.01, 0.01), orientationCovariance(0.01, -1.0), 1e-12) // -1はわからない印
        assertArrayEquals(diagonal(0.01, 0.01, 0.01), orientationCovariance(0.01, Double.NaN), 1e-12)
    }
}
