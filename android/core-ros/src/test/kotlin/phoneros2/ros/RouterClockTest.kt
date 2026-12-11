package phoneros2.ros

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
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
        val nanos = 1_797_008_628_795_091_196L
        assertEquals(nanos.toDouble(), ntp64ToUnixNanos(unixNanosToNtp64(nanos)).toDouble(), 4.0)
    }

    @Test
    fun `tells a physical stamp from one the router made up while its clock was pulled ahead`() {
        // 本物のrmw_zenohdで、普段の時刻は下位4ビットが0、未来の時刻を受け取った後は1ずつ増える数になった
        assertTrue(isPhysicalStamp(7718093291304720576 and 0xFL.inv()))
        assertFalse(isPhysicalStamp((7718093291304720576 and 0xFL.inv()) + 1))
    }

    /**
     * 端末の時刻（elapsed）を進めるのは、このテストだけ。ルータは[routerAhead]だけ進んだ時計を持つ。
     * [logical]がtrueを返した印には、[pull]だけ先に引っ張られた時計の時刻（下位ビットが0でない）を付ける。
     * 最初の[failedOpens]回は、開けない。開いた往復は、[answersPerOpen]個まで答える。
     */
    private class FakeRouter(
        private val routerAhead: Long, private val delays: Iterator<Pair<Long, Long>>,
        private val logical: (Long) -> Boolean = { false }, private val pull: Long = 250_000_000L,
        private val failedOpens: Int = 0, private val answersPerOpen: Int = Int.MAX_VALUE,
    ) {
        var now = 1_000_000_000L
        private val executor = Executors.newSingleThreadScheduledExecutor()
        @Volatile var opened = 0
        @Volatile var sent = 0

        fun transport(): RosTransport = object : FakeTransportBase() {
            override fun openClockProbe(onRouterTime: (Long, Long) -> Unit): ClockProbe {
                if (++opened <= failedOpens) error("2本目のセッションを開けない")
                return object : ClockProbe {
                    private var answered = 0

                    override fun send(id: Long) {
                        // 行きと帰りの遅れ（ナノ秒）。時刻はテストが進める
                        val (up, down) = delays.next()
                        synchronized(this@FakeRouter) { now += up }
                        val stamp = if (logical(id)) (unixNanosToNtp64(now + routerAhead + pull) and 0xFL.inv()) + 3
                            else unixNanosToNtp64(now + routerAhead) and 0xFL.inv()
                        synchronized(this@FakeRouter) { now += down }
                        sent++
                        if (answered++ < answersPerOpen) executor.execute { onRouterTime(id, stamp) }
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
        // 端末の時刻に足せばルータの時刻になる差（NTP64は約0.23ナノ秒刻みで、下位4ビットを使わない）
        assertEquals(ahead.toDouble(), measured[0].offsetNanos.toDouble(), 8.0)
    }

    @Test
    fun `measures again at once when the router clock was pulled ahead by another machine`() {
        val ms = 1_000_000L
        // 1回目の4つのうち2つが、250ms先に引っ張られた時計の時刻。その回を捨てて、すぐに測り直す
        val router = FakeRouter(0, generateSequence { 1 * ms to 1 * ms }.iterator(), logical = { it <= 2 })
        val measured = CopyOnWriteArrayList<ClockMeasurement>()
        RouterClockSync(router.transport(), { router.now }, { measured += it }, fastTiming).close()
        router.close()
        assertEquals(1, measured.size)
        assertEquals(8, router.sent)
        assertEquals(0.0, measured[0].offsetNanos.toDouble(), 8.0)
    }

    @Test
    fun `follows a router clock that stays pulled a little ahead, as by a PC whose clock runs fast`() {
        val ms = 1_000_000L
        // ずっと半分が引っ張られている。3回続けて捨てたら、それがこのルータの時計だとして使う
        val router = FakeRouter(0, generateSequence { 1 * ms to 1 * ms }.iterator(), logical = { it % 2 == 0L }, pull = 2 * ms)
        val measured = CopyOnWriteArrayList<ClockMeasurement>()
        RouterClockSync(router.transport(), { router.now }, { measured += it }, fastTiming).close()
        router.close()
        assertEquals(1, measured.size)
        assertEquals(16, router.sent)
    }

    private fun runUntil(router: FakeRouter, count: Int, timing: RouterClockSync.Timing): List<Pair<ClockMeasurement, Int>> {
        val measured = CopyOnWriteArrayList<Pair<ClockMeasurement, Int>>() // 測った値と、それまでに送った印の数
        val sync = RouterClockSync(router.transport(), { router.now }, { measured += it to router.sent }, timing)
        val deadline = System.nanoTime() + 5_000_000_000L
        while (measured.size < count && System.nanoTime() < deadline) Thread.sleep(5)
        sync.close()
        router.close()
        assert(measured.size >= count) { "${count}回測れていない: $measured" }
        return measured
    }

    private val periodicTiming = RouterClockSync.Timing(probes = 4, gapMs = 0, periodMs = 20, replyTimeoutMs = 200, firstSyncMs = 1_000)

    @Test
    fun `skips a round whose round trips are much longer than usual, as when the uplink is full of images`() {
        val ms = 1_000_000L
        // 1、2回目は往復2ms。3回目は行きだけ300ms詰まる（そのまま使うと150msずれる）。4回目は戻る
        val delays = (List(8) { 1 * ms to 1 * ms } + List(4) { 300 * ms to 1 * ms } + List(400) { 1 * ms to 1 * ms }).iterator()
        val measured = runUntil(FakeRouter(0, delays), 3, periodicTiming)
        measured.forEach { assertEquals(2 * ms, it.first.roundTripNanos) }
        assertEquals(16, measured[2].second)
    }

    @Test
    fun `compares the first periodic round with the round trip measured while connecting`() {
        val ms = 1_000_000L
        // つないだ直後の2回目が、詰まった回線で測られても使わない
        val delays = (List(4) { 1 * ms to 1 * ms } + List(4) { 300 * ms to 1 * ms } + List(400) { 1 * ms to 1 * ms }).iterator()
        val measured = runUntil(FakeRouter(0, delays), 2, periodicTiming)
        assertEquals(listOf(2 * ms, 2 * ms), measured.take(2).map { it.first.roundTripNanos })
        assertEquals(listOf(4, 12), measured.take(2).map { it.second })
    }

    @Test
    fun `does not keep reopening the probe when the router never stamps`() {
        var opened = 0
        val silent = object : FakeTransportBase() {
            override fun openClockProbe(onRouterTime: (Long, Long) -> Unit): ClockProbe {
                opened++
                return object : ClockProbe {
                    override fun send(id: Long) = Unit
                    override fun close() = Unit
                }
            }
        }
        val sync = RouterClockSync(silent, System::nanoTime, {}, RouterClockSync.Timing(
            probes = 2, gapMs = 0, periodMs = 10, replyTimeoutMs = 5, firstSyncMs = 20))
        Thread.sleep(500) // 返事のない回が、何十回も続く
        sync.close()
        assertEquals(1, opened)
    }

    @Test
    fun `opens the probe again when it stops answering`() {
        // 2本目のセッションだけが、つなぎ直せなかったとき
        val router = FakeRouter(0, generateSequence { 1_000_000L to 1_000_000L }.iterator(), answersPerOpen = 4)
        runUntil(router, 2, periodicTiming)
        assertEquals(2, router.opened)
    }

    @Test
    fun `takes longer round trips as the new normal once they last, as after the route changed`() {
        val ms = 1_000_000L
        val delays = (List(8) { 1 * ms to 1 * ms } + List(400) { 300 * ms to 1 * ms }).iterator()
        val measured = runUntil(FakeRouter(0, delays), 4, periodicTiming)
        assertEquals(listOf(2 * ms, 2 * ms, 301 * ms, 301 * ms), measured.take(4).map { it.first.roundTripNanos })
        assertEquals(listOf(true, false, false, false), measured.take(4).map { it.first.whileConnecting })
        assertEquals(listOf(4, 8, 24, 28), measured.take(4).map { it.second }) // 3〜5回目を捨て、6回目から使う
    }

    @Test
    fun `opens the probe again later when it could not be opened`() {
        val router = FakeRouter(0, generateSequence { 1_000_000L to 1_000_000L }.iterator(), failedOpens = 1)
        runUntil(router, 1, periodicTiming)
        assertEquals(2, router.opened)
    }

    @Test
    fun `measures once before returning, so the first messages already carry the router time`() {
        val router = FakeRouter(5_000_000_000L, generateSequence { 1_000_000L to 1_000_000L }.iterator())
        val measured = CopyOnWriteArrayList<ClockMeasurement>()
        val sync = RouterClockSync(router.transport(), { router.now }, { measured += it }, fastTiming)
        assertEquals(1, measured.size)
        assertTrue(measured[0].whileConnecting)
        sync.close()
        router.close()
    }

    @Test
    fun `gives up quietly when the router does not stamp samples`() {
        val measured = CopyOnWriteArrayList<ClockMeasurement>()
        var sent = 0
        val silent = object : FakeTransportBase() {
            override fun openClockProbe(onRouterTime: (Long, Long) -> Unit) = object : ClockProbe {
                override fun send(id: Long) {
                    sent++
                }
                override fun close() = Unit
            }
        }
        val started = System.nanoTime()
        RouterClockSync(silent, System::nanoTime, { measured += it },
            RouterClockSync.Timing(probes = 4, gapMs = 0, periodMs = 3_600_000, replyTimeoutMs = 50, firstSyncMs = 300)).close()
        assertEquals(0, measured.size)
        assert(sent >= 4) { "最初の1回は、期限まで試す: $sent" } // 1回の中では、2つ続けて返事がなければやめる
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
