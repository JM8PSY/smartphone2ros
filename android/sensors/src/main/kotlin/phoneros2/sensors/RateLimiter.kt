package phoneros2.sensors

/**
 * 頼んだ周期より速く届いたものを間引いて、平均を頼んだレートにする。
 *
 * Androidは、ほかのアプリや合成センサが速い周期を頼むと、全員にその周期で配る。カメラは15Hzや30Hzの刻みでしか動かない。
 * 部品の刻みによる少しの差（200Hzに対する208Hzなど）は、間引くと間隔が乱れてかえって使いにくいので、そのまま通す。
 */
class RateLimiter(rateHz: Double) {
    private val periodNanos = (1e9 / rateHz).toLong()
    private var last: Long? = null
    private var due = 0L

    fun accept(timeNanos: Long): Boolean {
        val previous = last
        if (previous != null && timeNanos - previous < periodNanos * CLOSE_ENOUGH && timeNanos < due - periodNanos * EARLY) {
            return false
        }
        // 予定の近くに来たものは、予定を積み上げると平均が合う。予定より1周期以上遅れたとき（間が空いた、源が遅い）と、
        // 予定よりずっと早く素通ししたとき（少し速い源）は、予定が離れていかないよう、今から数え直す
        val nearSchedule = previous != null && timeNanos >= due - periodNanos * EARLY && timeNanos - due <= periodNanos
        due = (if (nearSchedule) due else timeNanos) + periodNanos
        last = timeNanos
        return true
    }

    private companion object {
        const val CLOSE_ENOUGH = 0.85
        const val EARLY = 0.25
    }
}
