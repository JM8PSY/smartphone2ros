package phoneros2.sensors

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer

class YuvTest {
    private fun buffer(vararg bytes: Int) = ByteBuffer.wrap(bytes.map(Int::toByte).toByteArray())
    private val expected = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, /* VUVU */ 21, 11, 22, 12)

    @Test
    fun `packed planes without padding`() {
        val nv21 = yuv420ToNv21(
            4, 2, YuvPlane(buffer(1, 2, 3, 4, 5, 6, 7, 8), 4, 1),
            YuvPlane(buffer(11, 12), 2, 1), YuvPlane(buffer(21, 22), 2, 1))
        assertArrayEquals(expected, nv21)
    }

    @Test
    fun `row padding and interleaved chroma are skipped`() {
        // 行末に詰め物があり、UとVが交互に並ぶ。最後の行の詰め物は省かれていることがある
        val nv21 = yuv420ToNv21(
            4, 2, YuvPlane(buffer(1, 2, 3, 4, 0, 0, 5, 6, 7, 8), 6, 1),
            YuvPlane(buffer(11, 21, 12), 6, 2), YuvPlane(buffer(21, 12, 22), 6, 2))
        assertArrayEquals(expected, nv21)
    }
}
