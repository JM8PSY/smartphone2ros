package phoneros2.app

import android.content.Context
import android.os.Build

/** 設定の保存場所。 */
class SettingsStore(context: Context) {
    private val preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun load(): Settings = preferences.getString(KEY, null)?.let(Settings::fromJson)
        ?: Settings(deviceName = deviceNameFromModel(Build.MODEL))

    fun save(settings: Settings) = preferences.edit().putString(KEY, settings.toJson()).apply()

    private companion object {
        const val KEY = "json"
    }
}
