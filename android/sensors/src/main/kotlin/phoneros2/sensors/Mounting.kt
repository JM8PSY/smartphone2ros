package phoneros2.sensors

import phoneros2.cdr.Header
import phoneros2.cdr.Quaternion
import phoneros2.cdr.TFMessage
import phoneros2.cdr.Time
import phoneros2.cdr.TransformStamped
import phoneros2.cdr.Vector3
import phoneros2.ros.Qos
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** 親から見た子の位置（メートル）と向き（度。固定軸でx、y、zの順に回す。REP-103）。 */
data class Pose3(
    val x: Double = 0.0, val y: Double = 0.0, val z: Double = 0.0,
    val roll: Double = 0.0, val pitch: Double = 0.0, val yaw: Double = 0.0,
) {
    val position get() = Vector3(x, y, z)
    val rotation get() = axisAngle(0.0, 0.0, 1.0, yaw) * axisAngle(0.0, 1.0, 0.0, pitch) * axisAngle(1.0, 0.0, 0.0, roll)
}

/** camera_link（前がx、左がy、上がz）から見た、光学座標（右がx、下がy、前がz）の向き。 */
private val OPTICAL_IN_LINK = Quaternion(-0.5, 0.5, -0.5, 0.5)

/**
 * 端末座標（画面の右がx、上がy、手前がz）から見た、カメラの光学座標の向き。
 *
 * [sensorOrientation]はSENSOR_ORIENTATION。画像を時計回りにこの角度だけ回すと、端末を縦に持ったときに正立する。
 */
fun opticalFrameInDevice(facing: LensFacing, sensorOrientation: Int): Quaternion {
    val upright = when (facing) {
        LensFacing.BACK -> Quaternion(1.0, 0.0, 0.0, 0.0) // x軸まわりに180度
        LensFacing.FRONT -> Quaternion(0.0, 0.0, 1.0, 0.0) // z軸まわりに180度
    }
    return upright * axisAngle(0.0, 0.0, 1.0, sensorOrientation.toDouble())
}

/** LENS_POSE_ROTATIONを、端末座標から見た光学座標の向きに直す。値がなければnull。 */
fun opticalFrameFromLensPose(rotation: FloatArray?): Quaternion? {
    if (rotation == null) return null
    val (x, y, z, w) = rotation.map { it.toDouble() }
    val norm = sqrt(x * x + y * y + z * z + w * w)
    if (abs(norm - 1) > 0.01) return null
    return Quaternion(-x / norm, -y / norm, -z / norm, w / norm)
}

/** 端末（imu_link）から見た、カメラの位置と光学座標の向き。 */
class CameraMounting(val position: Vector3, val opticalRotation: Quaternion)

/** `/tf_static`の中身。[camera]は、使わないか、まだ分からなければnull。 */
fun staticTransforms(frame: (String) -> String, baseToImu: Pose3, camera: CameraMounting?): List<TransformStamped> {
    fun transform(parent: String, child: String, translation: Vector3, rotation: Quaternion) =
        TransformStamped(Header(Time(0, 0), frame(parent)), frame(child), translation, rotation)
    return buildList {
        add(transform("base_link", "imu_link", baseToImu.position, baseToImu.rotation))
        add(transform("imu_link", "gnss_link", Vector3.ZERO, Quaternion.IDENTITY)) // アンテナの位置は分からない
        if (camera != null) {
            add(transform("imu_link", "camera_link", camera.position, camera.opticalRotation * OPTICAL_IN_LINK.inverse()))
            add(transform("camera_link", "camera_optical_frame", Vector3.ZERO, OPTICAL_IN_LINK))
        }
    }
}

/**
 * `/tf_static`を出す。後から購読した側に届くのは最後の1通だけなので、いつも全部をまとめて送る。
 *
 * [cameraOverride]は、設定で決めたカメラの取り付け位置。あれば、端末から得た値の代わりに使う。
 */
class StaticTransformPublisher(
    private val env: SensorEnvironment, private val baseToImu: Pose3, private val cameraOverride: Pose3?,
) : AutoCloseable {
    private val publisher = env.link.publisher<TFMessage>("/tf_static", TFMessage.TYPE, Qos.STATIC_TF)

    fun publish(camera: CameraMounting?) {
        val mounting = if (camera != null && cameraOverride != null) {
            CameraMounting(cameraOverride.position, cameraOverride.rotation * OPTICAL_IN_LINK)
        } else {
            camera
        }
        publisher.publish(TFMessage(staticTransforms(env::frame, baseToImu, mounting)))
    }

    override fun close() = publisher.close()
}

private fun axisAngle(x: Double, y: Double, z: Double, degrees: Double): Quaternion {
    val half = Math.toRadians(degrees) / 2
    return Quaternion(x * sin(half), y * sin(half), z * sin(half), cos(half))
}

/** 右の回転を先に行う。 */
operator fun Quaternion.times(o: Quaternion) = Quaternion(
    w * o.x + x * o.w + y * o.z - z * o.y,
    w * o.y - x * o.z + y * o.w + z * o.x,
    w * o.z + x * o.y - y * o.x + z * o.w,
    w * o.w - x * o.x - y * o.y - z * o.z)

fun Quaternion.inverse() = Quaternion(-x, -y, -z, w)

fun Quaternion.rotate(v: Vector3): Vector3 = (this * Quaternion(v.x, v.y, v.z, 0.0) * inverse()).let { Vector3(it.x, it.y, it.z) }
