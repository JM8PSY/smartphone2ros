package phoneros2.sensors

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class CameraChoiceTest {
    private fun lens(id: String, physical: String?, facing: LensFacing, focal: Float, width: Float) =
        LensInfo(id, physical, facing, focal, width)

    // Pixelのように、メインと超広角を1つの論理カメラにまとめている機種
    private val logicalMain = lens("0", null, LensFacing.BACK, 5.43f, 7.4f)
    private val physicalMain = lens("0", "2", LensFacing.BACK, 5.43f, 7.4f)
    private val physicalUltraWide = lens("0", "3", LensFacing.BACK, 1.95f, 5.6f)
    private val front = lens("1", null, LensFacing.FRONT, 2.5f, 4.5f)
    private val all = listOf(logicalMain, physicalMain, physicalUltraWide, front)

    @Test
    fun `picks the widest back lens even when it is hidden inside a logical camera`() {
        assertEquals(physicalUltraWide, chooseLens(all, LensChoice.ULTRA_WIDE))
    }

    @Test
    fun `main is the camera the system puts first`() {
        assertEquals(logicalMain, chooseLens(all, LensChoice.MAIN))
        assertEquals(front, chooseLens(all, LensChoice.FRONT))
    }

    @Test
    fun `a phone with one back camera uses it for both`() {
        assertEquals(logicalMain, chooseLens(listOf(front, logicalMain), LensChoice.ULTRA_WIDE))
        assertNull(chooseLens(listOf(front), LensChoice.MAIN))
    }

    @Test
    fun `frame rate range is the steadiest one that reaches the target`() {
        val ranges = listOf(15 to 15, 7 to 30, 15 to 30, 24 to 24, 30 to 30, 60 to 60)
        assertEquals(15 to 15, chooseFpsRange(ranges, 15.0))
        assertEquals(30 to 30, chooseFpsRange(ranges, 30.0))
        assertEquals(24 to 24, chooseFpsRange(ranges, 20.0))
        assertEquals(60 to 60, chooseFpsRange(ranges, 120.0)) // 届かなければ一番速いもの
        assertEquals(15 to 30, chooseFpsRange(listOf(7 to 30, 15 to 30), 15.0))
    }

    @Test
    fun `auto uses the hardware JPEG only when it is fast enough and can make the requested size`() {
        val ms = 1_000_000L
        // Pixel 7aのメインとインカメラは、JPEGを1920x1080より小さく出せない（YUVなら176x144から）
        assertEquals(false, preferHardwareJpeg(jpeg = 1920 to 1440, yuv = 640 to 480, 640, 480, 16 * ms, 30.0))
        assertEquals(true, preferHardwareJpeg(jpeg = 1280 to 720, yuv = 1280 to 720, 1280, 720, 16 * ms, 30.0))
        assertEquals(false, preferHardwareJpeg(jpeg = 1280 to 720, yuv = 1280 to 720, 1280, 720, 50 * ms, 30.0))
        // ソフトウェアで間に合わない大きさとレートなら、大きくてもハードウェアにする（1280x720・30Hzで1コアほど）
        assertEquals(true, preferHardwareJpeg(jpeg = 1920 to 1080, yuv = 1280 to 720, 1280, 720, 16 * ms, 60.0))
        assertEquals(true, preferHardwareJpeg(jpeg = 1920 to 1440, yuv = 1600 to 1200, 1600, 1200, 30 * ms, 30.0))
        // どちらも頼んだ大きさを出せないなら、近さが同じなのでハードウェアにする
        assertEquals(true, preferHardwareJpeg(jpeg = 1280 to 960, yuv = 1280 to 960, 1000, 750, 16 * ms, 15.0))
    }

    @Test
    fun `size is the requested one or the nearest with the same shape`() {
        val sizes = listOf(4000 to 3000, 1920 to 1080, 1280 to 720, 640 to 480, 320 to 240)
        assertEquals(1280 to 720, chooseSize(sizes, 1280, 720))
        assertEquals(1280 to 720, chooseSize(sizes, 1290, 725))
        assertEquals(640 to 480, chooseSize(sizes, 800, 600))
        assertEquals(1920 to 1080, chooseSize(sizes, 1800, 1012))
    }
}
