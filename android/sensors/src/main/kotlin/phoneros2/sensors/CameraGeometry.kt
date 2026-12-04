package phoneros2.sensors

import phoneros2.cdr.CameraInfo
import phoneros2.cdr.Header
import kotlin.math.abs

/** ピンホールモデルの内部パラメータ（ピクセル）。 */
data class Intrinsics(val fx: Double, val fy: Double, val cx: Double, val cy: Double) {
    /**
     * 受光面全体（[arrayWidth]x[arrayHeight]）での値を、[width]x[height]の出力での値に直す。
     * 縦横比が違うとき、Camera2は受光面の中央を、出力と同じ縦横比でできるだけ大きく切り出す。
     */
    fun toOutput(arrayWidth: Int, arrayHeight: Int, width: Int, height: Int): Intrinsics {
        val scale = maxOf(width.toDouble() / arrayWidth, height.toDouble() / arrayHeight)
        val left = (arrayWidth - width / scale) / 2
        val top = (arrayHeight - height / scale) / 2
        return Intrinsics(fx * scale, fy * scale, (cx - left) * scale, (cy - top) * scale)
    }
}

/**
 * 画像全体を、縦横別々の倍率で[width]x[height]に縮めたときの値に直す。
 * ARCoreの深度画像はこの形で、カメラ画像と縦横比が違うことがある。
 */
fun Intrinsics.stretched(fromWidth: Int, fromHeight: Int, width: Int, height: Int): Intrinsics {
    val x = width.toDouble() / fromWidth
    val y = height.toDouble() / fromHeight
    return Intrinsics(fx * x, fy * y, cx * x, cy * y)
}

/** ある解像度で得られた校正値。[d]の並びはOpenCV（`plumb_bob`ならk1、k2、p1、p2、k3）。 */
class CameraCalibration(
    val width: Int, val height: Int, val distortionModel: String, val d: DoubleArray, val intrinsics: Intrinsics,
) {
    /** 違う解像度でも、縦横比が同じなら換算できる。違えば[SensorUnavailable]。 */
    fun toCameraInfo(header: Header, outputWidth: Int, outputHeight: Int): CameraInfo {
        if (abs(width.toDouble() / height - outputWidth.toDouble() / outputHeight) > 0.01) {
            throw SensorUnavailable("カメラ：校正値は${width}x${height}用で、${outputWidth}x${outputHeight}には使えません")
        }
        val (fx, fy, cx, cy) = intrinsics.toOutput(width, height, outputWidth, outputHeight)
        return CameraInfo(
            header, outputHeight, outputWidth, distortionModel, d,
            k = doubleArrayOf(fx, 0.0, cx, 0.0, fy, cy, 0.0, 0.0, 1.0),
            r = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0),
            p = doubleArrayOf(fx, 0.0, cx, 0.0, 0.0, fy, cy, 0.0, 0.0, 0.0, 1.0, 0.0))
    }
}

/** 校正していないカメラ。Kを0で埋めるのが、msgの決まり。 */
fun uncalibratedCameraInfo(header: Header, width: Int, height: Int) =
    CameraInfo(header, height, width, "", DoubleArray(0), DoubleArray(9), DoubleArray(9), DoubleArray(12))

/**
 * 端末に書き込まれた校正値を、出力解像度での値に直す。なければnull。
 *
 * [intrinsic]はLENS_INTRINSIC_CALIBRATION（fx、fy、cx、cy、s）、[distortion]はLENS_DISTORTION（k1、k2、k3、p1、p2）。
 * 歪みの係数が取れなければ、0（歪みなし）とする。
 */
fun deviceCalibration(
    intrinsic: FloatArray?, distortion: FloatArray?, arrayWidth: Int, arrayHeight: Int, width: Int, height: Int,
): CameraCalibration? {
    if (intrinsic == null || intrinsic[0] <= 0f) return null
    val onArray = Intrinsics(
        intrinsic[0].toDouble(), intrinsic[1].toDouble(), intrinsic[2].toDouble(), intrinsic[3].toDouble())
    val d = distortion?.map { it.toDouble() } ?: List(5) { 0.0 }
    return CameraCalibration(
        width, height, "plumb_bob", doubleArrayOf(d[0], d[1], d[3], d[4], d[2]),
        onArray.toOutput(arrayWidth, arrayHeight, width, height))
}
