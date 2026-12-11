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

/**
 * 端末の時刻（[RouterClockSync]に渡した時計）に[offsetNanos]を足すと、ルータの時刻になる。
 * [whileConnecting]は、つなぐ途中（このセッションでデータを出し始める前）に測ったもの。
 */
data class ClockMeasurement(val offsetNanos: Long, val roundTripNanos: Long, val whileConnecting: Boolean = false)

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
 * 往復を開けなかったときは、次の回に開き直す。答えていた往復が[Timing.patience]回続けて答えなくなったら、閉じて開き直す
 * （1本目のセッションだけがルータにつなぎ直し、2本目がつなぎ直せなかったとき）。一度も答えない（ルータが時刻を付けない）なら、
 * 開き直しても同じなので、開き直さない。
 *
 * 次の回は使わない。ただし[Timing.patience]回続いたら、それが今の状態だとして使う。
 * - 一番短い往復が、最近の回の最短の2倍と[Timing.slackMs]を超える。回線が混んで、行きか帰りだけが遅れていることが多い。
 *   続くなら、経路が変わった（その回からを、比べる相手にする）。つないだときの最初の1回も、比べる相手にする
 * - ルータの時計が、ほかの機器の時刻に引っ張られていた（[isPhysicalStamp]でない印がある）。
 *   続くなら、時計の進んだ機器がずっとデータを送っている（ルータの時計は、その分だけ進んだまま）
 * 最初の1回は、使える値が出るまで、期限まで続けて測り直す。
 */
class RouterClockSync(
    private val transport: RosTransport,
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
        val patience: Int = 3,
    )

    private class Reply(val id: Long, val routerNtp64: Long, val receivedNanos: Long)
    private class Probe(val measurement: ClockMeasurement, val physical: Boolean)

    private val replies = LinkedBlockingQueue<Reply>()
    @Volatile private var probe: ClockProbe? = null
    private val recentBest = ArrayDeque<Long>() // 最近の回の、一番短い往復
    private var slowInARow = 0
    private var pulledInARow = 0
    private var emptyInARow = 0
    @Volatile private var answered = false // 往復が一度でも答えたか（開き直しても、そのまま。開き直した直後に切れても、また開き直す）
    private var nextId = 0L
    @Volatile private var closed = false
    private val worker: Thread?

    init {
        var started: Thread? = null
        try {
            val opened = openProbe()
            if (opened == true) {
                try {
                    measure(timing.firstSyncMs, first = true, connecting = true)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
            if (opened != false) started = startWorker()
        } catch (e: Throwable) {
            probe?.close() // 2本目のセッションを残さない
            throw e
        }
        worker = started
    }

    /** 開けたらtrue、この通信路では測れないならfalse、開けなかった（次の回に開き直す）ならnull。 */
    private fun openProbe(): Boolean? = try {
        val opened = transport.openClockProbe { id, routerNtp64 -> replies += Reply(id, routerNtp64, elapsedNanos()) }
        probe = opened
        opened != null
    } catch (_: Exception) {
        null
    }

    private fun startWorker() = thread(name = "router-clock", isDaemon = true) {
        try {
            while (!closed) {
                Thread.sleep(timing.periodMs)
                val reopened = probe == null
                if (reopened && openProbe() != true) continue
                measure(timing.periodMs, first = reopened, connecting = false)
            }
        } catch (_: InterruptedException) {
            // closeで終わる
        }
    }

    private fun measure(budgetMs: Long, first: Boolean, connecting: Boolean) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(budgetMs)
        while (!closed && System.nanoTime() < deadline) {
            val probes = round(deadline)
            if (probes.isEmpty()) {
                if (first) continue // 最初の1回は、期限まで試す
                if (answered && ++emptyInARow >= timing.patience) reopen()
                return // 次の回に測る
            }
            emptyInARow = 0
            val best = probes.minBy { it.measurement.roundTripNanos }.measurement
            val pulled = probes.any { !it.physical }
            val usual = recentBest.minOrNull()
            val slow = usual != null && best.roundTripNanos > usual * 2 + TimeUnit.MILLISECONDS.toNanos(timing.slackMs)
            val skip = (pulled && pulledInARow < timing.patience) || (slow && slowInARow < timing.patience)
            pulledInARow = if (pulled) pulledInARow + 1 else 0
            slowInARow = if (slow) slowInARow + 1 else 0
            if (slow && !skip) recentBest.clear() // 遅いままなので、経路が変わった
            recentBest.addLast(best.roundTripNanos)
            if (recentBest.size > timing.history) recentBest.removeFirst()
            if (skip) {
                if (first) continue
                return
            }
            if (!closed) onMeasured(if (connecting) best.copy(whileConnecting = true) else best)
            return
        }
    }

    /** 閉じて、次の回に開き直す。 */
    private fun reopen() {
        emptyInARow = 0
        runCatching { probe?.close() }
        probe = null
    }

    /** 1回分の印を送る。2つ続けて返事がなければ（ルータが時刻を付けない、切れている）、そこでやめる。 */
    private fun round(deadline: Long): List<Probe> {
        val probes = ArrayList<Probe>()
        var unanswered = 0
        for (i in 1..timing.probes) {
            if (closed || System.nanoTime() >= deadline) break
            val probe = roundTrip(deadline)
            if (probe != null) {
                probes += probe
                unanswered = 0
            } else if (++unanswered >= 2) {
                break
            }
            if (i < timing.probes && timing.gapMs > 0) sleepUntil(deadline, timing.gapMs)
        }
        return probes
    }

    /** 1回往復させる。返事がなければnull。 */
    private fun roundTrip(deadline: Long): Probe? {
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
            answered = true
            val roundTrip = reply.receivedNanos - sentNanos
            val offset = ntp64ToUnixNanos(reply.routerNtp64) - (sentNanos + roundTrip / 2)
            return Probe(ClockMeasurement(offset, roundTrip), isPhysicalStamp(reply.routerNtp64))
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
