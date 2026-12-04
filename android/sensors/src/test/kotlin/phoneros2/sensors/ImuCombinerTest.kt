package phoneros2.sensors

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import phoneros2.cdr.Quaternion

class ImuCombinerTest {
    private val ms = 1_000_000L
    private val samples = mutableListOf<ImuSample>()
    private val combiner = ImuCombiner { samples += it }

    @Test
    fun `acceleration is interpolated to the time of the gyro`() {
        combiner.onAccel(0, 0.0, 10.0, 20.0)
        combiner.onGyro(2 * ms, 1.0, 2.0, 3.0)
        assertEquals(0, samples.size) // 後ろ側の加速度がまだ来ていない
        combiner.onAccel(8 * ms, 8.0, 18.0, 12.0)
        val sample = samples.single()
        assertEquals(2 * ms, sample.timeNanos)
        assertEquals(listOf(1.0, 2.0, 3.0), sample.gyro.toList())
        assertEquals(listOf(2.0, 12.0, 18.0), sample.accel.toList())
    }

    @Test
    fun `every gyro sample gives exactly one output in order`() {
        combiner.onAccel(0, 0.0, 0.0, 0.0)
        for (i in 1..10) {
            combiner.onGyro(i * 5 * ms, i.toDouble(), 0.0, 0.0)
            if (i % 2 == 0) combiner.onAccel(i * 5 * ms, 0.0, 0.0, 9.8) // 加速度は半分の頻度
        }
        assertEquals((1..10).map { it * 5 * ms }, samples.map { it.timeNanos })
    }

    @Test
    fun `gyro samples from before the first acceleration are skipped`() {
        combiner.onGyro(1 * ms, 1.0, 0.0, 0.0)
        combiner.onAccel(2 * ms, 0.0, 0.0, 9.8)
        combiner.onAccel(7 * ms, 0.0, 0.0, 9.8)
        assertEquals(0, samples.size)
    }

    @Test
    fun `waiting samples are bounded when the accelerometer stops`() {
        combiner.onAccel(0, 0.0, 0.0, 9.8)
        for (i in 1L..1000) combiner.onGyro(i * 5 * ms, 0.0, 0.0, 0.0)
        combiner.onAccel(5000 * ms, 0.0, 0.0, 9.8)
        assertEquals(ImuCombiner.MAX_PENDING, samples.size)
        assertEquals(5000 * ms, samples.last().timeNanos)
    }

    @Test
    fun `orientation is the nearest rotation sample and missing when it is old`() {
        val a = Quaternion(0.0, 0.0, 0.0, 1.0)
        val b = Quaternion(0.0, 0.0, 1.0, 0.0)
        combiner.onAccel(0, 0.0, 0.0, 9.8)
        combiner.onRotation(0, a)
        combiner.onRotation(10 * ms, b)
        combiner.onGyro(4 * ms, 0.0, 0.0, 0.0)
        combiner.onGyro(6 * ms, 0.0, 0.0, 0.0)
        combiner.onGyro(300 * ms, 0.0, 0.0, 0.0)
        combiner.onAccel(300 * ms, 0.0, 0.0, 9.8)
        assertEquals(listOf(a, b), samples.take(2).map { it.orientation })
        assertNull(samples[2].orientation)
    }
}
