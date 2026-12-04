package phoneros2.sensors

import phoneros2.cdr.DiagnosticStatus.Level
import phoneros2.ros.TopicStats

/** 1つのトピックの様子。[newlyDropped]は、前回の報告から後に捨てた数。 */
data class TopicReport(
    val topic: String, val rateHz: Double, val published: Long, val dropped: Long, val newlyDropped: Long,
) {
    val level get() = if (newlyDropped > 0) Level.WARN else Level.OK
}

/** 累計の数から、前回との差でレートを出す。 */
class TopicMonitor {
    private var lastNanos = 0L
    private var last = emptyMap<String, TopicStats>()

    fun update(nowNanos: Long, stats: List<TopicStats>): List<TopicReport> {
        val seconds = (nowNanos - lastNanos) / 1e9
        val reports = stats.map { now ->
            val before = last[now.topic]
            TopicReport(
                now.topic,
                rateHz = if (before == null || seconds <= 0) 0.0 else (now.published - before.published) / seconds,
                now.published, now.dropped, newlyDropped = now.dropped - (before?.dropped ?: 0))
        }
        lastNanos = nowNanos
        last = stats.associateBy { it.topic }
        return reports
    }
}
