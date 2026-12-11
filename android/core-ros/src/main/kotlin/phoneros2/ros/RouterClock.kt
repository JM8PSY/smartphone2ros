package phoneros2.ros

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * ZenohのNTP64（上位32ビットがUNIXエポックからの秒、下位32ビットが秒の端数）を、UNIXエポックからのナノ秒にする。
 * rmw_zenohdが付ける時刻がこの形であることは、docs/protocol-notes.md の10章で確かめた。
 */
fun ntp64ToUnixNanos(ntp64: Long): Long {
    val seconds = ntp64 ushr 32
    val fraction = ntp64 and 0xFFFF_FFFFL
    return seconds * 1_000_000_000L + ((fraction * 1_000_000_000L) ushr 32)
}

/** 端末の時刻（[RouterClockSync]に渡した時計）に[offsetNanos]を足すと、ルータの時刻になる。 */
data class ClockMeasurement(val offsetNanos: Long, val roundTripNanos: Long)

/** ルータに時刻を付けてもらうための往復。[send]した[id]が、ルータの付けた時刻と一緒に戻ってくる。 */
interface ClockProbe : AutoCloseable {
    fun send(id: Long)
}

/**
 * ルータ（PC）の時計を、NTPと同じ考え方で測る。
 *
 * 端末から送った印にルータが時刻を付け、それが端末に戻るまでの往復の真ん中を、ルータの時刻と比べる。
 * 往復が短いものほど行きと帰りの偏りの影響が小さいので、何回か送って一番短いものを使う。
 * 作るときに一度測り終えてから戻る（その後に宣言したトピックは、初めからルータの時刻で出せる）。
 * 以後は[Timing.periodMs]ごとに測り直し、そのたびに[onMeasured]を呼ぶ。測れなければ何もしない。
 */
class RouterClockSync(
    transport: RosTransport,
    private val elapsedNanos: () -> Long,
    private val onMeasured: (ClockMeasurement) -> Unit,
    private val timing: Timing = Timing(),
) : AutoCloseable {
    class Timing(
        val probes: Int = 8,
        val gapMs: Long = 20,
        val periodMs: Long = 10_000,
        val replyTimeoutMs: Long = 500,
        /** 最初の1回にかける時間の上限。ルータが時刻を付けない設定なら、これだけ待って諦める。 */
        val firstSyncMs: Long = 2_000,
    )

    private class Reply(val id: Long, val routerNanos: Long, val receivedNanos: Long)

    private val replies = LinkedBlockingQueue<Reply>()
    private val probe: ClockProbe? = transport.openClockProbe { id, routerNanos ->
        replies += Reply(id, routerNanos, elapsedNanos())
    }
    private var nextId = 0L
    @Volatile private var closed = false
    private val worker: Thread?

    init {
        worker = probe?.let {
            try {
                measure(timing.firstSyncMs)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            thread(name = "router-clock", isDaemon = true) {
                try {
                    while (!closed) {
                        Thread.sleep(timing.periodMs)
                        measure(timing.periodMs)
                    }
                } catch (_: InterruptedException) {
                    // closeで終わる
                }
            }
        }
    }

    private fun measure(budgetMs: Long) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(budgetMs)
        var best: ClockMeasurement? = null
        var answered = 0
        while (answered < timing.probes && System.nanoTime() < deadline && !closed) {
            val sample = roundTrip(deadline) ?: continue
            answered++
            if (best == null || sample.roundTripNanos < best.roundTripNanos) best = sample
            if (timing.gapMs > 0) Thread.sleep(timing.gapMs)
        }
        best?.let(onMeasured)
    }

    /** 1回往復させる。返事がなければnull。 */
    private fun roundTrip(deadline: Long): ClockMeasurement? {
        val id = ++nextId
        val sentNanos = elapsedNanos()
        try {
            checkNotNull(probe).send(id)
        } catch (_: Exception) {
            Thread.sleep(timing.replyTimeoutMs) // 切れている。すぐに送り直さない
            return null
        }
        val wait = minOf(TimeUnit.MILLISECONDS.toNanos(timing.replyTimeoutMs), deadline - System.nanoTime())
        val until = System.nanoTime() + wait
        while (true) {
            val left = until - System.nanoTime()
            if (left <= 0) return null
            val reply = replies.poll(left, TimeUnit.NANOSECONDS) ?: return null
            if (reply.id != id) continue // 前の印が遅れて戻ってきた
            val roundTrip = reply.receivedNanos - sentNanos
            return ClockMeasurement(reply.routerNanos - (sentNanos + roundTrip / 2), roundTrip)
        }
    }

    override fun close() {
        closed = true
        worker?.interrupt()
        worker?.join()
        probe?.close()
    }
}
