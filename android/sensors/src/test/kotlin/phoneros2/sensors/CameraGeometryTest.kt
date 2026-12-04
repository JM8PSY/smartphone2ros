package phoneros2.sensors

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import phoneros2.cdr.Header
import phoneros2.cdr.Time

class CameraGeometryTest {
    private val header = Header(Time(0, 0), "cam")

    @Test
    fun `intrinsics scale with the output size`() {
        val k = Intrinsics(fx = 2000.0, fy = 2010.0, cx = 2000.0, cy = 1500.0).toOutput(4000, 3000, 1000, 750)
        assertEquals(Intrinsics(500.0, 502.5, 500.0, 375.0), k)
    }

    @Test
    fun `a wider output keeps the full width and loses the top and bottom`() {
        // 4:3の受光面から16:9を出すと、上下が切り取られる
        val k = Intrinsics(2000.0, 2000.0, 2010.0, 1520.0).toOutput(4000, 3000, 1280, 720)
        val scale = 1280.0 / 4000
        assertEquals(2000 * scale, k.fx, 1e-9)
        assertEquals(2010 * scale, k.cx, 1e-9)
        assertEquals((1520 - (3000 - 2250) / 2) * scale, k.cy, 1e-9)
    }

    @Test
    fun `a taller output keeps the full height and loses the sides`() {
        val k = Intrinsics(2000.0, 2000.0, 2010.0, 1520.0).toOutput(4000, 3000, 750, 750)
        val scale = 750.0 / 3000
        assertEquals((2010 - 500) * scale, k.cx, 1e-9)
        assertEquals(1520 * scale, k.cy, 1e-9)
    }

    @Test
    fun `a depth image shows the whole camera image, squeezed in each direction`() {
        // 深度画像は切り取りではない。縦横比が違えば、縦と横の倍率も違う
        val k = Intrinsics(1500.0, 1500.0, 960.0, 540.0).stretched(1920, 1080, 160, 120)
        assertEquals(1500.0 / 12, k.fx, 1e-9)
        assertEquals(1500.0 / 9, k.fy, 1e-9)
        assertEquals(80.0, k.cx, 1e-9)
        assertEquals(60.0, k.cy, 1e-9)
    }

    @Test
    fun `distortion is reordered from Android to OpenCV`() {
        // Android: k1 k2 k3 p1 p2 → plumb_bob: k1 k2 p1 p2 k3
        val calibration = deviceCalibration(
            floatArrayOf(2000f, 2000f, 2000f, 1500f, 0f), floatArrayOf(1f, 2f, 3f, 4f, 5f), 4000, 3000, 4000, 3000)!!
        assertEquals("plumb_bob", calibration.distortionModel)
        assertArrayEquals(doubleArrayOf(1.0, 2.0, 4.0, 5.0, 3.0), calibration.d)
    }

    @Test
    fun `a device without calibration gives none`() {
        assertNull(deviceCalibration(null, null, 4000, 3000, 1280, 720))
        assertNull(deviceCalibration(FloatArray(5), null, 4000, 3000, 1280, 720)) // 0埋めで返す機種がある
    }

    @Test
    fun `camera info has the usual matrices`() {
        val info = CameraCalibration(1280, 720, "plumb_bob", DoubleArray(5), Intrinsics(600.0, 601.0, 640.0, 360.0))
            .toCameraInfo(header, 1280, 720)
        assertArrayEquals(doubleArrayOf(600.0, 0.0, 640.0, 0.0, 601.0, 360.0, 0.0, 0.0, 1.0), info.k)
        assertArrayEquals(doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0), info.r)
        assertArrayEquals(
            doubleArrayOf(600.0, 0.0, 640.0, 0.0, 0.0, 601.0, 360.0, 0.0, 0.0, 0.0, 1.0, 0.0), info.p)
        assertEquals(listOf(1280, 720), listOf(info.width, info.height))
    }

    @Test
    fun `a calibration made at another size is scaled and another shape is refused`() {
        val calibration = CameraCalibration(1280, 720, "plumb_bob", DoubleArray(5), Intrinsics(600.0, 600.0, 640.0, 360.0))
        assertEquals(300.0, calibration.toCameraInfo(header, 640, 360).k[0])
        assertThrows(SensorUnavailable::class.java) { calibration.toCameraInfo(header, 640, 480) }
    }

    @Test
    fun `an uncalibrated camera is marked by a zero matrix`() {
        val info = uncalibratedCameraInfo(header, 640, 480)
        assertEquals(0.0, info.k.sum() + info.p.sum())
        assertEquals(listOf(640, 480), listOf(info.width, info.height))
    }
}
