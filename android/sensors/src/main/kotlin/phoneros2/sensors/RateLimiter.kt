package phoneros2.sensors

/**
 * 頼んだ周期よりずっと速く届いたものを捨てる。
 *
 * Androidは、ほかのアプリや合成センサが速い周期を頼むと、全員にその周期で配る。
 * 部品の刻みによる少しの差（200Hzに対する208Hzなど）は、間隔を乱さないようにそのまま通す。
 */
class RateLimiter(rateHz: Double) {
    private val minIntervalNanos = (0.75e9 / rateHz).toLong()
    private var last: Long? = null

    fun accept(timeNanos: Long): Boolean {
        if (last?.let { timeNanos - it < minIntervalNanos } == true) return false
        last = timeNanos
        return true
    }
}
