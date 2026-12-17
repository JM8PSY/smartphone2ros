package phoneros2.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import phoneros2.sensors.JpegEncoder
import phoneros2.sensors.LensChoice

class SettingsTest {
    private val valid = Settings(router = "tcp/192.168.1.10:7447", deviceName = "pixel7a")

    @Test
    fun `namespace follows the device name unless it is set`() {
        assertEquals("/phone/pixel7a", valid.effectiveNamespace)
        assertEquals("/robot1", valid.copy(namespace = "/robot1").effectiveNamespace)
    }

    @Test
    fun `accepts the routers people actually use`() {
        listOf("tcp/192.168.1.10:7447", "tcp/my-pc.tailnet.ts.net:7447", "tcp/[fd7a:115c::1]:7447", "udp/10.0.0.1:7447")
            .forEach { assertEquals(emptyList<String>(), valid.copy(router = it).problems(), it) }
    }

    @Test
    fun `explains what is wrong`() {
        listOf("", "192.168.1.10", "tcp/192.168.1.10", "tcp/a b:7447", "tcp/x:7447\"]}", "tcp/x:99999", "tcp/999.1.1.1:7447",
            "tcp/10.0.0:7447", "tcp/010.001.1.1:7447").forEach {
            assertTrue(valid.copy(router = it).problems().single().contains("ルータ"), it)
        }
        assertTrue(valid.copy(domainId = 233).problems().single().contains("domain"))
        assertTrue(valid.copy(deviceName = "7a").problems().single().contains("端末名"))
        assertTrue(valid.copy(namespace = "robot").problems().single().contains("名前空間"))
    }

    @Test
    fun `survives a round trip and ignores keys from a newer version`() {
        assertEquals(valid, Settings.fromJson(valid.toJson()))
        assertEquals(valid, Settings.fromJson("""{"router":"tcp/192.168.1.10:7447","deviceName":"pixel7a","future":1}"""))
    }

    @Test
    fun `says which value could not be read`() {
        val reason = Settings().mergeResult("""{"camera": {"lens": "telephoto"}}""").exceptionOrNull()?.message.orEmpty()
        assertTrue("telephoto" in reason, reason)
    }

    @Test
    fun `names keys this version does not know, so a typo from a script is not silently ignored`() {
        val settings = Settings()
        assertEquals(listOf("imuRate", "camera.widht"), settings.unknownKeys("""{"imuRate": 50, "camera": {"widht": 640, "height": 480}}"""))
        // 既定でnullの項目の中も確かめる
        assertEquals(listOf("camera.pose.pich"), settings.unknownKeys("""{"camera": {"pose": {"yaw": 90, "pich": -90}}}"""))
        assertEquals(emptyList<String>(), settings.unknownKeys("""{"camera": {"width": 640, "calibration": {"k": []}}, "router": "tcp/1.2.3.4:7447"}"""))
    }

    @Test
    fun `partial JSON only changes what it mentions`() {
        val current = valid.copy(gnss = SensorConfig(false, 5.0))
        val merged = current.merge("""{"domainId":7,"imu":{"rateHz":100}}""")!!
        assertEquals(current.copy(domainId = 7, imu = SensorConfig(true, 100.0)), merged)
    }

    @Test
    fun `auto start is off unless it is asked for, and travels in the settings JSON`() {
        assertEquals(false, Settings().autoStart)
        assertEquals(true, valid.merge("""{"autoStart":true}""")!!.autoStart)
        assertEquals(valid.copy(autoStart = true), Settings.fromJson(valid.copy(autoStart = true).toJson()))
        assertEquals(emptyList<String>(), valid.copy(autoStart = true).problems())
    }

    @Test
    fun `rates must be possible`() {
        assertTrue(valid.copy(imu = SensorConfig(true, 0.0)).problems().single().contains("IMU"))
        assertTrue(valid.copy(imu = SensorConfig(true, 5000.0)).problems().single().contains("IMU"))
        assertEquals(emptyList<String>(), valid.copy(imu = SensorConfig(false, 0.0)).problems())
    }

    @Test
    fun `camera settings use readable names and check their ranges`() {
        val camera = valid.merge("""{"camera":{"lens":"main","width":640,"height":480,"encoder":"software"}}""")!!.camera
        assertEquals(CameraConfig(lens = LensChoice.MAIN, width = 640, height = 480, encoder = JpegEncoder.SOFTWARE), camera)
        assertNull(valid.merge("""{"camera":{"lens":"fisheye"}}"""))
        assertTrue(valid.copy(camera = CameraConfig(jpegQuality = 0)).problems().single().contains("JPEG"))
        assertTrue(valid.copy(camera = CameraConfig(rateHz = 0.0)).problems().single().contains("カメラ"))
    }

    @Test
    fun `a calibration from the PC can be loaded, and a broken one is explained`() {
        val calibration = """{"width":640,"height":480,"distortionModel":"plumb_bob","d":[0.1,0,0,0,0],
            "k":[500,0,320,0,501,240,0,0,1]}"""
        val loaded = valid.merge("""{"camera":{"calibration":$calibration}}""")!!
        assertEquals(emptyList<String>(), loaded.problems())
        assertEquals(501.0, loaded.camera.calibration!!.toCalibration().intrinsics.fy)
        assertEquals(loaded, Settings.fromJson(loaded.toJson()))
        assertTrue(valid.merge("""{"camera":{"calibration":${calibration.replace(",240,0,0,1", "")}}}""")!!
            .problems().single().contains("校正値"))
        // 明示的にnullを渡せば、消せる
        assertNull(loaded.merge("""{"camera":{"calibration":null}}""")!!.camera.calibration)
    }

    @Test
    fun `broken JSON is null, not a crash`() {
        assertNull(Settings.fromJson("{"))
        assertNull(Settings.fromJson("""{"domainId":"x"}"""))
    }

    @Test
    fun `device name is derived from the model`() {
        assertEquals("pixel7a", deviceNameFromModel("Pixel 7a"))
        assertEquals("sm_s918b", deviceNameFromModel("SM-S918B"))
        assertEquals("sdk_gphone64_x86_64", deviceNameFromModel("sdk_gphone64__x86_64_"))
        assertEquals("phone_2201117ty", deviceNameFromModel("2201117TY"))
        assertEquals("phone", deviceNameFromModel("日本"))
    }
}
