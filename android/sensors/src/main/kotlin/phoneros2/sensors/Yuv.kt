package phoneros2.sensors

import java.nio.ByteBuffer

class YuvPlane(val buffer: ByteBuffer, val rowStride: Int, val pixelStride: Int)

/** Camera2のYUV_420_888を、YuvImageが受け付けるNV21（Yの後にV、Uが交互）に詰め直す。 */
fun yuv420ToNv21(width: Int, height: Int, y: YuvPlane, u: YuvPlane, v: YuvPlane): ByteArray {
    val out = ByteArray(width * height * 3 / 2)
    val luma = y.buffer.duplicate()
    for (row in 0 until height) {
        luma.position(row * y.rowStride)
        luma.get(out, row * width, width) // Yのピクセル間隔は、必ず1と決まっている
    }
    var position = width * height
    for (row in 0 until height / 2) {
        for (column in 0 until width / 2) {
            out[position++] = v.buffer.get(row * v.rowStride + column * v.pixelStride)
            out[position++] = u.buffer.get(row * u.rowStride + column * u.pixelStride)
        }
    }
    return out
}
