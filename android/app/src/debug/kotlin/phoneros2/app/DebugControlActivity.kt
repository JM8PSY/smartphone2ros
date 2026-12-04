package phoneros2.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Base64

/**
 * 自動試験用に、adbから設定を渡して動かす入口（tools/device/phonectl.py）。
 *
 * - `settings`：設定のJSON（base64）。書いてある項目だけを、今の設定に上書きする
 * - `reset`：trueなら、既定の設定から始める
 * - `command`：`start`（動いていれば、止めてから始める）か`stop`
 */
class DebugControlActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = SettingsStore.get(this)
        val base = if (intent.getBooleanExtra("reset", false)) Settings() else store.settings.value
        intent.getStringExtra("settings")?.let { encoded ->
            store.update(checkNotNull(base.merge(Base64.decode(encoded, Base64.DEFAULT).decodeToString())) { "設定を読めない" })
        }
        when (intent.getStringExtra("command")) {
            "start" -> {
                if (PhoneService.status.value.running) PhoneService.stop(this)
                PhoneService.start(this)
            }
            "stop" -> PhoneService.stop(this)
        }
        startActivity(Intent(this, MainActivity::class.java)) // カメラと位置情報は、画面に出ているときに始める決まり
        finish()
    }
}
