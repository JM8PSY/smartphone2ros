package phoneros2.app

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Base64
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import phoneros2.app.Settings as AppSettings

class MainActivity : ComponentActivity() {
    private lateinit var store: SettingsStore
    private var settings by mutableStateOf(AppSettings())

    // 拒否されても始める。その権限が要るトピックだけが出なくなる
    private val requestPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { PhoneService.start(this) }

    private val scanner = registerForActivityResult(ScanContract()) { result ->
        val text = result.contents ?: return@registerForActivityResult // 読まずに戻った
        val merged = settings.merge(text)
        if (merged == null) {
            Toast.makeText(this, "このアプリの設定のQRコードではありません", Toast.LENGTH_LONG).show()
        } else {
            settings = merged // 内容を画面で確かめてから、開始を押してもらう
        }
    }

    private val scanOptions = ScanOptions()
        .setDesiredBarcodeFormats(ScanOptions.QR_CODE).setOrientationLocked(false).setBeepEnabled(false)
        .setPrompt("PCで作った設定のQRコードを写してください")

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
                    onScan = { scanner.launch(scanOptions) },
                    onOpenBatterySettings = { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) },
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
            settings = checkNotNull(AppSettings.fromJson(Base64.decode(encoded, Base64.DEFAULT).decodeToString()))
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
