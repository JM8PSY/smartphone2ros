package phoneros2.app

import android.content.Context
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** アプリに1つだけの設定。変えるたびに保存するので、画面を回しても、アプリを閉じても残る。 */
class SettingsStore private constructor(context: Context) {
    private val preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val mutableSettings = MutableStateFlow(
        preferences.getString(KEY, null)?.let(Settings::fromJson) ?: Settings(deviceName = deviceNameFromModel(Build.MODEL)))
    val settings: StateFlow<Settings> = mutableSettings.asStateFlow()

    fun update(settings: Settings) {
        mutableSettings.value = settings
        preferences.edit().putString(KEY, settings.toJson()).apply()
    }

    companion object {
        private const val KEY = "json"
        private var instance: SettingsStore? = null

        @Synchronized
        fun get(context: Context): SettingsStore =
            instance ?: SettingsStore(context.applicationContext).also { instance = it }
    }
}
