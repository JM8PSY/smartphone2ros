package phoneros2.app

import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.ar.core.ArCoreApk
import com.google.ar.core.exceptions.UnavailableException
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

class MainActivity : ComponentActivity() {
    private val store by lazy { SettingsStore.get(this) }

    // 拒否されても始める。その権限が要るトピックだけが出なくなる
    private val requestPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { PhoneService.start(this) }

    private val scanner = registerForActivityResult(ScanContract()) { result ->
        val text = result.contents ?: return@registerForActivityResult // 読まずに戻った
        val merged = store.settings.value.merge(text)
        if (merged == null) {
            Toast.makeText(this, "このアプリの設定のQRコードではありません", Toast.LENGTH_LONG).show()
        } else {
            store.update(merged) // 内容を画面で確かめてから、開始を押してもらう
        }
    }

    private val scanOptions = ScanOptions()
        .setDesiredBarcodeFormats(ScanOptions.QR_CODE).setOrientationLocked(false).setBeepEnabled(false)
        .setPrompt("PCで作った設定のQRコードを写してください")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settings by store.settings.collectAsStateWithLifecycle()
            val status by PhoneService.status.collectAsStateWithLifecycle()
            PhoneTheme {
                MainScreen(
                    settings = settings,
                    status = status,
                    onSettingsChange = store::update,
                    onScan = { scanner.launch(scanOptions) },
                    onOpenBatterySettings = { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) },
                    onStart = ::start,
                    onStop = { PhoneService.stop(this) })
            }
        }
    }

    /** 落ちた後に自動で再開したサービスは、画面に出てから呼び直すと、カメラと位置情報を使えるようになる。 */
    override fun onStart() {
        super.onStart()
        PhoneService.refresh(this)
    }

    private fun start() {
        val settings = store.settings.value
        if (settings.arcore.enabled && !ensureArCoreInstalled()) return
        requestPermissions.launch(buildList {
            add(Manifest.permission.POST_NOTIFICATIONS)
            if (settings.gnss.enabled || settings.ble.enabled || settings.wifi.enabled) {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION) // 正確な位置と一緒に求める決まり
            }
            if (settings.ble.enabled) add(Manifest.permission.BLUETOOTH_SCAN)
            if (settings.camera.enabled || settings.arcore.enabled) add(Manifest.permission.CAMERA)
        }.toTypedArray())
    }

    /** 入っていなければ、ストアの画面を出してfalseを返す。対応していない端末ではtrueを返し、始めた後に理由を出す。 */
    private fun ensureArCoreInstalled(): Boolean = try {
        val installed = ArCoreApk.getInstance().requestInstall(this, true) == ArCoreApk.InstallStatus.INSTALLED
        if (!installed) Toast.makeText(this, "ARCoreを入れてから、もう一度開始を押してください", Toast.LENGTH_LONG).show()
        installed
    } catch (_: UnavailableException) {
        true
    }
}
