package phoneros2.sensors

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.ParcelUuid
import android.os.SystemClock
import phoneros2.cdr.BleDevice
import phoneros2.cdr.BleScan
import phoneros2.cdr.Time

/**
 * `ble/scan`。受信したBLE機器を、決まった間隔でまとめて出す。Bluetoothが切られている間は出さない。
 *
 * Androidには、スキャンを弱める決まりが2つある。
 * - 画面が消えている間は、条件を付けないスキャンを止める。そのため、ビーコンだけに絞ったスキャンも同時に動かす
 * - 30分続いたスキャンは、ほとんど受信しない状態に落とす。そのため、その前に始め直す
 */
@SuppressLint("MissingPermission") // 最初に確かめている
class BleScanSource(private val env: SensorEnvironment, rateHz: Double) : AutoCloseable {
    init {
        env.requirePermission(Manifest.permission.BLUETOOTH_SCAN, "BLE")
        env.requirePermission(Manifest.permission.ACCESS_FINE_LOCATION, "BLE")
    }

    private val adapter = env.context.getSystemService(BluetoothManager::class.java)?.adapter
        ?: throw SensorUnavailable("BLE：Bluetoothがありません")
    private val publisher = env.link.publisher<BleScan>("ble/scan", BleScan.TYPE)
    private val devices = LatestTable<String, BleDevice>()
    private val thread = SensorThread("ble-scan")

    // この2つは、専用のスレッドだけが書く
    private var scans = emptyList<Pair<BluetoothLeScanner, ScanCallback>>()
    @Volatile private var scanning = false

    private val restart = Runnable(::startScans)

    private val bluetoothState = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = startScans()
    }

    private val ticker = Ticker("ble", rateHz) {
        val found = devices.drain().values.toList()
        if (scanning) publisher.publish(BleScan(env.header(SystemClock.elapsedRealtimeNanos(), "base_link"), found))
    }

    init {
        env.context.registerReceiver(
            bluetoothState, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), null, thread.handler)
        thread.handler.post(restart)
    }

    /** 動いていれば、止めてから始め直す。 */
    private fun startScans() {
        stopScans()
        thread.handler.removeCallbacks(restart)
        val scanner = adapter.bluetoothLeScanner // Bluetoothが切られていればnull
        if (scanner == null) {
            env.notice("ble", "BLE：Bluetoothが切られています")
            return
        }
        try {
            scans = listOf(emptyList(), BEACONS).map { filters ->
                val callback = Callback()
                scanner.startScan(filters, SETTINGS, callback)
                scanner to callback
            }
            scanning = true
            env.notice("ble", null)
        } catch (_: IllegalStateException) { // ちょうど切られたところ。入れば、また呼ばれる
            env.notice("ble", "BLE：Bluetoothが切られています")
        }
        thread.handler.postDelayed(restart, RESTART_MS)
    }

    private fun stopScans() {
        scanning = false
        // Bluetoothが切られた後は例外になる。そのときは、もう止まっている
        scans.forEach { (scanner, callback) -> runCatching { scanner.stopScan(callback) } }
        scans = emptyList()
    }

    private inner class Callback : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val record = result.scanRecord
            devices.put(result.device.address, BleDevice(
                Time.ofNanos(env.clock.toWallNanos(result.timestampNanos)), result.device.address,
                record?.deviceName.orEmpty(), result.rssi,
                record?.txPowerLevel?.takeIf { it != Int.MIN_VALUE } ?: BleDevice.TX_POWER_UNKNOWN,
                record?.bytes ?: ByteArray(0)))
        }

        override fun onScanFailed(errorCode: Int) = env.notice("ble", "BLE：スキャンできません（エラー$errorCode）")
    }

    override fun close() {
        env.context.unregisterReceiver(bluetoothState)
        ticker.close()
        thread.handler.post {
            stopScans()
            thread.handler.removeCallbacks(restart)
            thread.close()
        }
        publisher.close()
    }

    private companion object {
        const val RESTART_MS = 25 * 60_000L
        val SETTINGS: ScanSettings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()

        /** iBeacon、AltBeaconの一部、Eddystone。 */
        val BEACONS: List<ScanFilter> = listOf(
            ScanFilter.Builder().setManufacturerData(0x004C, byteArrayOf(0x02, 0x15)).build(),
            ScanFilter.Builder().setManufacturerData(0x0118, byteArrayOf(0xBE.toByte(), 0xAC.toByte())).build(),
            ScanFilter.Builder().setServiceData(
                ParcelUuid.fromString("0000FEAA-0000-1000-8000-00805F9B34FB"), ByteArray(0), ByteArray(0)).build())
    }
}
