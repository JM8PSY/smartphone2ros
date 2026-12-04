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
    fun `drops raise a warning only while they happen`() {
        val monitor = TopicMonitor()
        monitor.update(0, listOf(TopicStats("/p/imu/data", 0, 0)))
        assertEquals(Level.WARN, monitor.update(1_000_000_000, listOf(TopicStats("/p/imu/data", 10, 3))).single().level)
        assertEquals(Level.OK, monitor.update(2_000_000_000, listOf(TopicStats("/p/imu/data", 20, 3))).single().level)
    }
}
