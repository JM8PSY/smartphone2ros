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

/** [ntp64ToUnixNanos]の逆。 */
fun unixNanosToNtp64(nanos: Long): Long {
    val seconds = nanos / 1_000_000_000L
    val fraction = ((nanos % 1_000_000_000L) shl 32) / 1_000_000_000L
    return (seconds shl 32) or fraction
}

/**
 * ルータの時計（ハイブリッド論理時計）が、実際の時刻から付けた時刻か。
 *
 * 普段は下位4ビットが0になる。ほかの機器から少し未来の時刻（0.5秒まで）が届くと、ルータの時計はそれに引っ張られ、
 * 実際の時刻が追いつくまで、その時刻に1ずつ足した値を付ける（下位4ビットが0でなくなる）。docs/protocol-notes.md 10章。
 */
fun isPhysicalStamp(ntp64: Long): Boolean = ntp64 and LOGICAL_MASK == 0L

private const val LOGICAL_MASK = 0xFL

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
 *
 * 次の回は使わない（[onMeasured]を呼ばない）。
 * - 一番短い往復でも、最近の回の最短の2倍と[Timing.slackMs]を超える回。回線が混んで、行きか帰りだけが遅れていることが多い
 * - ルータの時計が、ほかの機器の時刻に引っ張られていた回（[isPhysicalStamp]でない印が半分以上）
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
        /** 往復の短さを比べる回の数（既定で5分）。 */
        val history: Int = 30,
        val slackMs: Long = 5,
    )

    private class Reply(val id: Long, val routerNtp64: Long, val receivedNanos: Long)

    private val replies = LinkedBlockingQueue<Reply>()
    private val probe: ClockProbe? = transport.openClockProbe { id, routerNtp64 ->
        replies += Reply(id, routerNtp64, elapsedNanos())
    }
    private val recentBest = ArrayDeque<Long>() // 最近の回の、一番短い往復
    private var nextId = 0L
    @Volatile private var closed = false
    private val worker: Thread?

    init {
        try {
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
        } catch (e: Throwable) {
            probe?.close() // 2本目のセッションを残さない
            throw e
        }
    }

    private fun measure(budgetMs: Long) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(budgetMs)
        val samples = ArrayList<ClockMeasurement>()
        var pulled = 0
        while (samples.size + pulled < timing.probes && System.nanoTime() < deadline && !closed) {
            val (sample, physical) = roundTrip(deadline) ?: continue
            if (physical) samples += sample else pulled++
            if (samples.size + pulled < timing.probes && timing.gapMs > 0) sleepUntil(deadline, timing.gapMs)
        }
        if (samples.isEmpty() || pulled >= samples.size) return
        val best = samples.minBy { it.roundTripNanos }
        val usual = recentBest.minOrNull()
        recentBest.addLast(best.roundTripNanos)
        if (recentBest.size > timing.history) recentBest.removeFirst()
        if (usual != null && best.roundTripNanos > usual * 2 + TimeUnit.MILLISECONDS.toNanos(timing.slackMs)) return
        if (!closed) onMeasured(best)
    }

    /** 1回往復させる。(測った値, ルータが実際の時刻から付けたか)。返事がなければnull。 */
    private fun roundTrip(deadline: Long): Pair<ClockMeasurement, Boolean>? {
        val id = ++nextId
        val sentNanos = elapsedNanos()
        try {
            checkNotNull(probe).send(id)
        } catch (_: Exception) {
            sleepUntil(deadline, timing.replyTimeoutMs) // 切れている。すぐに送り直さない
            return null
        }
        val until = minOf(System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timing.replyTimeoutMs), deadline)
        while (true) {
            val left = until - System.nanoTime()
            if (left <= 0) return null
            val reply = replies.poll(left, TimeUnit.NANOSECONDS) ?: return null
            if (reply.id != id) continue // 前の印が遅れて戻ってきた
            val roundTrip = reply.receivedNanos - sentNanos
            val offset = ntp64ToUnixNanos(reply.routerNtp64) - (sentNanos + roundTrip / 2)
            return ClockMeasurement(offset, roundTrip) to isPhysicalStamp(reply.routerNtp64)
        }
    }

    private fun sleepUntil(deadline: Long, ms: Long) {
        val left = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
        if (left > 0) Thread.sleep(minOf(ms, left))
    }

    override fun close() {
        closed = true
        worker?.interrupt()
        worker?.join()
        probe?.close()
    }
}
