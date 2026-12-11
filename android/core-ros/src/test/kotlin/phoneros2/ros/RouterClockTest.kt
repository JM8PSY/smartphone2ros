package phoneros2.ros

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class RouterClockTest {
    @Test
    fun `reads the router's NTP64 as nanoseconds since the UNIX epoch`() {
        // 本物のrmw_zenohdが付けた値。上位32ビットがUNIXエポックからの秒（約1秒後に読んだPCのtime.time()は1797008629.87）
        assertEquals(1_797_008_628_795_091_196L, ntp64ToUnixNanos(7718093291304720576))
        assertEquals(0.0, (ntp64ToUnixNanos((5L shl 32) or 0x8000_0000L) - 5_500_000_000L).toDouble(), 1.0)
    }

    /** 端末の時刻（elapsed）を進めるのは、このテストだけ。ルータは[routerAhead]だけ進んだ時計を持つ。 */
    private class FakeRouter(private val routerAhead: Long, private val delays: Iterator<Pair<Long, Long>>) {
        var now = 1_000_000_000L
        private val executor = Executors.newSingleThreadScheduledExecutor()
        var opened = 0

        fun transport(): RosTransport = object : FakeTransportBase() {
            override fun openClockProbe(onRouterTime: (Long, Long) -> Unit): ClockProbe {
                opened++
                return object : ClockProbe {
                    override fun send(id: Long) {
                        // 行きと帰りの遅れ（ナノ秒）。時刻はテストが進める
                        val (up, down) = delays.next()
                        synchronized(this@FakeRouter) { now += up }
                        val routerTime = now + routerAhead
                        synchronized(this@FakeRouter) { now += down }
                        executor.execute { onRouterTime(id, routerTime) }
                    }

                    override fun close() = Unit
                }
            }
        }

        fun close() = executor.shutdownNow()
    }

    private val fastTiming = RouterClockSync.Timing(probes = 4, gapMs = 0, periodMs = 3_600_000, replyTimeoutMs = 200, firstSyncMs = 1_000)

    @Test
    fun `takes the offset from the probe with the shortest round trip`() {
        val ahead = 100_000_000_000_000L // ルータは端末より約27時間進んでいる
        val ms = 1_000_000L
        // 2番目だけ往復が短く、行きと帰りが同じ。ほかは行きが長くて、偏った値になる
        val router = FakeRouter(ahead, listOf(30 * ms to 2 * ms, 1 * ms to 1 * ms, 40 * ms to 5 * ms, 25 * ms to 3 * ms).iterator())
        val measured = CopyOnWriteArrayList<ClockMeasurement>()
        RouterClockSync(router.transport(), { router.now }, { measured += it }, fastTiming).close()
        router.close()

        assertEquals(1, measured.size)
        assertEquals(2 * ms, measured[0].roundTripNanos)
        // 端末の時刻に足せばルータの時刻になる差
        assertEquals(ahead.toDouble(), measured[0].offsetNanos.toDouble(), 0.0)
    }

    @Test
    fun `measures once before returning, so the first messages already carry the router time`() {
        val router = FakeRouter(5_000_000_000L, generateSequence { 1_000_000L to 1_000_000L }.iterator())
        val measured = CopyOnWriteArrayList<ClockMeasurement>()
        val sync = RouterClockSync(router.transport(), { router.now }, { measured += it }, fastTiming)
        assertEquals(1, measured.size)
        sync.close()
        router.close()
    }

    @Test
    fun `gives up quietly when the router does not stamp samples`() {
        val measured = CopyOnWriteArrayList<ClockMeasurement>()
        val silent = object : FakeTransportBase() {
            override fun openClockProbe(onRouterTime: (Long, Long) -> Unit) = object : ClockProbe {
                override fun send(id: Long) = Unit
                override fun close() = Unit
            }
        }
        val started = System.nanoTime()
        RouterClockSync(silent, System::nanoTime, { measured += it },
            RouterClockSync.Timing(probes = 4, gapMs = 0, periodMs = 3_600_000, replyTimeoutMs = 50, firstSyncMs = 300)).close()
        assertEquals(0, measured.size)
        assert(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 2_000)
    }

    @Test
    fun `does nothing on a transport without probes`() {
        val measured = CopyOnWriteArrayList<ClockMeasurement>()
        val plain = object : FakeTransportBase() {}
        RouterClockSync(plain, System::nanoTime, { measured += it }, fastTiming).close()
        assertEquals(0, measured.size)
        assertNull(plain.openClockProbe { _, _ -> })
    }

    /** 時計の往復以外は使わない。 */
    private abstract class FakeTransportBase : RosTransport {
        override val sessionId = "0123456789abcdef0123456789abcdef"
        override val isConnected = true
        override fun declareToken(key: String) = AutoCloseable {}
        override fun declarePublisher(key: String, qos: Qos) = object : TransportPublisher {
            override fun put(payload: ByteArray, attachment: ByteArray) = Unit
            override fun close() = Unit
        }
        override fun declareSubscriber(key: String, onPayload: (ByteArray) -> Unit) = AutoCloseable {}
        override fun close() = Unit
    }
}
