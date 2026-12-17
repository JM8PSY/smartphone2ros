package phoneros2.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import phoneros2.sensors.LensChoice

@Composable
fun SettingsForm(settings: Settings, onChange: (Settings) -> Unit, onScan: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle("接続")
        OutlinedButton(onScan, Modifier.fillMaxWidth()) { Text("QRコードで設定を読み込む") }
        TextSetting("PCのルータ", settings.router, "tcp/192.168.1.10:7447", KeyboardType.Uri) {
            onChange(settings.copy(router = it))
        }
        NumberSetting("domain ID", settings.domainId.toDouble(), Modifier.fillMaxWidth(), unreadable = -1.0) {
            onChange(settings.copy(domainId = it.toInt()))
        }
        TextSetting("端末名", settings.deviceName, "pixel7a") { onChange(settings.copy(deviceName = it)) }
        TextSetting("名前空間（空なら /phone/${settings.deviceName}）", settings.namespace, "/phone/${settings.deviceName}") {
            onChange(settings.copy(namespace = it))
        }
        SwitchSetting("時刻をPC（ルータ）の時計に合わせる", settings.clockFromRouter) {
            onChange(settings.copy(clockFromRouter = it))
        }
        SwitchSetting("端末の起動時に自動で始める", settings.autoStart) { onChange(settings.copy(autoStart = it)) }
        if (settings.autoStart) {
            Text(
                "自動で始めたときは、Androidがカメラと位置情報を使わせないので、画像とGNSSは、アプリを一度開くまで出ません。",
                style = MaterialTheme.typography.bodySmall)
        }

        SectionTitle("センサ")
        SensorSetting("IMU", settings.imu) { onChange(settings.copy(imu = it)) }
        SensorSetting("磁気", settings.mag) { onChange(settings.copy(mag = it)) }
        SensorSetting("気圧", settings.pressure) { onChange(settings.copy(pressure = it)) }
        SensorSetting("照度", settings.illuminance) { onChange(settings.copy(illuminance = it)) }
        SensorSetting("GNSS", settings.gnss) { onChange(settings.copy(gnss = it)) }
        SensorSetting("電池", settings.battery) { onChange(settings.copy(battery = it)) }
        SensorSetting("診断", settings.diagnostics) { onChange(settings.copy(diagnostics = it)) }

        CameraSettings(settings.camera) { onChange(settings.copy(camera = it)) }

        SectionTitle("追加のセンサ")
        SwitchSetting("ARCore（自己位置と深度。レンズはメインになる）", settings.arcore.enabled) {
            onChange(settings.copy(arcore = settings.arcore.copy(enabled = it)))
        }
        if (settings.arcore.enabled) {
            NumberSetting("深度のHz（0なら出さない）", settings.arcore.depthRateHz, Modifier.fillMaxWidth(), unreadable = -1.0) {
                onChange(settings.copy(arcore = settings.arcore.copy(depthRateHz = it)))
            }
            SwitchSetting("ARCoreの位置をTFにも出す", settings.arcore.publishTf) {
                onChange(settings.copy(arcore = settings.arcore.copy(publishTf = it)))
            }
        }
        SensorSetting("BLEスキャン", settings.ble) { onChange(settings.copy(ble = it)) }
        SensorSetting("Wi-Fiスキャン", settings.wifi) { onChange(settings.copy(wifi = it)) }
        if (settings.gnss.enabled) {
            SwitchSetting("GNSSの生の測定値", settings.gnssRaw) { onChange(settings.copy(gnssRaw = it)) }
        }

        SectionTitle("PCからの操作")
        SwitchSetting("命令を受け付ける（読み上げ、振動、ライト、文字の表示）", settings.commands) {
            onChange(settings.copy(commands = it))
        }
        SwitchSetting("USBシリアルを中継する", settings.serial.enabled) {
            onChange(settings.copy(serial = settings.serial.copy(enabled = it)))
        }
        if (settings.serial.enabled) {
            NumberSetting("ボーレート", settings.serial.baudRate.toDouble(), Modifier.fillMaxWidth()) {
                onChange(settings.copy(serial = settings.serial.copy(baudRate = it.toInt())))
            }
        }
    }
}

@Composable
private fun CameraSettings(camera: CameraConfig, onChange: (CameraConfig) -> Unit) {
    SectionTitle("カメラ")
    SensorSetting("カメラ", SensorConfig(camera.enabled, camera.rateHz)) {
        onChange(camera.copy(enabled = it.enabled, rateHz = it.rateHz))
    }
    if (!camera.enabled) return
    Choices(
        listOf(LensChoice.ULTRA_WIDE to "超広角", LensChoice.MAIN to "メイン", LensChoice.FRONT to "前面"), camera.lens,
    ) { onChange(camera.copy(lens = it)) }
    Choices(
        listOf(640 to 480, 1280 to 720, 1920 to 1080).map { it to "${it.first}x${it.second}" },
        camera.width to camera.height,
    ) { (width, height) -> onChange(camera.copy(width = width, height = height)) }
    NumberSetting("JPEGの品質（1から100）", camera.jpegQuality.toDouble(), Modifier.fillMaxWidth()) {
        onChange(camera.copy(jpegQuality = it.toInt()))
    }
    if (camera.calibration != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("PCで校正した値を使います", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            OutlinedButton({ onChange(camera.copy(calibration = null)) }) { Text("消す") }
        }
    }
}

@Composable
internal fun SectionTitle(text: String) = Text(text, style = MaterialTheme.typography.titleMedium)

@Composable
internal fun SwitchSetting(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Switch(checked, onChange)
        Text(label, Modifier.weight(1f))
    }
}

@Composable
internal fun SensorSetting(label: String, config: SensorConfig, onChange: (SensorConfig) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Switch(config.enabled, { onChange(config.copy(enabled = it)) })
        Text(label, Modifier.weight(1f))
        if (config.enabled) {
            NumberSetting("Hz", config.rateHz, Modifier.width(112.dp)) { onChange(config.copy(rateHz = it)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> Choices(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (value, label) ->
            FilterChip(selected = value == selected, onClick = { onSelect(value) }, label = { Text(label) })
        }
    }
}

@Composable
internal fun TextSetting(
    label: String, value: String, placeholder: String, keyboard: KeyboardType = KeyboardType.Ascii, onChange: (String) -> Unit,
) = OutlinedTextField(
    value, { onChange(it.trim()) }, Modifier.fillMaxWidth(),
    label = { Text(label) }, placeholder = { Text(placeholder) }, singleLine = true,
    keyboardOptions = KeyboardOptions(keyboardType = keyboard))

/** 打っている途中の、数として読めない文字も残す。その間の値は[unreadable]とし、範囲の確認で止まるようにする。 */
@Composable
internal fun NumberSetting(
    label: String, value: Double, modifier: Modifier, unreadable: Double = 0.0, onChange: (Double) -> Unit,
) {
    var text by remember { mutableStateOf(value.toShortString()) }
    if ((text.toDoubleOrNull() ?: unreadable) != value) text = value.toShortString() // 外から変わった（QRコードなど）
    OutlinedTextField(
        text, {
            text = it
            onChange(it.toDoubleOrNull() ?: unreadable)
        },
        modifier, label = { Text(label) }, singleLine = true, isError = text.toDoubleOrNull() == null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
}

private fun Double.toShortString() = if (this == toLong().toDouble()) toLong().toString() else toString()
