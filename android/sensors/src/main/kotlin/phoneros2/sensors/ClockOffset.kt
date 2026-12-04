package phoneros2.sensors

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

    /** [elapsedNanos]の時点で測った差を渡す。最初の1回は、変換を使う前に呼ぶ。 */
    fun update(elapsedNanos: Long, measuredOffset: Long) {
        val current = state?.at(elapsedNanos)
        val from = if (current == null || abs(measuredOffset - current) > STEP_NANOS) measuredOffset else current
        state = State(elapsedNanos, from, measuredOffset)
    }

    fun toWallNanos(elapsedNanos: Long): Long =
        elapsedNanos + checkNotNull(state) { "まだ一度も測っていない" }.at(elapsedNanos)

    private companion object {
        const val SLEW_DIVISOR = 100 // 1秒に最大10ミリ秒ずつ直す
        const val STEP_NANOS = 100_000_000L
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
