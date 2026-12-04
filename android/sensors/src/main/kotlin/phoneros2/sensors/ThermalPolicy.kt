package phoneros2.sensors

/** 端末の熱の段階（PowerManager.THERMAL_STATUS_*）から、カメラのレートに掛ける割合を決める。 */
class ThermalPolicy {
    private var scale = 1.0
    private var coolerSince: Long? = null

    /** 熱くなったらすぐに下げ、戻すのは1分続けて冷えてからにする（上げ下げを繰り返さないため）。 */
    fun update(nowNanos: Long, status: Int): Double {
        val wanted = scaleFor(status)
        if (wanted <= scale) {
            scale = wanted
            coolerSince = null
        } else {
            val since = coolerSince ?: nowNanos.also { coolerSince = it }
            if (nowNanos - since >= RECOVERY_NANOS) {
                scale = wanted
                coolerSince = null
            }
        }
        return scale
    }

    private fun scaleFor(status: Int) = when {
        status >= CRITICAL -> 0.1
        status >= SEVERE -> 0.25
        status >= MODERATE -> 0.5
        else -> 1.0
    }

    companion object {
        const val NONE = 0
        const val LIGHT = 1
        const val MODERATE = 2
        const val SEVERE = 3
        const val CRITICAL = 4
        private const val RECOVERY_NANOS = 60_000_000_000L
    }
}
