package phoneros2.sensors

import phoneros2.cdr.Header
import phoneros2.cdr.NavSatFix
import phoneros2.cdr.TwistWithCovariance
import phoneros2.cdr.TwistWithCovarianceStamped
import phoneros2.cdr.Vector3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

/** 測位1回分。端末が教えてくれなかった項目はnull。精度はどれも68%信頼区間。 */
data class GnssReading(
    val latitude: Double,
    val longitude: Double,
    /** WGS84楕円体からの高さ。 */
    val altitude: Double?,
    val horizontalAccuracy: Double?,
    val verticalAccuracy: Double?,
    val speed: Double?,
    /** 北を0、東を90とする向き。 */
    val bearingDegrees: Double?,
    val speedAccuracy: Double?,
)

private const val STATUS_FIX = 0
private const val COVARIANCE_UNKNOWN = 0
private const val COVARIANCE_APPROXIMATED = 1

/** 測っていない軸に入れる、十分に大きな分散。 */
private const val UNKNOWN_VARIANCE = 1e6

/** 2次元の68%半径を、1軸の標準偏差で割った値。 */
private val RADIUS_PER_SIGMA = sqrt(-2 * ln(1 - 0.68))

/** [service]はNavSatStatusのSERVICE_*のビット和。 */
fun GnssReading.toNavSatFix(header: Header, service: Int): NavSatFix {
    val covariance = DoubleArray(9)
    if (horizontalAccuracy != null) {
        val horizontal = square(horizontalAccuracy / RADIUS_PER_SIGMA)
        covariance[0] = horizontal
        covariance[4] = horizontal
        covariance[8] = if (altitude != null && verticalAccuracy != null) square(verticalAccuracy) else UNKNOWN_VARIANCE
    }
    return NavSatFix(
        header, STATUS_FIX, service, latitude, longitude, altitude ?: Double.NaN, covariance,
        if (horizontalAccuracy != null) COVARIANCE_APPROXIMATED else COVARIANCE_UNKNOWN)
}

/** 水平の対地速度。xが東、yが北。上下と回転は測れない。速度が分からなければnull。 */
fun GnssReading.toTwist(header: Header): TwistWithCovarianceStamped? {
    if (speed == null) return null
    val bearing = Math.toRadians(bearingDegrees ?: if (speed == 0.0) 0.0 else return null)
    val covariance = DoubleArray(36)
    for (axis in 0 until 6) covariance[axis * 7] = UNKNOWN_VARIANCE
    if (speedAccuracy != null) {
        covariance[0] = square(speedAccuracy)
        covariance[7] = square(speedAccuracy)
    }
    return TwistWithCovarianceStamped(
        header, TwistWithCovariance(Vector3(speed * sin(bearing), speed * cos(bearing), 0.0), Vector3.ZERO, covariance))
}

/** 機種が返した時刻（起動からのナノ秒）。ないか、今と大きく違えば、今の時刻を使う。 */
fun plausibleElapsed(reported: Long?, now: Long): Long =
    if (reported != null && abs(now - reported) < MAX_REPORT_AGE_NANOS) reported else now

private const val MAX_REPORT_AGE_NANOS = 10_000_000_000L

private fun square(value: Double) = value * value
