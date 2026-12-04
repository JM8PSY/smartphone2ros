package phoneros2.app

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : ComponentActivity() {
    private lateinit var store: SettingsStore
    private var settings by mutableStateOf(Settings())

    // 拒否されても始める。その権限が要るトピックだけが出なくなる
    private val requestPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { PhoneService.start(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        store = SettingsStore(this)
        settings = store.load()
        applyDebugIntent(intent)
        setContent {
            val status by PhoneService.status.collectAsStateWithLifecycle()
            PhoneTheme {
                MainScreen(
                    settings = settings,
                    status = status,
                    onSettingsChange = { settings = it },
                    onStart = ::start,
                    onStop = { PhoneService.stop(this) })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        applyDebugIntent(intent)
    }

    /** 自動試験用（tools/device/phonectl.py）。デバッグビルドだけ、adbから設定を渡して動かせる。 */
    private fun applyDebugIntent(intent: Intent) {
        if (!BuildConfig.DEBUG) return
        intent.getStringExtra("settings")?.let { encoded ->
            settings = checkNotNull(Settings.fromJson(Base64.decode(encoded, Base64.DEFAULT).decodeToString()))
            store.save(settings)
        }
        when (intent.getStringExtra("command")) {
            "start" -> PhoneService.start(this)
            "stop" -> PhoneService.stop(this)
        }
    }

    private fun start() {
        store.save(settings)
        requestPermissions.launch(buildList {
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            if (settings.gnss.enabled) {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION) // Android 12以降は、正確な位置と一緒に求める決まり
            }
            if (settings.camera.enabled) add(Manifest.permission.CAMERA)
        }.toTypedArray())
    }
}
