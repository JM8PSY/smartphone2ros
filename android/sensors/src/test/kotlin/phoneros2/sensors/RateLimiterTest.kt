package phoneros2.sensors

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class RateLimiterTest {
    private fun assertEquals(expected: Int, actual: Int, tolerance: Int) = assertEquals(expected.toDouble(), actual.toDouble(), tolerance.toDouble())

    private fun passed(sourceHz: Double, targetHz: Double, seconds: Int = 10): Int {
        val limiter = RateLimiter(targetHz)
        return (0 until (sourceHz * seconds).toInt()).count { limiter.accept((it * 1e9 / sourceHz).toLong()) }
    }

    @Test
    fun `thins out a sensor that another user made faster`() {
        assertEquals(500, passed(sourceHz = 100.0, targetHz = 50.0))
        assertEquals(2000, passed(sourceHz = 400.0, targetHz = 200.0))
    }

    @Test
    fun `leaves a sensor alone when its own steps are only a little faster`() {
        // 200Hzを頼むと208Hzになる部品がある。間引くと間隔が乱れて、かえって使いにくい
        assertEquals(2080, passed(sourceHz = 208.0, targetHz = 200.0))
        assertEquals(500, passed(sourceHz = 50.0, targetHz = 200.0))
    }

    @Test
    fun `reaches the target on average when the source is not a multiple of it`() {
        // カメラは15Hzや30Hzの刻みでしか動かない
        assertEquals(100, passed(sourceHz = 15.0, targetHz = 10.0))
        assertEquals(200, passed(sourceHz = 30.0, targetHz = 20.0))
        assertEquals(2000, passed(sourceHz = 266.0, targetHz = 200.0), 2)
    }

    @Test
    fun `reaches the target when the source is a little more than the close-enough margin`() {
        // Pixel 7aのLSM6DSVは、200Hzを頼むと約237Hzで届く。以前は3つに1つしか捨てず、158Hzになった
        assertEquals(2000, passed(sourceHz = 237.0, targetHz = 200.0), 2)
        assertEquals(2000, passed(sourceHz = 240.0, targetHz = 200.0), 2)
        assertEquals(2000, passed(sourceHz = 480.0, targetHz = 200.0), 2)
    }

    @Test
    fun `thins out at once when the source speeds up after running a little fast`() {
        // 208Hzを素通ししている間に予定が先へ進みすぎると、速くなった後で長く捨て続けてしまう
        val limiter = RateLimiter(200.0)
        val slow = (0 until 208 * 60).map { it * 1e9 / 208 }
        val start = slow.last() + 1e9 / 208
        val fast = (0 until 480 * 2).map { start + it * 1e9 / 480 }
        slow.forEach { limiter.accept(it.toLong()) }
        val accepted = fast.filter { limiter.accept(it.toLong()) }
        assertEquals(400, accepted.size, 2)
        val longestGapMs = accepted.zipWithNext { a, b -> (b - a) / 1e6 }.max()
        assert(longestGapMs < 10) { "間隔が${longestGapMs}msあいた" }
    }

    @Test
    fun `does not burst after the source has been silent`() {
        val limiter = RateLimiter(10.0)
        val times = listOf(0L) + (0 until 30).map { 5_000_000_000 + it * 33_333_333L }
        assertEquals(1 + 10, times.count(limiter::accept))
    }

    @Test
    fun `jitter does not drop samples`() {
        val limiter = RateLimiter(100.0)
        val times = (0 until 1000).map { it * 10_000_000L + (if (it % 2 == 0) 0 else 1_000_000) }
        assertEquals(1000, times.count(limiter::accept))
    }
}
