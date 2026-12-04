package phoneros2.sensors

import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import android.util.Log
import phoneros2.cdr.BoolMsg
import phoneros2.cdr.Int32Msg
import phoneros2.cdr.StringMsg
import java.util.Locale

/**
 * PCからの命令を受けて、端末を動かす。
 *
 * - `cmd/say`（String）：読み上げる。空なら、読み上げをやめる
 * - `cmd/vibrate`（Int32）：指定したミリ秒だけ振動する。0以下なら止める
 * - `cmd/torch`（Bool）：ライトを点ける、消す
 * - `cmd/display`（String）：アプリの画面に大きく出す。空なら消す
 */
class CommandSource(
    env: SensorEnvironment, private val camera: CameraControl?, private val onDisplay: (String) -> Unit,
) : AutoCloseable {
    private val cameras = env.context.getSystemService(CameraManager::class.java)
    private val vibrator: Vibrator = if (Build.VERSION.SDK_INT >= 31) {
        env.context.getSystemService(VibratorManager::class.java).defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        env.context.getSystemService(Vibrator::class.java)
    }
    private val speech = TextToSpeech(env.context) { status ->
        if (status != TextToSpeech.SUCCESS) env.notice("読み上げ：この端末では使えません")
    }

    private val subscriptions = listOf(
        env.link.subscribe("cmd/say", StringMsg.TYPE, StringMsg::read) { say(it.data) },
        env.link.subscribe("cmd/vibrate", Int32Msg.TYPE, Int32Msg::read) { vibrate(it.data) },
        env.link.subscribe("cmd/torch", BoolMsg.TYPE, BoolMsg::read) { torch(it.data) },
        env.link.subscribe("cmd/display", StringMsg.TYPE, StringMsg::read) { onDisplay(it.data) })

    private fun say(text: String) {
        Log.i(TAG, "命令: say ${text.take(50)}")
        if (text.isEmpty()) {
            speech.stop()
            return
        }
        speech.language = speechLocale(text, Locale.getDefault())
        val result = speech.speak(text.take(TextToSpeech.getMaxSpeechInputLength()), TextToSpeech.QUEUE_ADD, null, "cmd")
        if (result != TextToSpeech.SUCCESS) Log.w(TAG, "読み上げられない（$result）")
    }

    private fun vibrate(millis: Int) {
        Log.i(TAG, "命令: vibrate $millis")
        if (millis <= 0) return vibrator.cancel()
        vibrator.vibrate(VibrationEffect.createOneShot(millis.toLong().coerceAtMost(MAX_VIBRATION_MS), VibrationEffect.DEFAULT_AMPLITUDE))
    }

    /** カメラを使っている間は、ライトもカメラ側から点ける決まり。 */
    private fun torch(on: Boolean) {
        Log.i(TAG, "命令: torch $on")
        if (camera != null) return camera.setTorch(on)
        val id = cameras.cameraIdList.firstOrNull {
            cameras.getCameraCharacteristics(it)[CameraCharacteristics.FLASH_INFO_AVAILABLE] == true
        }
        if (id == null) {
            Log.w(TAG, "ライトがない")
            return
        }
        try {
            cameras.setTorchMode(id, on)
        } catch (e: CameraAccessException) {
            Log.w(TAG, "ライトを使えない: ${e.message}")
        }
    }

    override fun close() {
        subscriptions.forEach { it.close() }
        speech.shutdown()
        vibrator.cancel()
        if (camera == null) torch(false)
        onDisplay("")
    }

    private companion object {
        const val MAX_VIBRATION_MS = 10_000L
    }
}

/** かなが入っていれば日本語、そうでなければ端末の言語で読み上げる。 */
internal fun speechLocale(text: String, default: Locale): Locale =
    if (text.any { it in 'ぁ'..'ヿ' }) Locale.JAPANESE else default
