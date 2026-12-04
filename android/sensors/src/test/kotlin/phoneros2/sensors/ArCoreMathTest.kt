package phoneros2.sensors

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import phoneros2.cdr.Quaternion
import phoneros2.cdr.Vector3
import java.nio.ByteBuffer
import kotlin.math.sqrt

class ArCoreMathTest {
    private val s = sqrt(0.5)
    private fun assertVector(x: Double, y: Double, z: Double, v: Vector3) =
        assertArrayEquals(doubleArrayOf(x, y, z), doubleArrayOf(v.x, v.y, v.z), 1e-9)

    private fun transform(x: Double, y: Double, z: Double, q: Quaternion = Quaternion.IDENTITY) = Transform3(Vector3(x, y, z), q)

    @Test
    fun `ARCore world becomes a ROS world with z up`() {
        // ARCore：右がx、上がy、手前がz。ROS：前がx、左がy、上がz
        val ros = { x: Double, y: Double, z: Double -> transform(x, y, z).fromArCoreWorld().position }
        assertVector(0.0, 0.0, 1.0, ros(0.0, 1.0, 0.0))
        assertVector(1.0, 0.0, 0.0, ros(0.0, 0.0, -1.0))
        assertVector(0.0, -1.0, 0.0, ros(1.0, 0.0, 0.0))
    }

    @Test
    fun `an upright phone in ARCore keeps its y axis up in ROS`() {
        val ros = transform(0.0, 0.0, 0.0).fromArCoreWorld()
        assertVector(0.0, 0.0, 1.0, ros.rotation.rotate(Vector3(0.0, 1.0, 0.0)))
        assertVector(-1.0, 0.0, 0.0, ros.rotation.rotate(Vector3(0.0, 0.0, 1.0)))
    }

    @Test
    fun `transforms compose and invert`() {
        val a = transform(1.0, 2.0, 3.0, Quaternion(0.0, 0.0, s, s))
        val b = transform(1.0, 0.0, 0.0, Quaternion(s, 0.0, 0.0, s))
        assertVector(1.0, 3.0, 3.0, (a * b).position)
        val identity = a * a.inverse()
        assertVector(0.0, 0.0, 0.0, identity.position)
        assertVector(1.0, 0.0, 0.0, identity.rotation.rotate(Vector3(1.0, 0.0, 0.0)))
    }

    @Test
    fun `velocity is expressed in the moving frame`() {
        // 90度左を向いたまま、世界の左（y）へ毎秒2メートル進む。自分から見れば前進
        val facingLeft = Quaternion(0.0, 0.0, s, s)
        val estimator = VelocityEstimator()
        assertNull(estimator.update(0, transform(0.0, 0.0, 0.0, facingLeft)))
        val (linear, angular) = estimator.update(100_000_000, transform(0.0, 0.2, 0.0, facingLeft))!!
        assertVector(2.0, 0.0, 0.0, linear)
        assertVector(0.0, 0.0, 0.0, angular)
    }

    @Test
    fun `turning gives an angular velocity in radians`() {
        val estimator = VelocityEstimator()
        estimator.update(0, transform(0.0, 0.0, 0.0))
        val quarter = estimator.update(500_000_000, transform(0.0, 0.0, 0.0, Quaternion(0.0, 0.0, s, s)))!!
        assertVector(0.0, 0.0, Math.PI, quarter.angular)
        // 符号を変えた四元数は同じ姿勢。遠回りに回ったことにしてはいけない
        val same = estimator.update(1_000_000_000, transform(0.0, 0.0, 0.0, Quaternion(0.0, 0.0, -s, -s)))!!
        assertVector(0.0, 0.0, 0.0, same.angular)
    }

    @Test
    fun `no velocity across a gap in tracking`() {
        val estimator = VelocityEstimator()
        estimator.update(0, transform(0.0, 0.0, 0.0))
        assertNull(estimator.update(2_000_000_000, transform(5.0, 0.0, 0.0)))
        estimator.reset()
        assertNull(estimator.update(2_033_000_000, transform(5.0, 0.0, 0.0)))
    }

    @Test
    fun `row padding is removed from an image plane`() {
        val padded = ByteBuffer.wrap(byteArrayOf(1, 2, 3, 4, 0, 0, 5, 6, 7, 8)) // 最後の行に詰め物はない
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), packRows(padded, rowStride = 6, rowBytes = 4, rows = 2))
    }

    @Test
    fun `scan table reports each device once per publish`() {
        val table = LatestTable<String, Int>()
        table.put("a", 1)
        table.put("b", 2)
        table.put("a", 3)
        assertEquals(mapOf("a" to 3, "b" to 2), table.drain())
        assertEquals(emptyMap<String, Int>(), table.drain())
    }
}
