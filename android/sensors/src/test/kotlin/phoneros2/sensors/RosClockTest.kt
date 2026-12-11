package phoneros2.sensors

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import phoneros2.ros.ClockMeasurement

class RosClockTest {
    private val second = 1_000_000_000L
    private val ms = 1_000_000L

    // 端末の時計は、ルータより3年遅れている（実機で見つけた状態）
    private val phoneOffset = 1_694_000_000L * second
    private val routerOffset = phoneOffset + 102_823_291L * ms

    @Test
    fun `uses the phone clock until the router has been measured`() {
        val clock = RosClock(followRouter = true)
        clock.onPhoneClock(0, phoneOffset)
        assertEquals(10 * second + phoneOffset, clock.toWallNanos(10 * second))
        assertEquals("phone", clock.status(10 * second).source)
    }

    @Test
    fun `switches to the router clock at once and keeps it when the phone clock is read again`() {
        val clock = RosClock(followRouter = true)
        clock.onPhoneClock(0, phoneOffset)
        clock.onRouterClock(1 * second, ClockMeasurement(routerOffset, 3 * ms))
        assertEquals(2 * second + routerOffset, clock.toWallNanos(2 * second))
        clock.onPhoneClock(10 * second, phoneOffset) // 10秒ごとに測り直しても、端末の時計には戻らない
        assertEquals(20 * second + routerOffset, clock.toWallNanos(20 * second))

        val status = clock.status(21 * second)
        assertEquals("router", status.source)
        assertEquals(-102_823_291L * ms, status.phoneAheadNanos)
        assertEquals(3 * ms, status.roundTripNanos)
        assertEquals(20 * second, status.routerAgeNanos)
    }

    @Test
    fun `small changes of the router clock are slewed, so stamps never go backward`() {
        val clock = RosClock(followRouter = true)
        clock.onPhoneClock(0, phoneOffset)
        clock.onRouterClock(0, ClockMeasurement(routerOffset, 1 * ms))
        val before = clock.toWallNanos(10 * second)
        clock.onRouterClock(10 * second, ClockMeasurement(routerOffset - 20 * ms, 1 * ms)) // 20ミリ秒戻す
        val after = clock.toWallNanos(10 * second + 1 * ms)
        assert(after > before) { "時刻が逆戻りした: $before -> $after" }
        assertEquals(12 * second + routerOffset - 20 * ms, clock.toWallNanos(12 * second))
    }

    @Test
    fun `the first router measurement is applied at once even when it is close to the phone clock`() {
        // 端末がNTPで合わせていても、PCと80msずれていることはある。8秒かけて寄せるのでは、最初のメッセージがずれる
        val clock = RosClock(followRouter = true)
        clock.onPhoneClock(0, phoneOffset)
        clock.onConnecting()
        clock.onRouterClock(1 * second, ClockMeasurement(phoneOffset + 80 * ms, 1 * ms, whileConnecting = true))
        assertEquals(1 * second + phoneOffset + 80 * ms, clock.toWallNanos(1 * second))
    }

    @Test
    fun `once stamps went out on the phone clock, a small first router measurement is slewed, so they do not go backward`() {
        // 最初の測定に失敗して、端末の時計で出し始めた後に、ルータの時計が測れたとき
        val clock = RosClock(followRouter = true)
        clock.onPhoneClock(0, phoneOffset)
        val before = clock.toWallNanos(1 * second)
        clock.onRouterClock(1 * second, ClockMeasurement(phoneOffset - 80 * ms, 1 * ms))
        assert(clock.toWallNanos(1 * second + 1 * ms) > before)
        assertEquals(2 * second + phoneOffset - 10 * ms, clock.toWallNanos(2 * second))
        // 100msを超えるずれは、すぐに合わせる（3年ずれた時計を、何日もかけて寄せるわけにはいかない）
        val far = RosClock(followRouter = true)
        far.onPhoneClock(0, phoneOffset)
        far.onRouterClock(1 * second, ClockMeasurement(routerOffset, 1 * ms))
        assertEquals(2 * second + routerOffset, far.toWallNanos(2 * second))
    }

    @Test
    fun `a measurement while reconnecting is slewed when the first connection already sent data on the phone clock`() {
        val clock = RosClock(followRouter = true)
        clock.onPhoneClock(0, phoneOffset)
        clock.onConnecting() // 1回目は、ルータの時計を測れなかった
        val before = clock.toWallNanos(10 * second)
        clock.onConnecting()
        clock.onRouterClock(10 * second, ClockMeasurement(phoneOffset - 80 * ms, 1 * ms, whileConnecting = true))
        assert(clock.toWallNanos(10 * second + 1 * ms) > before)
        assertEquals(11 * second + phoneOffset - 10 * ms, clock.toWallNanos(11 * second))
    }

    @Test
    fun `later router changes below a second are slewed, so one bad round cannot make stamps jump`() {
        val clock = RosClock(followRouter = true)
        clock.onPhoneClock(0, phoneOffset)
        clock.onRouterClock(0, ClockMeasurement(routerOffset, 1 * ms))
        clock.onRouterClock(10 * second, ClockMeasurement(routerOffset + 150 * ms, 1 * ms))
        assertEquals(11 * second + routerOffset + 10 * ms, clock.toWallNanos(11 * second))
        clock.onRouterClock(20 * second, ClockMeasurement(routerOffset + 3 * second, 1 * ms)) // PCの時計が大きく変えられた
        assertEquals(20 * second + routerOffset + 3 * second, clock.toWallNanos(20 * second))
    }

    @Test
    fun `can be told to keep the phone clock and still reports how far off it is`() {
        val clock = RosClock(followRouter = false)
        clock.onPhoneClock(0, phoneOffset)
        clock.onRouterClock(1 * second, ClockMeasurement(routerOffset, 3 * ms))
        assertEquals(2 * second + phoneOffset, clock.toWallNanos(2 * second))
        val status = clock.status(2 * second)
        assertEquals("phone", status.source)
        assertEquals(-102_823_291L * ms, status.phoneAheadNanos)
    }

    @Test
    fun `reports nothing about the router before it has been measured`() {
        val clock = RosClock(followRouter = true)
        clock.onPhoneClock(0, phoneOffset)
        val status = clock.status(0)
        assertNull(status.phoneAheadNanos)
        assertNull(status.roundTripNanos)
        assertNull(status.routerAgeNanos)
    }
}
