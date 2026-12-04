package phoneros2.sensors

import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import phoneros2.cdr.Header
import phoneros2.cdr.Time
import phoneros2.ros.RosLink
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

/** elapsedRealtimeNanosを基準にしたROS時刻。10秒ごとに実時刻との差を測り直す。 */
class PhoneClock : AutoCloseable {
    private val offset = ClockOffset()
    private val timer: Timer

    init {
        measure()
        timer = fixedRateTimer("clock", daemon = true, initialDelay = PERIOD_MS, period = PERIOD_MS) { measure() }
    }

    fun toWallNanos(elapsedNanos: Long): Long = offset.toWallNanos(elapsedNanos)

    fun nowNanos(): Long = toWallNanos(SystemClock.elapsedRealtimeNanos())

    private fun measure() {
        val measured = measureWallOffset(SystemClock::elapsedRealtimeNanos, System::currentTimeMillis)
        offset.update(SystemClock.elapsedRealtimeNanos(), measured)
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
