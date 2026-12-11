package phoneros2.sensors

import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.util.Log
import phoneros2.cdr.Header
import phoneros2.cdr.Time
import phoneros2.ros.ClockMeasurement
import phoneros2.ros.RosLink
import java.util.Locale
import java.util.Timer
import kotlin.concurrent.fixedRateTimer

internal const val TAG = "PhoneRos2"

/** 端末にセンサがない、または権限がないため、動かせない。メッセージはそのまま画面に出す。 */
class SensorUnavailable(message: String) : Exception(message)

/** すべてのセンサが共有するもの。 */
class SensorEnvironment(
    val context: Context, val link: RosLink, val clock: PhoneClock, private val deviceName: String,
    /** 利用者に知らせたいことを、何についてかと一緒に渡す。直ったら、同じ相手にnullを渡して消す。 */
    val notice: (about: String, message: String?) -> Unit,
) {
    /** 端末名を付けたframe_id。複数台を同時に使っても重ならない。 */
    fun frame(name: String) = "${deviceName}_$name"

    /** [elapsedNanos]は、SystemClock.elapsedRealtimeNanos()と同じ基準の時刻。 */
    fun header(elapsedNanos: Long, frame: String) =
        Header(Time.ofNanos(clock.toWallNanos(elapsedNanos)), frame(frame))

    fun requirePermission(permission: String, label: String) {
        if (context.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            throw SensorUnavailable("$label：権限がありません")
        }
    }
}

/**
 * elapsedRealtimeNanosを基準にしたROS時刻。10秒ごとに端末の時計との差を測り直す。
 * [followsRouter]なら、ルータの時計を測れた後はそちらに従う（[RosClock]）。
 */
class PhoneClock(val followsRouter: Boolean) : AutoCloseable {
    private val clock = RosClock(followsRouter)
    private val timer: Timer

    init {
        measurePhone()
        timer = fixedRateTimer("clock", daemon = true, initialDelay = PERIOD_MS, period = PERIOD_MS) { measurePhone() }
    }

    fun toWallNanos(elapsedNanos: Long): Long = clock.toWallNanos(elapsedNanos)

    fun nowNanos(): Long = toWallNanos(SystemClock.elapsedRealtimeNanos())

    /** [phoneros2.ros.RouterClockSync]が、ルータの時計を測るたびに呼ぶ。 */
    fun onConnecting() = clock.onConnecting()

    fun onRouterClock(measurement: ClockMeasurement) {
        val previous = clock.status(SystemClock.elapsedRealtimeNanos())
        clock.onRouterClock(SystemClock.elapsedRealtimeNanos(), measurement)
        if (previous.roundTripNanos == null) {
            val ahead = clock.status(SystemClock.elapsedRealtimeNanos()).phoneAheadNanos ?: 0
            Log.i(TAG, String.format(Locale.ROOT, "時計: ルータの時計を測った（端末の時計は%+.3f秒ずれている、往復%.1fミリ秒）",
                ahead / 1e9, measurement.roundTripNanos / 1e6))
        }
    }

    fun status(): ClockStatus = clock.status(SystemClock.elapsedRealtimeNanos())

    private fun measurePhone() {
        val measured = measureWallOffset(SystemClock::elapsedRealtimeNanos, System::currentTimeMillis)
        clock.onPhoneClock(SystemClock.elapsedRealtimeNanos(), measured)
    }

    override fun close() = timer.cancel()

    private companion object {
        const val PERIOD_MS = 10_000L
    }
}

/** センサの値を受け取る専用スレッド。 */
internal class SensorThread(name: String) : AutoCloseable {
    private val thread = HandlerThread(name, Process.THREAD_PRIORITY_URGENT_DISPLAY).apply { start() }
    val handler = Handler(thread.looper)

    override fun close() {
        thread.quitSafely()
    }
}
