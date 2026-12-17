package phoneros2.app

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import phoneros2.ros.RosNames
import phoneros2.ros.ZenohTransport
import phoneros2.sensors.CameraCalibration
import phoneros2.sensors.Intrinsics
import phoneros2.sensors.JpegEncoder
import phoneros2.sensors.LensChoice
import phoneros2.sensors.Pose3

/** アプリの設定。保存にもQRコードにも、このJSONをそのまま使う。 */
@Serializable
data class Settings(
    /** PCのZenohルータ。`tcp/192.168.1.10:7447` の形。 */
    val router: String = "",
    val domainId: Int = 0,
    /** トピックの名前空間とframe_idの接頭辞になる。 */
    val deviceName: String = "phone",
    /** 空なら `/phone/<端末名>`。 */
    val namespace: String = "",
    /**
     * メッセージの時刻を、ルータ（PC）の時計に合わせる。端末の時計がずれていても、PCのノードと同じ時刻になる。
     * falseなら、端末の時計（Androidの設定の日時）をそのまま使う。
     */
    val clockFromRouter: Boolean = true,
    /**
     * 端末の電源を入れると、アプリを開かなくても送信を始める（画面ロックを一度解除してから）。
     * 保存された設定をそのまま使うので、[problems]が空でなければ始めない。
     * このとき、Androidはカメラと位置情報を使わせないので、画像とGNSSは、アプリを一度開くまで出ない。
     */
    val autoStart: Boolean = false,
    val imu: SensorConfig = SensorConfig(true, 200.0),
    val imuVariance: ImuVarianceConfig = ImuVarianceConfig(),
    val mag: SensorConfig = SensorConfig(true, 50.0),
    val pressure: SensorConfig = SensorConfig(true, 10.0),
    val illuminance: SensorConfig = SensorConfig(true, 5.0),
    val gnss: SensorConfig = SensorConfig(true, 1.0),
    /** 衛星ごとの生の測定値も出す（`gnss/raw`）。 */
    val gnssRaw: Boolean = false,
    val camera: CameraConfig = CameraConfig(),
    val arcore: ArCoreConfig = ArCoreConfig(),
    val ble: SensorConfig = SensorConfig(false, 1.0),
    val wifi: SensorConfig = SensorConfig(false, 0.2),
    val battery: SensorConfig = SensorConfig(true, 1.0),
    val diagnostics: SensorConfig = SensorConfig(true, 1.0),
    /** `cmd/`の命令（読み上げ、振動、ライト、文字の表示）を受け付ける。 */
    val commands: Boolean = true,
    val serial: SerialConfig = SerialConfig(),
    /** base_linkから見た、端末（imu_link）の取り付け位置と向き。 */
    val mount: PoseConfig = PoseConfig(),
) {
    val effectiveNamespace: String get() = namespace.ifEmpty { "/phone/$deviceName" }

    /** 使えない理由。空なら使える。 */
    fun problems(): List<String> = buildList {
        if (!ZenohTransport.isValidEndpoint(router)) add("ルータは tcp/192.168.1.10:7447 の形で書いてください")
        if (domainId !in 0..232) add("domain IDは0から232までです")
        if (!RosNames.isValidSegment(deviceName)) add("端末名に使えるのは英数字と_で、先頭は数字以外です")
        if (namespace.isNotEmpty() && !RosNames.isValidNamespace(namespace)) add("名前空間は /robot1 の形で書いてください")
        checkRate("IMU", imu, 500.0)
        checkRate("磁気", mag, 100.0)
        checkRate("気圧", pressure, 100.0)
        checkRate("照度", illuminance, 50.0)
        checkRate("GNSS", gnss, 10.0)
        checkRate("BLEスキャン", ble, 10.0)
        checkRate("Wi-Fiスキャン", wifi, 1.0)
        if (arcore.enabled && arcore.depthRateHz !in 0.0..30.0) add("深度のレートは0（出さない）から30Hzまでです")
        checkRate("電池", battery, 10.0)
        checkRate("診断", diagnostics, 10.0)
        if (serial.enabled && serial.baudRate !in 300..3_000_000) add("シリアルのボーレートは300から3000000までです")
        if (camera.enabled) {
            if (camera.rateHz !in 0.1..60.0) add("カメラのレートは0.1から60Hzまでです")
            if (camera.jpegQuality !in 1..100) add("JPEGの品質は1から100までです")
            if (camera.width !in 160..8192 || camera.height !in 120..8192) add("カメラの解像度が正しくありません")
            if (camera.calibration?.isComplete == false) add("カメラの校正値は、kが9個、dが4個以上要ります")
        }
    }

    private fun MutableList<String>.checkRate(label: String, config: SensorConfig, max: Double) {
        if (config.enabled && config.rateHz !in 0.1..max) add("${label}のレートは0.1から${max.toInt()}Hzまでです")
    }

    fun toJson(): String = json.encodeToString(serializer(), this)

    /** [text]のうち、この版の設定にない項目（`camera.widht`の形）。[merge]は黙って無視するので、スクリプトの書き間違いを知らせるのに使う。 */
    fun unknownKeys(text: String): List<String> = try {
        unknownKeys(serializer().descriptor, json.parseToJsonElement(text).jsonObject, "")
    } catch (_: IllegalArgumentException) { // 読めないJSONは、mergeが知らせる
        emptyList()
    }

    /** JSONに書いてある項目だけを上書きする。読めないJSONならnull。 */
    fun merge(text: String): Settings? = mergeResult(text).getOrNull()

    /** [merge]と同じ。読めなければ、その理由（どの値が読めないか）を持つ失敗。 */
    fun mergeResult(text: String): Result<Settings> = try {
        val current = json.encodeToJsonElement(serializer(), this).jsonObject
        Result.success(json.decodeFromJsonElement(serializer(), current.overwrittenBy(json.parseToJsonElement(text).jsonObject)))
    } catch (e: IllegalArgumentException) { // SerializationExceptionを含む
        Result.failure(e)
    }

    companion object {
        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun fromJson(text: String): Settings? = Settings().merge(text)

        /** 型の形（[SerialDescriptor]）と比べるので、既定でnullの項目（camera.poseなど）の中も確かめる。 */
        private fun unknownKeys(known: SerialDescriptor, given: JsonObject, prefix: String): List<String> =
            given.flatMap { (key, value) ->
                val index = known.getElementIndex(key)
                if (index == CompositeDecoder.UNKNOWN_NAME) return@flatMap listOf(prefix + key)
                val element = known.getElementDescriptor(index)
                if (element.kind == StructureKind.CLASS && value is JsonObject) unknownKeys(element, value, "$prefix$key.")
                else emptyList()
            }

        private fun JsonObject.overwrittenBy(other: JsonObject): JsonObject = JsonObject(this + other.mapValues { (key, value) ->
            val mine = this[key]
            if (mine is JsonObject && value is JsonObject) mine.overwrittenBy(value) else value
        })
    }
}

@Serializable
data class SensorConfig(val enabled: Boolean, val rateHz: Double)

@Serializable
data class CameraConfig(
    val enabled: Boolean = true,
    val rateHz: Double = 15.0,
    @Serializable(LensChoiceSerializer::class) val lens: LensChoice = LensChoice.ULTRA_WIDE,
    val width: Int = 1280,
    val height: Int = 720,
    val jpegQuality: Int = 75,
    @Serializable(JpegEncoderSerializer::class) val encoder: JpegEncoder = JpegEncoder.AUTO,
    /** PCで校正した値。あれば、端末に書き込まれた値の代わりに使う。 */
    val calibration: CalibrationConfig? = null,
    /** 端末（imu_link）から見た、カメラ（camera_link。前がx、左がy、上がz）の位置と向き。空なら端末の情報から決める。 */
    val pose: PoseConfig? = null,
)

/** 使っている間は、カメラのレンズが必ずメインになる。 */
@Serializable
data class ArCoreConfig(
    val enabled: Boolean = false,
    /** 0なら、深度を出さない。 */
    val depthRateHz: Double = 10.0,
    /** `arcore_odom`→`base_link`のTFも出す。 */
    val publishTf: Boolean = false,
)

@Serializable
data class SerialConfig(val enabled: Boolean = false, val baudRate: Int = 115_200)

/** camera_calibrationの結果（ost.yaml）と同じ項目。 */
@Serializable
data class CalibrationConfig(
    val width: Int, val height: Int, val distortionModel: String, val d: List<Double>, val k: List<Double>,
) {
    val isComplete get() = k.size == 9 && d.size >= 4 && width > 0 && height > 0

    fun toCalibration() =
        CameraCalibration(width, height, distortionModel, d.toDoubleArray(), Intrinsics(k[0], k[4], k[2], k[5]))
}

/** 位置はメートル、向きは度（固定軸でx、y、zの順に回す）。 */
@Serializable
data class PoseConfig(
    val x: Double = 0.0, val y: Double = 0.0, val z: Double = 0.0,
    val roll: Double = 0.0, val pitch: Double = 0.0, val yaw: Double = 0.0,
) {
    fun toPose() = Pose3(x, y, z, roll, pitch, yaw)
}

private object LensChoiceSerializer : LowercaseEnumSerializer<LensChoice>("LensChoice", LensChoice.entries)
private object JpegEncoderSerializer : LowercaseEnumSerializer<JpegEncoder>("JpegEncoder", JpegEncoder.entries)

/** 列挙型を、JSONでは小文字で書く（ULTRA_WIDEは`ultra_wide`）。 */
private abstract class LowercaseEnumSerializer<E : Enum<E>>(name: String, private val entries: List<E>) : KSerializer<E> {
    override val descriptor = PrimitiveSerialDescriptor("phoneros2.$name", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: E) = encoder.encodeString(value.name.lowercase())
    override fun deserialize(decoder: Decoder): E {
        val text = decoder.decodeString()
        return entries.find { it.name.lowercase() == text } ?: throw SerializationException("知らない値: $text")
    }
}

/** Imuの共分散の対角成分（標準偏差の2乗）。 */
@Serializable
data class ImuVarianceConfig(
    val orientation: Double = 2.5e-3,
    val angularVelocity: Double = 2.5e-5,
    val linearAcceleration: Double = 2.5e-3,
)

/** 機種名から、ROS 2の名前に使える端末名を作る。`Pixel 7a` は `pixel7a` になる。 */
fun deviceNameFromModel(model: String): String {
    val name = model.lowercase().replace('-', '_').filter { it in 'a'..'z' || it in '0'..'9' || it == '_' }
        .replace(Regex("_+"), "_").trim('_')
    return when {
        name.isEmpty() -> "phone"
        name[0].isDigit() -> "phone_$name"
        else -> name
    }
}
