package phoneros2.sensors

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

class ClockOffsetTest {
    private val ms = 1_000_000L
    private val second = 1_000 * ms
    private val trueOffset = 1_700_000_000_000_000_000

    @Test
    fun `measures the offset far better than the millisecond clock it reads`() {
        var elapsed = 5 * second + 123_456
        val measured = measureWallOffset(
            elapsedNanos = { elapsed.also { elapsed += 10_000 } },
            wallMillis = { (elapsed + trueOffset) / ms })
        assertTrue(abs(measured - trueOffset) < 30_000, "誤差 ${measured - trueOffset}ns")
    }

    @Test
    fun `the first measurement is used as is`() {
        val clock = ClockOffset()
        clock.update(10 * second, trueOffset)
        assertEquals(trueOffset + 10 * second, clock.toWallNanos(10 * second))
        // センサの時刻は、測った時点より少し前のこともある
        assertEquals(trueOffset + 9 * second, clock.toWallNanos(9 * second))
    }

    @Test
    fun `a small correction is spread out so that stamps never go back`() {
        val clock = ClockOffset()
        clock.update(0, trueOffset)
        clock.update(10 * second, trueOffset - 20 * ms)
        var previous = clock.toWallNanos(10 * second)
        assertEquals(trueOffset + 10 * second, previous) // 直した瞬間に飛ばない
        for (t in 10 * second..15 * second step 5 * ms) {
            val now = clock.toWallNanos(t)
            assertTrue(now >= previous, "時刻が戻った")
            previous = now
        }
        assertEquals(trueOffset - 20 * ms + 15 * second, previous)
    }

    @Test
    fun `a new measurement in the middle of a correction continues from there`() {
        val clock = ClockOffset()
        clock.update(0, trueOffset)
        clock.update(10 * second, trueOffset + 20 * ms)
        val before = clock.toWallNanos(11 * second)
        clock.update(11 * second, trueOffset + 20 * ms)
        assertEquals(before, clock.toWallNanos(11 * second))
        assertEquals(trueOffset + 20 * ms + 20 * second, clock.toWallNanos(20 * second))
    }

    @Test
    fun `a clock change is followed at once`() {
        val clock = ClockOffset()
        clock.update(0, trueOffset)
        clock.update(10 * second, trueOffset + 3600 * second)
        assertEquals(trueOffset + 3610 * second, clock.toWallNanos(10 * second))
    }
}
