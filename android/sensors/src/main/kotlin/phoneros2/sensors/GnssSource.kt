package phoneros2.sensors

import android.Manifest
import android.annotation.SuppressLint
import android.location.GnssMeasurementsEvent
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.SystemClock
import phoneros2.cdr.GnssMeasurementMsg
import phoneros2.cdr.GnssRaw
import phoneros2.cdr.Header
import phoneros2.cdr.NavSatFix
import phoneros2.cdr.TwistWithCovarianceStamped
import phoneros2.ros.Qos

/**
 * `gnss/fix`と`gnss/vel`。Wi-Fiなどを混ぜた推定値ではなく、GNSSだけの測位を使う。
 * [raw]なら、衛星ごとの生の測定値も`gnss/raw`に出す。
 */
@SuppressLint("MissingPermission") // 最初に確かめている
class GnssSource(private val env: SensorEnvironment, rateHz: Double, raw: Boolean) : AutoCloseable {
    init {
        env.requirePermission(Manifest.permission.ACCESS_FINE_LOCATION, "GNSS")
    }

    private val manager = env.context.getSystemService(LocationManager::class.java)
    private val fix = env.link.publisher<NavSatFix>("gnss/fix", NavSatFix.TYPE, Qos.SENSOR_DATA, queueSize = 5)
    private val velocity = env.link.publisher<TwistWithCovarianceStamped>(
        "gnss/vel", TwistWithCovarianceStamped.TYPE, Qos.SENSOR_DATA, queueSize = 5)
    private val rawPublisher =
        if (raw) env.link.publisher<GnssRaw>("gnss/raw", GnssRaw.TYPE, Qos.SENSOR_DATA, queueSize = 5) else null
    private val thread = SensorThread("gnss")
    private var service = SERVICE_GPS // センサのスレッドだけが触る

    private val locations = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            val header = env.header(location.elapsedRealtimeNanos, "gnss_link")
            val reading = location.toReading()
            fix.publish(reading.toNavSatFix(header, service))
            reading.toTwist(header)?.let(velocity::publish)
        }

        // 端末の設定で位置情報を切ったり入れたりしても、登録は残っているので何もしなくてよい
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit
    }

    private val satellites = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            service = (0 until status.satelliteCount).filter(status::usedInFix)
                .fold(0) { bits, i -> bits or serviceOf(status.getConstellationType(i)) }
                .takeIf { it != 0 } ?: SERVICE_GPS
        }
    }

    private val measurements = object : GnssMeasurementsEvent.Callback() {
        override fun onGnssMeasurementsReceived(event: GnssMeasurementsEvent) {
            val clock = event.clock
            val reported = if (clock.hasElapsedRealtimeNanos()) clock.elapsedRealtimeNanos else null
            val elapsed = plausibleElapsed(reported, SystemClock.elapsedRealtimeNanos())
            rawPublisher?.publish(event.toMessage(env.header(elapsed, "gnss_link")))
        }
    }

    init {
        if (LocationManager.GPS_PROVIDER !in manager.allProviders) {
            close()
            throw SensorUnavailable("GNSS：受信機がありません")
        }
        manager.registerGnssStatusCallback(satellites, thread.handler)
        if (raw && !manager.registerGnssMeasurementsCallback(measurements, thread.handler)) {
            env.notice("gnss", "GNSS：この端末は生の測定値を出せません")
        }
        manager.requestLocationUpdates(
            LocationManager.GPS_PROVIDER, (1000 / rateHz).toLong(), 0f, locations, thread.handler.looper)
    }

    override fun close() {
        manager.removeUpdates(locations)
        manager.unregisterGnssStatusCallback(satellites)
        manager.unregisterGnssMeasurementsCallback(measurements)
        thread.close()
        fix.close()
        velocity.close()
        rawPublisher?.close()
    }
}

private fun GnssMeasurementsEvent.toMessage(header: Header) = GnssRaw(
    header, clock.timeNanos,
    fullBiasNs = if (clock.hasFullBiasNanos()) clock.fullBiasNanos else 0,
    biasNs = if (clock.hasBiasNanos()) clock.biasNanos else 0.0,
    driftNsps = if (clock.hasDriftNanosPerSecond()) clock.driftNanosPerSecond else Double.NaN,
    hardwareClockDiscontinuityCount = clock.hardwareClockDiscontinuityCount,
    measurements = measurements.map {
        GnssMeasurementMsg(
            it.constellationType, it.svid, it.state, it.receivedSvTimeNanos, it.receivedSvTimeUncertaintyNanos,
            it.timeOffsetNanos, it.cn0DbHz, it.pseudorangeRateMetersPerSecond, it.pseudorangeRateUncertaintyMetersPerSecond,
            it.accumulatedDeltaRangeState, it.accumulatedDeltaRangeMeters, it.accumulatedDeltaRangeUncertaintyMeters,
            if (it.hasCarrierFrequencyHz()) it.carrierFrequencyHz.toDouble() else Double.NaN, it.multipathIndicator)
    })

private const val SERVICE_GPS = 1

/** NavSatStatusのSERVICE_*。 */
private fun serviceOf(constellation: Int): Int = when (constellation) {
    GnssStatus.CONSTELLATION_GPS, GnssStatus.CONSTELLATION_QZSS, GnssStatus.CONSTELLATION_SBAS -> SERVICE_GPS
    GnssStatus.CONSTELLATION_GLONASS -> 2
    GnssStatus.CONSTELLATION_BEIDOU -> 4
    GnssStatus.CONSTELLATION_GALILEO -> 8
    else -> 0
}

private fun Location.toReading() = GnssReading(
    latitude = latitude,
    longitude = longitude,
    altitude = altitude.takeIf { hasAltitude() },
    horizontalAccuracy = accuracy.toDouble().takeIf { hasAccuracy() },
    verticalAccuracy = verticalAccuracyMeters.toDouble().takeIf { hasVerticalAccuracy() },
    speed = speed.toDouble().takeIf { hasSpeed() },
    bearingDegrees = bearing.toDouble().takeIf { hasBearing() },
    speedAccuracy = speedAccuracyMetersPerSecond.toDouble().takeIf { hasSpeedAccuracy() })
