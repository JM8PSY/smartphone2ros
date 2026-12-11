package phoneros2.sensors

import kotlin.math.abs
import kotlin.math.atan2

enum class LensFacing { BACK, FRONT }
enum class LensChoice { ULTRA_WIDE, MAIN, FRONT }

/** [id]は開くカメラ。[physicalId]があれば、その中の1つのレンズだけを使う。長さの単位はミリメートル。 */
data class LensInfo(
    val id: String, val physicalId: String?, val facing: LensFacing, val focalLength: Float, val sensorWidth: Float,
) {
    val horizontalFov: Double get() = Math.toDegrees(2 * atan2(sensorWidth / 2.0, focalLength.toDouble()))
}

/** [lenses]は、システムが返した順に並べておく。 */
fun chooseLens(lenses: List<LensInfo>, choice: LensChoice): LensInfo? {
    val back = lenses.filter { it.facing == LensFacing.BACK }
    return when (choice) {
        LensChoice.FRONT -> lenses.firstOrNull { it.facing == LensFacing.FRONT }
        LensChoice.MAIN -> back.firstOrNull { it.physicalId == null }
        LensChoice.ULTRA_WIDE -> back.maxByOrNull { it.horizontalFov }
    }
}

/** [target]に届くもののうち、できるだけ遅く、できるだけ一定のもの。 */
fun chooseFpsRange(ranges: List<Pair<Int, Int>>, target: Double): Pair<Int, Int> =
    ranges.filter { it.second >= target }.minWithOrNull(compareBy({ it.second }, { -it.first }))
        ?: ranges.maxWith(compareBy({ it.second }, { it.first }))

/**
 * JPEGの作り方がautoのとき、ハードウェアを使うか。1枚作る時間（[jpegFrameNanos]）が間に合い、次のどちらかのとき。
 * - ハードウェアのJPEGで出せる一番近い大きさ（[jpeg]）が、YUVで出せる一番近い大きさ（[yuv]）と同じくらい頼んだ大きさに近い
 * - ソフトウェアでは間に合わない（[SOFTWARE_JPEG_PIXELS_PER_SECOND]を超える）
 * 端末によっては、ハードウェアのJPEGに小さい大きさがなく、640x480を頼んでも1920x1440になる（通信量が約30倍）。
 */
fun preferHardwareJpeg(
    jpeg: Pair<Int, Int>, yuv: Pair<Int, Int>, width: Int, height: Int, jpegFrameNanos: Long, rateHz: Double,
): Boolean {
    if (jpegFrameNanos > 1e9 / rateHz) return false
    if (yuv.first.toDouble() * yuv.second * rateHz > SOFTWARE_JPEG_PIXELS_PER_SECOND) return true
    return chooseSize(listOf(jpeg, yuv), width, height) == jpeg
}

/** ソフトウェアでJPEGを作れる速さの目安（1秒あたりの画素）。Pixel 7aで、1280x720・30Hzが1コアほどで間に合った。 */
const val SOFTWARE_JPEG_PIXELS_PER_SECOND = 1280.0 * 720 * 30

/** 縦横比が同じもののうち、一番近い大きさ。同じ縦横比がなければ、単に近いもの。 */
fun chooseSize(sizes: List<Pair<Int, Int>>, width: Int, height: Int): Pair<Int, Int> {
    val sameShape = sizes.filter { abs(it.first.toDouble() / it.second - width.toDouble() / height) < 0.02 }
    return sameShape.ifEmpty { sizes }.minBy { abs(it.first * it.second - width * height) }
}
