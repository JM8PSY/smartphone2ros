package phoneros2.sensors

import phoneros2.cdr.DiagnosticStatus.Level
import phoneros2.ros.TopicStats

/** 1つのトピックの様子。[newlyDropped]は、前回の報告から後に捨てた数。 */
data class TopicReport(
    val topic: String, val rateHz: Double, val published: Long, val dropped: Long, val newlyDropped: Long,
) {
    val level get() = if (newlyDropped > 0) Level.WARN else Level.OK
}

/**
 * 累計の数から、レートを出す。1秒ごとに呼ばれる。
 *
 * 1秒の差だけだと、10Hzのトピックが位相で10件と11件の間を行き来する。[WINDOW_NANOS]前までさかのぼって数えて、ならす。
 */
class TopicMonitor {
    private class Snapshot(val nanos: Long, val stats: Map<String, TopicStats>)

    private val history = ArrayDeque<Snapshot>()

    fun update(nowNanos: Long, stats: List<TopicStats>): List<TopicReport> {
        val previous = history.lastOrNull()
        // 窓より古いものは、窓の端の1つを残して捨てる
        while (history.size > 1 && nowNanos - history[1].nanos >= WINDOW_NANOS) history.removeFirst()
        val reports = stats.map { now ->
            val base = base(now)
            val seconds = base?.let { (nowNanos - it.first) / 1e9 } ?: 0.0
            val last = previous?.stats?.get(now.topic)?.takeIf { it.published <= now.published && it.dropped <= now.dropped }
            TopicReport(
                now.topic,
                rateHz = if (base == null || seconds <= 0) 0.0 else (now.published - base.second.published) / seconds,
                now.published, now.dropped,
                newlyDropped = now.dropped - (last?.dropped ?: 0))
        }
        history.addLast(Snapshot(nowNanos, stats.associateBy { it.topic }))
        return reports
    }

    /**
     * レートを数え始める点（時刻と、そのときの数）。窓の中で、そのトピックの数が増えるだけの間をさかのぼる。
     * 途中で数が減っていれば、サービスを始め直して0から数え直したので、そこより前は使わない。
     */
    private fun base(now: TopicStats): Pair<Long, TopicStats>? {
        var base: Pair<Long, TopicStats>? = null
        var count = now.published
        for (snapshot in history.asReversed()) {
            val stats = snapshot.stats[now.topic] ?: break
            if (stats.published > count) break
            base = snapshot.nanos to stats
            count = stats.published
        }
        return base
    }

    private companion object {
        const val WINDOW_NANOS = 5_000_000_000L
    }
}
