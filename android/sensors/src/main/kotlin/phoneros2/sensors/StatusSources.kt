package phoneros2.sensors

import android.os.Debug
import android.os.PowerManager
import android.os.SystemClock
import phoneros2.cdr.BatteryState
import phoneros2.cdr.DiagnosticArray
import phoneros2.cdr.DiagnosticStatus
import phoneros2.cdr.DiagnosticStatus.Level
import phoneros2.ros.LinkState
import java.util.Locale

/** `battery`。 */
class BatterySource(private val env: SensorEnvironment, rateHz: Double) : AutoCloseable {
    private val publisher = env.link.publisher<BatteryState>("battery", BatteryState.TYPE)
    private val ticker = Ticker("battery", rateHz) {
        readBattery(env.context)?.let {
            publisher.publish(it.toMessage(env.header(SystemClock.elapsedRealtimeNanos(), "base_link")))
        }
    }

    override fun close() {
        ticker.close()
        publisher.close()
    }
}

/**
 * `/diagnostics`。接続、熱、アプリ、トピックごとのレートと捨てた数を出す。
 *
 * [problems]は、動かせなかったセンサとその理由。
 */
class DiagnosticsSource(
    private val env: SensorEnvironment, private val deviceName: String, rateHz: Double,
    private val problems: () -> List<String>,
) : AutoCloseable {
    private val power = env.context.getSystemService(PowerManager::class.java)
    private val monitor = TopicMonitor()
    private val publisher = env.link.publisher<DiagnosticArray>("/diagnostics", DiagnosticArray.TYPE)
    private val startedNanos = SystemClock.elapsedRealtimeNanos()
    private val ticker = Ticker("diagnostics", rateHz, ::publish)

    private fun publish() {
        val now = SystemClock.elapsedRealtimeNanos()
        val status = listOf(linkStatus(), thermalStatus(), appStatus(now)) +
            monitor.update(now, env.link.stats()).map(::topicStatus)
        publisher.publish(DiagnosticArray(env.header(now, "base_link"), status))
    }

    private fun linkStatus(): DiagnosticStatus {
        val state = env.link.state
        val level = if (state == LinkState.Connected) Level.OK else Level.WARN
        return status(level, "link", state.toString())
    }

    private fun thermalStatus(): DiagnosticStatus {
        val status = power.currentThermalStatus
        val level = when {
            status >= ThermalPolicy.CRITICAL -> Level.ERROR
            status >= ThermalPolicy.MODERATE -> Level.WARN
            else -> Level.OK
        }
        return status(
            level, "thermal", THERMAL_NAMES.getOrElse(status) { "status $status" },
            "status" to status.toString(),
            "battery_c" to (readBattery(env.context)?.celsius?.let(::decimal) ?: "unknown"),
            // 1.0で「深刻」に達する目安。機種によっては取れない
            "headroom" to decimal(power.getThermalHeadroom(0)))
    }

    private fun appStatus(now: Long): DiagnosticStatus {
        val runtime = Runtime.getRuntime()
        val found = problems()
        return status(
            if (found.isEmpty()) Level.OK else Level.WARN, "app", if (found.isEmpty()) "ok" else found.joinToString(" / "),
            "uptime_s" to ((now - startedNanos) / 1_000_000_000).toString(),
            "java_heap_mb" to decimal((runtime.totalMemory() - runtime.freeMemory()) / MEGABYTE),
            "native_heap_mb" to decimal(Debug.getNativeHeapAllocatedSize() / MEGABYTE),
            "threads" to Thread.activeCount().toString())
    }

    private fun topicStatus(report: TopicReport) = status(
        report.level, report.topic, if (report.newlyDropped > 0) "${report.newlyDropped} dropped" else "ok",
        "rate_hz" to decimal(report.rateHz),
        "published" to report.published.toString(),
        "dropped" to report.dropped.toString())

    private fun status(level: Level, name: String, message: String, vararg values: Pair<String, String>) =
        DiagnosticStatus(level, "$deviceName: $name", message, deviceName, values.toList())

    private fun decimal(value: Number) = String.format(Locale.ROOT, "%.2f", value.toDouble())

    override fun close() {
        ticker.close()
        publisher.close()
    }

    private companion object {
        const val MEGABYTE = 1024.0 * 1024.0
        val THERMAL_NAMES = listOf("none", "light", "moderate", "severe", "critical", "emergency", "shutdown")
    }
}

/** 熱くなったら、カメラのレートを自動で下げる。 */
class ThermalGovernor(env: SensorEnvironment, private val camera: CameraControl, private val rateHz: Double) : AutoCloseable {
    private val power = env.context.getSystemService(PowerManager::class.java)
    private val policy = ThermalPolicy()
    private var scale = 1.0
    private val ticker = Ticker("thermal", 1.0) {
        val next = policy.update(SystemClock.elapsedRealtimeNanos(), power.currentThermalStatus)
        if (next != scale) {
            scale = next
            android.util.Log.i(TAG, "熱: カメラを${(next * 100).toInt()}%のレートにする")
            camera.setRate(rateHz * next)
        }
    }

    override fun close() = ticker.close()
}

/** 決まった間隔で、専用のスレッドから呼ぶ。 */
internal class Ticker(name: String, rateHz: Double, private val action: () -> Unit) : AutoCloseable {
    private val thread = SensorThread(name)
    private val periodMs = (1000 / rateHz).toLong()
    private var next = SystemClock.uptimeMillis()

    init {
        thread.handler.post(::tick)
    }

    private fun tick() {
        action()
        next = maxOf(next + periodMs, SystemClock.uptimeMillis())
        thread.handler.postAtTime(::tick, next)
    }

    override fun close() = thread.close()
}
