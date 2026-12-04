package phoneros2.sensors

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.os.Build
import android.os.ParcelUuid
import android.os.SystemClock
import android.util.Log
import phoneros2.cdr.BleDevice
import phoneros2.cdr.BleScan
import phoneros2.cdr.Time

/**
 * `ble/scan`。受信したBLE機器を、決まった間隔でまとめて出す。
 *
 * 画面が消えている間、Androidは条件を付けないスキャンを止める。そのため、ビーコンだけに絞ったスキャンも同時に動かす。
 */
@SuppressLint("MissingPermission") // 最初に確かめている
class BleScanSource(private val env: SensorEnvironment, rateHz: Double) : AutoCloseable {
    init {
        if (Build.VERSION.SDK_INT >= 31) env.requirePermission(Manifest.permission.BLUETOOTH_SCAN, "BLE")
        env.requirePermission(Manifest.permission.ACCESS_FINE_LOCATION, "BLE")
    }

    private val scanner: BluetoothLeScanner =
        env.context.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner
            ?: throw SensorUnavailable("BLE：Bluetoothがないか、切られています")
    private val publisher = env.link.publisher<BleScan>("ble/scan", BleScan.TYPE)
    private val devices = LatestTable<String, BleDevice>()

    private val scans = listOf(emptyList(), BEACONS).map { filters -> Callback().also { scanner.startScan(filters, SETTINGS, it) } }

    private val ticker = Ticker("ble", rateHz) {
        val header = env.header(SystemClock.elapsedRealtimeNanos(), "base_link")
        publisher.publish(BleScan(header, devices.drain().values.toList()))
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

        override fun onScanFailed(errorCode: Int) {
            Log.w(TAG, "BLE: スキャンできない（$errorCode）")
        }
    }

    override fun close() {
        // 途中でBluetoothを切られていると例外になる
        scans.forEach { runCatching { scanner.stopScan(it) } }
        ticker.close()
        publisher.close()
    }

    private companion object {
        val SETTINGS: ScanSettings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()

        /** iBeacon、AltBeaconの一部、Eddystone。 */
        val BEACONS: List<ScanFilter> = listOf(
            ScanFilter.Builder().setManufacturerData(0x004C, byteArrayOf(0x02, 0x15)).build(),
            ScanFilter.Builder().setManufacturerData(0x0118, byteArrayOf(0xBE.toByte(), 0xAC.toByte())).build(),
            ScanFilter.Builder().setServiceData(
                ParcelUuid.fromString("0000FEAA-0000-1000-8000-00805F9B34FB"), ByteArray(0), ByteArray(0)).build())
    }
}
