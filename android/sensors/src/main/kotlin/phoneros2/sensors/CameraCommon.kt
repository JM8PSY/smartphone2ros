package phoneros2.sensors

import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.media.Image
import android.os.SystemClock
import java.io.ByteArrayOutputStream

/** 動いているカメラに、外から頼めること。どのスレッドからも呼べる。 */
interface CameraControl {
    /** 画像を送る頻度を変える。熱くなったときに下げるために使う。 */
    fun setRate(hz: Double)
    fun setTorch(on: Boolean)
}

/** カメラの時刻（SENSOR_TIMESTAMP）の基準は機種によって違う。elapsedRealtimeにそろえる。 */
internal class CameraTimeBase(traits: CameraCharacteristics) {
    private val realtime =
        traits[CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE] == CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME

    /** REALTIMEでなければ、スリープ中は止まる時計（System.nanoTimeと同じ）とみなす。 */
    fun elapsedNanos(sensorTimestamp: Long): Long =
        if (realtime) sensorTimestamp else sensorTimestamp + SystemClock.elapsedRealtimeNanos() - System.nanoTime()
}

/** 詰め直したYUV画像。もとの画像を閉じた後でも、別のスレッドでも圧縮できる。 */
internal class Nv21Image(private val data: ByteArray, private val width: Int, private val height: Int) {
    /** ソフトウェアでJPEGにする。 */
    fun toJpeg(quality: Int): ByteArray {
        val out = ByteArrayOutputStream(data.size / 4)
        YuvImage(data, ImageFormat.NV21, width, height, null).compressToJpeg(Rect(0, 0, width, height), quality, out)
        return out.toByteArray()
    }
}

/** YUV_420_888の画像を詰め直す。圧縮よりずっと速い。 */
internal fun Image.toNv21(): Nv21Image {
    val (y, u, v) = planes.map { YuvPlane(it.buffer, it.rowStride, it.pixelStride) }
    return Nv21Image(yuv420ToNv21(width, height, y, u, v), width, height)
}
