package phoneros2.sensors

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ThermalPolicyTest {
    private val second = 1_000_000_000L
    private val policy = ThermalPolicy()

    @Test
    fun `stays at full speed while cool`() {
        assertEquals(1.0, policy.update(0, ThermalPolicy.NONE))
        assertEquals(1.0, policy.update(second, ThermalPolicy.LIGHT))
    }

    @Test
    fun `slows down at once as it gets hotter`() {
        assertEquals(0.5, policy.update(0, ThermalPolicy.MODERATE))
        assertEquals(0.25, policy.update(second, ThermalPolicy.SEVERE))
        assertEquals(0.1, policy.update(2 * second, ThermalPolicy.CRITICAL))
    }

    @Test
    fun `speeds up only after it has been cooler for a minute`() {
        policy.update(0, ThermalPolicy.SEVERE)
        assertEquals(0.25, policy.update(10 * second, ThermalPolicy.NONE))
        assertEquals(0.25, policy.update(60 * second, ThermalPolicy.NONE))
        assertEquals(1.0, policy.update(71 * second, ThermalPolicy.NONE))
    }

    @Test
    fun `a relapse restarts the minute`() {
        policy.update(0, ThermalPolicy.MODERATE)
        policy.update(10 * second, ThermalPolicy.NONE)
        policy.update(40 * second, ThermalPolicy.MODERATE)
        policy.update(50 * second, ThermalPolicy.NONE)
        assertEquals(0.5, policy.update(100 * second, ThermalPolicy.NONE))
        assertEquals(1.0, policy.update(111 * second, ThermalPolicy.NONE))
    }
}
