package phoneros2.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * 設定の`autoStart`がONなら、端末の起動後（とアプリの更新後）に、アプリを開かずに送信を始める。
 *
 * `BOOT_COMPLETED`は、画面ロックを解除するまで来ない（PINなどを設定していない端末では、起動してすぐ来る）。
 * 始められなかったとき（電池の最適化などでAndroidが断ったとき）は、[PhoneService]が通知で知らせる。
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in ACTIONS) return // システムしか送れない放送だが、念のため
        if (!SettingsStore.get(context).settings.value.autoStart) return
        Log.i(TAG, "${intent.action}：自動で始める")
        PhoneService.start(context, inBackground = true)
    }

    private companion object {
        val ACTIONS = setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)
    }
}
