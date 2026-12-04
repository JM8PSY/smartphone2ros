package phoneros2.sensors

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class RateLimiterTest {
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
    fun `jitter does not drop samples`() {
        val limiter = RateLimiter(100.0)
        val times = (0 until 1000).map { it * 10_000_000L + (if (it % 2 == 0) 0 else 1_000_000) }
        assertEquals(1000, times.count(limiter::accept))
    }
}
