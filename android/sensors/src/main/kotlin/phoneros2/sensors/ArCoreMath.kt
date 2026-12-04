package phoneros2.sensors

import phoneros2.cdr.Pose
import phoneros2.cdr.Quaternion
import phoneros2.cdr.Vector3
import java.nio.ByteBuffer
import kotlin.math.atan2
import kotlin.math.sqrt

/** 位置と向き。`a * b`は、aから見たbを、aの親から見た値に直す。 */
class Transform3(val position: Vector3, val rotation: Quaternion) {
    operator fun times(o: Transform3): Transform3 {
        val p = rotation.rotate(o.position)
        return Transform3(Vector3(position.x + p.x, position.y + p.y, position.z + p.z), rotation * o.rotation)
    }

    fun inverse(): Transform3 {
        val r = rotation.inverse()
        val p = r.rotate(position)
        return Transform3(Vector3(-p.x, -p.y, -p.z), r)
    }

    fun toPose() = Pose(position, rotation)
}

/** ARCoreの世界（右がx、上がy、手前がz）を、ROSの世界（前がx、左がy、上がz）から見た向き。 */
private val ARCORE_IN_ROS = Transform3(Vector3.ZERO, Quaternion(0.5, -0.5, -0.5, 0.5))

/** ARCoreの世界での姿勢を、ROSの世界での姿勢に直す。どちらも原点は、ARCoreを始めた場所。 */
fun Transform3.fromArCoreWorld(): Transform3 = ARCORE_IN_ROS * this

/** 動いている座標系（Odometryのchild_frame）から見た速度。 */
data class Velocity(val linear: Vector3, val angular: Vector3)

/** 続けて得た2つの姿勢の差から、速度を求める。 */
class VelocityEstimator {
    private var lastNanos = 0L
    private var last: Transform3? = null

    /** 1つ目と、間が空いたときはnull。 */
    fun update(timeNanos: Long, pose: Transform3): Velocity? {
        val previous = last
        val seconds = (timeNanos - lastNanos) / 1e9
        last = pose
        lastNanos = timeNanos
        if (previous == null || seconds <= 0 || seconds > MAX_INTERVAL_S) return null
        val moved = previous.inverse() * pose
        val turned = moved.rotation.toRotationVector()
        return Velocity(moved.position / seconds, turned / seconds)
    }

    fun reset() {
        last = null
    }

    private companion object {
        const val MAX_INTERVAL_S = 0.5
    }
}

private operator fun Vector3.div(d: Double) = Vector3(x / d, y / d, z / d)

/** 回転軸に、角度（ラジアン）を掛けたもの。半周を超えない向きで表す。 */
private fun Quaternion.toRotationVector(): Vector3 {
    val sign = if (w < 0) -1 else 1
    val sine = sqrt(x * x + y * y + z * z)
    if (sine < 1e-12) return Vector3.ZERO
    val scale = sign * 2 * atan2(sine, sign * w) / sine
    return Vector3(x * scale, y * scale, z * scale)
}

/** 画像の面から、行末の詰め物を除く。 */
fun packRows(buffer: ByteBuffer, rowStride: Int, rowBytes: Int, rows: Int): ByteArray {
    val source = buffer.duplicate()
    val out = ByteArray(rowBytes * rows)
    for (row in 0 until rows) {
        source.position(row * rowStride)
        source.get(out, row * rowBytes, rowBytes)
    }
    return out
}
