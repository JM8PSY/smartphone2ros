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
    // 1バイトずつByteBufferから読むと遅いので、行ごとに配列へ写してから並べ替える
    val vBytes = ByteArray((width / 2 - 1) * v.pixelStride + 1)
    val uBytes = ByteArray((width / 2 - 1) * u.pixelStride + 1)
    val vBuffer = v.buffer.duplicate()
    val uBuffer = u.buffer.duplicate()
    var position = width * height
    for (row in 0 until height / 2) {
        vBuffer.position(row * v.rowStride)
        vBuffer.get(vBytes)
        uBuffer.position(row * u.rowStride)
        uBuffer.get(uBytes)
        for (column in 0 until width / 2) {
            out[position++] = vBytes[column * v.pixelStride]
            out[position++] = uBytes[column * u.pixelStride]
        }
    }
    return out
}
