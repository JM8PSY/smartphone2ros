package phoneros2.sensors

import phoneros2.ros.ClockMeasurement
import kotlin.math.abs

/**
 * 起動からの時刻（elapsedRealtimeNanos）を、UNIXエポックからのナノ秒に変換する。
 *
 * 測り直した差は少しずつ反映するので、センサの時刻が逆戻りしない。時計が大きく変えられたときだけ、すぐに従う。
 */
class ClockOffset {
    private class State(val since: Long, val from: Long, val target: Long) {
        fun at(elapsedNanos: Long): Long {
            val limit = maxOf(0, elapsedNanos - since) / SLEW_DIVISOR
            return from + (target - from).coerceIn(-limit, limit)
        }
    }

    @Volatile
    private var state: State? = null

    /**
     * [elapsedNanos]の時点で測った差を渡す。最初の1回は、変換を使う前に呼ぶ。
     * 今の差から[stepNanos]より離れていれば、少しずつではなく、すぐに従う。
     */
    fun update(elapsedNanos: Long, measuredOffset: Long, stepNanos: Long = STEP_NANOS) {
        val current = state?.at(elapsedNanos)
        val from = if (current == null || abs(measuredOffset - current) > stepNanos) measuredOffset else current
        state = State(elapsedNanos, from, measuredOffset)
    }

    fun toWallNanos(elapsedNanos: Long): Long =
        elapsedNanos + checkNotNull(state) { "まだ一度も測っていない" }.at(elapsedNanos)

    companion object {
        private const val SLEW_DIVISOR = 100 // 1秒に最大10ミリ秒ずつ直す
        const val STEP_NANOS = 100_000_000L
    }
}

/**
 * どの時計で時刻を付けているか。`/diagnostics`に出す。
 *
 * [phoneAheadNanos]は、端末の時計がルータ（PC）の時計より進んでいる量。ルータの時計を測れていなければnull。
 */
class ClockStatus(val source: String, val phoneAheadNanos: Long?, val roundTripNanos: Long?, val routerAgeNanos: Long?)

/**
 * ROSの時刻を、端末の時計とルータ（PC）の時計のどちらから付けるかを決める。時刻はすべてelapsedRealtimeNanos基準。
 *
 * [followRouter]なら、ルータの時計を一度でも測れた後はそちらに従う（つながっていない間も、最後に測った差を使い続ける）。
 * 端末がネットワークにつながらず時計がずれていても、PCのROSのノードと同じ時刻で出せる。
 */
class RosClock(private val followRouter: Boolean) {
    private class RouterReading(val elapsedNanos: Long, val measurement: ClockMeasurement)

    private val offset = ClockOffset()
    private var phoneOffset: Long? = null
    private var router: RouterReading? = null
    private var connections = 0

    /** 端末の時計（System.currentTimeMillis）とelapsedRealtimeNanosの差を測ったとき。 */
    @Synchronized
    fun onPhoneClock(elapsedNanos: Long, measuredOffset: Long) {
        phoneOffset = measuredOffset
        if (!followRouter || router == null) offset.update(elapsedNanos, measuredOffset)
    }

    /**
     * ルータの時計を測ったとき。
     * - 端末の時計からルータの時計に切り替えるときは、最初につなぐ途中（データを出し始める前）に測ったものなら、すぐに従う。
     *   そこで測れず、端末の時計で出し始めた後なら（つなぎ直したときを含む）、端末の時計が変えられたときと同じ
     *   （100msを超えるずれだけ、すぐに従う）。それより小さいずれで、出した時刻が戻らないように
     * - その後は、1秒を超える変化（PCの時計が変えられた）でなければ少しずつ寄せる。1回だけずれた測り方をしても、時刻が跳ばない
     */
    @Synchronized
    fun onRouterClock(elapsedNanos: Long, measurement: ClockMeasurement) {
        val step = when {
            router != null -> ROUTER_STEP_NANOS
            measurement.whileConnecting && connections <= 1 -> 0
            else -> ClockOffset.STEP_NANOS
        }
        router = RouterReading(elapsedNanos, measurement)
        if (followRouter) offset.update(elapsedNanos, measurement.offsetNanos, step)
    }

    fun toWallNanos(elapsedNanos: Long): Long = offset.toWallNanos(elapsedNanos)

    /** ルータにつなぐたびに、時計を測り始める前に呼ぶ。 */
    @Synchronized
    fun onConnecting() {
        connections++
    }

    private companion object {
        const val ROUTER_STEP_NANOS = 1_000_000_000L
    }

    @Synchronized
    fun status(elapsedNanos: Long): ClockStatus {
        val reading = router
        val phone = phoneOffset
        return ClockStatus(
            source = if (followRouter && reading != null) "router" else "phone",
            phoneAheadNanos = if (reading != null && phone != null) phone - reading.measurement.offsetNanos else null,
            roundTripNanos = reading?.measurement?.roundTripNanos,
            routerAgeNanos = reading?.let { elapsedNanos - it.elapsedNanos })
    }
}

/**
 * 実時刻と起動からの時刻の差を測る。
 *
 * 実時刻はミリ秒までしか読めず、切り捨てで遅れて見える。2ミリ秒の間に何度も読み、値が切り替わった直後
 * （差が最大になる）を採れば、誤差は読む間隔くらいになる。
 */
fun measureWallOffset(elapsedNanos: () -> Long, wallMillis: () -> Long): Long {
    val start = elapsedNanos()
    var best = Long.MIN_VALUE
    var now = start
    while (now - start < 2_000_000) {
        best = maxOf(best, wallMillis() * 1_000_000 - now)
        now = elapsedNanos()
    }
    return best
}
