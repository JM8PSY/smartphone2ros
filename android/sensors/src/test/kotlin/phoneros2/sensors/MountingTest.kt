package phoneros2.sensors

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import phoneros2.cdr.Quaternion
import phoneros2.cdr.Vector3

class MountingTest {
    private fun assertMaps(q: Quaternion, from: Vector3, to: Vector3) {
        val actual = q.rotate(from)
        assertArrayEquals(doubleArrayOf(to.x, to.y, to.z), doubleArrayOf(actual.x, actual.y, actual.z), 1e-9)
    }

    private val right = Vector3(1.0, 0.0, 0.0)
    private val down = Vector3(0.0, 1.0, 0.0)
    private val forward = Vector3(0.0, 0.0, 1.0)

    @Test
    fun `back camera looks away from the screen and its long side runs down the phone`() {
        // 端末座標：xは画面の右、yは上、zは画面の手前。背面カメラの取り付け角は普通90度
        val q = opticalFrameInDevice(LensFacing.BACK, sensorOrientation = 90)
        assertMaps(q, forward, Vector3(0.0, 0.0, -1.0))
        assertMaps(q, right, Vector3(0.0, -1.0, 0.0))
        assertMaps(q, down, Vector3(-1.0, 0.0, 0.0))
    }

    @Test
    fun `an upright back camera matches the device axes`() {
        val q = opticalFrameInDevice(LensFacing.BACK, 0)
        assertMaps(q, right, Vector3(1.0, 0.0, 0.0))
        assertMaps(q, down, Vector3(0.0, -1.0, 0.0))
    }

    @Test
    fun `front camera looks out of the screen`() {
        val q = opticalFrameInDevice(LensFacing.FRONT, 0)
        assertMaps(q, forward, Vector3(0.0, 0.0, 1.0))
        assertMaps(q, right, Vector3(-1.0, 0.0, 0.0))
        assertMaps(opticalFrameInDevice(LensFacing.FRONT, 270), forward, Vector3(0.0, 0.0, 1.0))
    }

    @Test
    fun `lens pose from Android is inverted into a child frame`() {
        // Androidの値は「端末座標 → カメラ座標」。TFに要るのは、その逆（親から見た子の向き）
        val expected = opticalFrameInDevice(LensFacing.BACK, 90)
        val android = floatArrayOf(
            -expected.x.toFloat(), -expected.y.toFloat(), -expected.z.toFloat(), expected.w.toFloat())
        val actual = opticalFrameFromLensPose(android)!!
        assertMaps(actual, forward, Vector3(0.0, 0.0, -1.0))
        assertMaps(actual, right, Vector3(0.0, -1.0, 0.0))
        assertEquals(null, opticalFrameFromLensPose(FloatArray(4)))
        assertEquals(null, opticalFrameFromLensPose(null))
    }

    @Test
    fun `roll pitch yaw follow the ROS order`() {
        // REP-103：固定軸でx、y、zの順に回す
        assertMaps(Pose3(yaw = 90.0).rotation, right, down)
        assertMaps(Pose3(roll = 90.0, yaw = 90.0).rotation, down, forward)
        assertMaps(Pose3(roll = 90.0, pitch = 90.0).rotation, down, Vector3(1.0, 0.0, 0.0))
    }

    @Test
    fun `static transforms connect base, imu, gnss, camera and optical frames`() {
        val optical = opticalFrameInDevice(LensFacing.BACK, 90)
        val transforms = staticTransforms(
            frame = { "p_$it" }, baseToImu = Pose3(x = 0.1),
            cameraPosition = Vector3(0.02, 0.06, 0.0), opticalRotation = optical)
        assertEquals(
            listOf(
                "p_base_link" to "p_imu_link", "p_imu_link" to "p_gnss_link",
                "p_imu_link" to "p_camera_link", "p_camera_link" to "p_camera_optical_frame"),
            transforms.map { it.header.frameId to it.childFrameId })
        // camera_linkは前がx、左がy、上がz（REP-103）。つなげると光学座標に戻る
        val (camera, opticalLink) = transforms.takeLast(2)
        assertMaps(camera.rotation, right, Vector3(0.0, 0.0, -1.0))
        assertMaps(camera.rotation * opticalLink.rotation, right, Vector3(0.0, -1.0, 0.0))
        assertMaps(camera.rotation * opticalLink.rotation, forward, Vector3(0.0, 0.0, -1.0))
        assertEquals(0.06, camera.translation.y)
    }

    @Test
    fun `without a camera only the body frames remain`() {
        assertEquals(2, staticTransforms({ it }, Pose3(), null, null).size)
    }
}
