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

/** YUV_420_888の画像を、ソフトウェアでJPEGにする。 */
internal fun Image.compressToJpeg(quality: Int): ByteArray {
    val (y, u, v) = planes.map { YuvPlane(it.buffer, it.rowStride, it.pixelStride) }
    val nv21 = yuv420ToNv21(width, height, y, u, v)
    val out = ByteArrayOutputStream(nv21.size / 4)
    YuvImage(nv21, ImageFormat.NV21, width, height, null).compressToJpeg(Rect(0, 0, width, height), quality, out)
    return out.toByteArray()
}
