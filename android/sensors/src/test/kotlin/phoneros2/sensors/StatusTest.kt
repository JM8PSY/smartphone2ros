package phoneros2.sensors

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import phoneros2.cdr.DiagnosticStatus.Level
import phoneros2.cdr.Header
import phoneros2.cdr.Time
import phoneros2.ros.TopicStats

class StatusTest {
    private val header = Header(Time(0, 0), "base")

    @Test
    fun `battery values are converted to ROS units`() {
        val state = BatteryReading(
            millivolts = 4125, deciCelsius = 315, microamps = -250_000, microampHours = 3_000_000,
            percent = 75.0, androidStatus = 3, androidHealth = 2, technology = "Li-ion", present = true).toMessage(header)
        assertEquals(4.125f, state.voltage)
        assertEquals(31.5f, state.temperature)
        assertEquals(-0.25f, state.current)
        assertEquals(3f, state.charge)
        assertEquals(0.75f, state.percentage)
        assertEquals(listOf(2, 1, 2), listOf(state.status, state.health, state.technology)) // 放電中、正常、LION
        assertTrue(state.capacity.isNaN() && state.designCapacity.isNaN())
    }

    @Test
    fun `battery values the phone does not report are NaN or unknown`() {
        val state = BatteryReading(null, null, null, null, null, 1, 1, null, true).toMessage(header)
        assertTrue(listOf(state.voltage, state.temperature, state.current, state.charge, state.percentage).all { it.isNaN() })
        assertEquals(listOf(0, 0, 0), listOf(state.status, state.health, state.technology))
    }

    @Test
    fun `battery states map to the ROS constants`() {
        fun status(android: Int) = BatteryReading(1, 1, 1, 1, 1.0, android, 2, null, true).toMessage(header).status
        assertEquals(listOf(0, 1, 2, 3, 4), listOf(1, 2, 3, 4, 5).map(::status))
        fun health(android: Int) = BatteryReading(1, 1, 1, 1, 1.0, 2, android, null, true).toMessage(header).health
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6), (1..7).map(::health))
    }

    @Test
    fun `topic diagnostics show the rate since the last report`() {
        val monitor = TopicMonitor()
        monitor.update(0, listOf(TopicStats("/p/imu/data", 100, 0)))
        val status = monitor.update(2_000_000_000, listOf(TopicStats("/p/imu/data", 500, 0))).single()
        assertEquals(TopicReport("/p/imu/data", rateHz = 200.0, published = 500, dropped = 0, newlyDropped = 0), status)
        assertEquals(Level.OK, status.level)
    }

    @Test
    fun `the rate is averaged over a few seconds, so a 10 Hz topic does not flicker to 11 Hz`() {
        // 1秒ごとに数えると、位相によって10件と11件が交互に入る（実機の画面で、10Hzの気圧が11.0Hzと出た）
        val monitor = TopicMonitor()
        var published = 0L
        val rates = (0..20).map { second ->
            published += if (second % 3 == 0) 11 else 10 // 平均は約10.33Hz
            monitor.update(second * 1_000_000_000L, listOf(TopicStats("/p/pressure", published, 0))).single().rateHz
        }
        rates.drop(6).forEach { assertEquals(10.33, it, 0.25) }
    }

    @Test
    fun `a restart of the service, which counts from zero again, shows no negative rate`() {
        // 画面のモニタは、サービスを始め直しても続けて使われる
        val monitor = TopicMonitor()
        (0..5).forEach { monitor.update(it * 1_000_000_000L, listOf(TopicStats("/p/imu/data", it * 200L, it.toLong()))) }
        val restarted = monitor.update(6_000_000_000L, listOf(TopicStats("/p/imu/data", 150, 0))).single()
        assertEquals(0.0, restarted.rateHz)
        assertEquals(0, restarted.newlyDropped)
        assertEquals(200.0, monitor.update(7_000_000_000L, listOf(TopicStats("/p/imu/data", 350, 0))).single().rateHz, 1e-9)
    }

    @Test
    fun `a topic that appears later shows its rate from its second report`() {
        val monitor = TopicMonitor()
        monitor.update(0, listOf(TopicStats("/p/imu/data", 0, 0)))
        monitor.update(1_000_000_000L, listOf(TopicStats("/p/imu/data", 200, 0), TopicStats("/p/mag", 50, 0)))
        val mag = monitor.update(2_000_000_000L, listOf(TopicStats("/p/imu/data", 400, 0), TopicStats("/p/mag", 100, 0)))[1]
        assertEquals(50.0, mag.rateHz, 1e-9)
    }

    @Test
    fun `drops raise a warning only while they happen`() {
        val monitor = TopicMonitor()
        monitor.update(0, listOf(TopicStats("/p/imu/data", 0, 0)))
        assertEquals(Level.WARN, monitor.update(1_000_000_000, listOf(TopicStats("/p/imu/data", 10, 3))).single().level)
        assertEquals(Level.OK, monitor.update(2_000_000_000, listOf(TopicStats("/p/imu/data", 20, 3))).single().level)
    }
}
