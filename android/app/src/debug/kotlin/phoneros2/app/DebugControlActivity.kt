package phoneros2.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Base64
import android.util.Log
import java.io.File

/**
 * 自動試験用に、adbから設定を渡して動かす入口（tools/device/phonectl.py）。
 *
 * - `settings`：設定のJSON（base64）。書いてある項目だけを、今の設定に上書きする
 * - `reset`：trueなら、既定の設定から始める
 * - `command`：`start`（動いていれば、止めてから始める）か`stop`
 *
 * 結果はアプリのファイル `debug_control_result.txt` に書く（`ok` か、受け付けなかった理由）。phonectlが `run-as` で読む。
 * 読めない設定や、画面の設定と同じ確かめ（[Settings.problems]）を通らない設定は、保存も開始もしない。
 */
class DebugControlActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val problems = try {
            apply()
        } catch (e: Exception) { // サービスを始められないなど。落ちずに理由を返す
            listOf(e.toString())
        }
        // 書きかけを読まれないよう、別の名前で書いてから置き換える
        val temporary = File(filesDir, "$RESULT_FILE.tmp")
        temporary.writeText(if (problems.isEmpty()) "ok" else problems.joinToString("\n"))
        temporary.renameTo(File(filesDir, RESULT_FILE))
        if (problems.isNotEmpty()) Log.e(TAG, "設定を受け付けない: ${problems.joinToString(" / ")}")
        startActivity(Intent(this, MainActivity::class.java)) // カメラと位置情報は、画面に出ているときに始める決まり
        finish()
    }

    private fun apply(): List<String> {
        val store = SettingsStore.get(this)
        val base = if (intent.getBooleanExtra("reset", false)) Settings() else store.settings.value
        intent.getStringExtra("settings")?.let { encoded ->
            val text = Base64.decode(encoded, Base64.DEFAULT).decodeToString()
            base.unknownKeys(text).takeIf { it.isNotEmpty() }?.let { return listOf("知らない項目: ${it.joinToString()}") }
            val merged = base.mergeResult(text).getOrElse {
                return listOf("設定のJSONを読めない: ${it.message.orEmpty().lineSequence().first()}")
            }
            merged.problems().takeIf { it.isNotEmpty() }?.let { return it }
            store.update(merged)
        }
        when (intent.getStringExtra("command")) {
            "start" -> {
                if (PhoneService.status.value.running) PhoneService.stop(this)
                PhoneService.start(this)
            }
            "stop" -> PhoneService.stop(this)
        }
        return emptyList()
    }

    private companion object {
        const val RESULT_FILE = "debug_control_result.txt"
    }
}
