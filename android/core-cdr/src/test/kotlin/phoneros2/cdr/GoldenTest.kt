package phoneros2.cdr

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import java.io.File

/** goldenのmessageの値からメッセージを組み、キャプチャしたペイロードとバイト単位で比べる。 */
class GoldenTest {
    @ParameterizedTest
    @MethodSource("names")
    fun `serializes to exactly the captured payload`(name: String) {
        val golden = Golden(name)
        val message = builders.getValue(name)(golden.message)
        assertEquals(golden.payload, message.toPayload().toHexString())
    }

    @ParameterizedTest
    @MethodSource("names")
    fun `type name and hash match the captured key`(name: String) {
        val golden = Golden(name)
        val type = builders.getValue(name)(golden.message).type
        assertEquals(golden.rosType, type.name)
        assertEquals(golden.key.split("/").takeLast(2), listOf(type.ddsName, type.hash))
    }

    @Test
    fun `every golden file is covered`() {
        val files = File(checkNotNull(GoldenTest::class.java.getResource("/golden")).toURI())
            .listFiles { f -> f.extension == "json" }!!.map { it.nameWithoutExtension }
        assertEquals(files.toSortedSet(), builders.keys.toSortedSet())
    }

    companion object {
        private val builders: Map<String, (JsonObject) -> RosMessage> = mapOf(
            "talker_string" to { m -> StringMsg(m.text("data")) },
            "string" to { m -> StringMsg(m.text("data")) },
            "header" to { m -> m.toHeader() },
            "imu" to { m ->
                Imu(
                    m.header(),
                    m.obj("orientation").toQuaternion(), m.doubles("orientation_covariance"),
                    m.obj("angular_velocity").toVector3(), m.doubles("angular_velocity_covariance"),
                    m.obj("linear_acceleration").toVector3(), m.doubles("linear_acceleration_covariance"))
            },
            "nav_sat_fix" to { m ->
                NavSatFix(
                    m.header(), m.obj("status").int("status"), m.obj("status").int("service"),
                    m.double("latitude"), m.double("longitude"), m.double("altitude"),
                    m.doubles("position_covariance"), m.int("position_covariance_type"))
            },
            "compressed_image" to { m -> CompressedImage(m.header(), m.text("format"), m.bytes("data")) },
            "tf_static" to { m ->
                TFMessage(m.array("transforms").map { it.jsonObject }.map {
                    TransformStamped(
                        it.header(), it.text("child_frame_id"),
                        it.obj("transform").obj("translation").toVector3(),
                        it.obj("transform").obj("rotation").toQuaternion())
                })
            },
            "magnetic_field" to { m ->
                MagneticField(m.header(), m.obj("magnetic_field").toVector3(), m.doubles("magnetic_field_covariance"))
            },
            "fluid_pressure" to { m -> FluidPressure(m.header(), m.double("fluid_pressure"), m.double("variance")) },
            "illuminance" to { m -> Illuminance(m.header(), m.double("illuminance"), m.double("variance")) },
            "twist_with_covariance_stamped" to { m ->
                TwistWithCovarianceStamped(m.header(), m.obj("twist").toTwistWithCovariance())
            },
            "camera_info" to { m ->
                val roi = m.obj("roi")
                CameraInfo(
                    m.header(), m.int("height"), m.int("width"), m.text("distortion_model"),
                    m.doubles("d"), m.doubles("k"), m.doubles("r"), m.doubles("p"),
                    m.int("binning_x"), m.int("binning_y"),
                    RegionOfInterest(
                        roi.int("x_offset"), roi.int("y_offset"), roi.int("height"), roi.int("width"),
                        roi.text("do_rectify").toBoolean()))
            },
            "battery_state" to { m ->
                BatteryState(
                    m.header(), m.float("voltage"), m.float("temperature"), m.float("current"), m.float("charge"),
                    m.float("capacity"), m.float("design_capacity"), m.float("percentage"),
                    m.int("power_supply_status"), m.int("power_supply_health"), m.int("power_supply_technology"),
                    m.text("present").toBoolean(), m.floats("cell_voltage"), m.floats("cell_temperature"),
                    m.text("location"), m.text("serial_number"))
            },
            "diagnostic_array" to { m ->
                DiagnosticArray(m.header(), m.array("status").map { it.jsonObject }.map { s ->
                    DiagnosticStatus(
                        DiagnosticStatus.Level.entries[s.text("level").single().code],
                        s.text("name"), s.text("message"), s.text("hardware_id"),
                        s.array("values").map { it.jsonObject }.map { it.text("key") to it.text("value") })
                })
            },
            "bool" to { m -> BoolMsg(m.text("data").toBoolean()) },
            "int32" to { m -> Int32Msg(m.int("data")) },
            "u_int8_multi_array" to { m ->
                UInt8MultiArray(
                    m.bytes("data"), m.obj("layout").int("data_offset"),
                    m.obj("layout").array("dim").map { it.jsonObject }
                        .map { MultiArrayDimension(it.text("label"), it.int("size"), it.int("stride")) })
            },
            "pose_stamped" to { m -> PoseStamped(m.header(), m.obj("pose").toPose()) },
            "odometry" to { m ->
                Odometry(
                    m.header(), m.text("child_frame_id"),
                    m.obj("pose").obj("pose").toPose(), m.obj("pose").doubles("covariance"),
                    m.obj("twist").toTwistWithCovariance())
            },
            "ble_scan" to { m ->
                BleScan(m.header(), m.array("devices").map { it.jsonObject }.map {
                    BleDevice(
                        it.obj("last_seen").toTime(), it.text("address"), it.text("name"), it.int("rssi"),
                        it.int("tx_power"), it.bytes("advertisement"))
                })
            },
            "wifi_scan" to { m ->
                WifiScan(m.header(), m.array("access_points").map { it.jsonObject }.map {
                    WifiAccessPoint(
                        it.obj("last_seen").toTime(), it.text("ssid"), it.text("bssid"), it.int("rssi"), it.int("frequency"))
                })
            },
            "gnss_raw" to { m ->
                GnssRaw(
                    m.header(), m.long("time_ns"), m.long("full_bias_ns"), m.double("bias_ns"), m.double("drift_nsps"),
                    m.int("hardware_clock_discontinuity_count"),
                    m.array("measurements").map { it.jsonObject }.map {
                        GnssMeasurementMsg(
                            it.int("constellation"), it.int("svid"), it.int("state"), it.long("received_sv_time_ns"),
                            it.long("received_sv_time_uncertainty_ns"), it.double("time_offset_ns"), it.double("cn0_dbhz"),
                            it.double("pseudorange_rate_mps"), it.double("pseudorange_rate_uncertainty_mps"),
                            it.int("accumulated_delta_range_state"), it.double("accumulated_delta_range_m"),
                            it.double("accumulated_delta_range_uncertainty_m"), it.double("carrier_frequency_hz"),
                            it.int("multipath_indicator"))
                    })
            },
            "image" to { m ->
                Image(m.header(), m.int("height"), m.int("width"), m.text("encoding"), m.int("step"), m.bytes("data"))
            },
        )

        @JvmStatic
        fun names() = builders.keys.toList()
    }
}
