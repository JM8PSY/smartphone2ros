package phoneros2.sensors

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.os.SystemClock
import phoneros2.cdr.Time
import phoneros2.cdr.WifiAccessPoint
import phoneros2.cdr.WifiScan

/**
 * `wifi/scan`。スキャンの結果が新しくなるたびに出す。
 *
 * Androidは、アプリからのスキャンを2分に4回（画面に出ていなければ30分に1回）までに制限している。
 * それより速く頼んでも無視されるだけで、害はない。
 */
@SuppressLint("MissingPermission") // 最初に確かめている
class WifiScanSource(private val env: SensorEnvironment, rateHz: Double) : AutoCloseable {
    init {
        env.requirePermission(Manifest.permission.ACCESS_FINE_LOCATION, "Wi-Fiスキャン")
    }

    private val wifi = env.context.getSystemService(WifiManager::class.java)
    private val publisher = env.link.publisher<WifiScan>("wifi/scan", WifiScan.TYPE)
    private var newestMicros = 0L // 受け取るスレッド（メイン）だけが触る

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = publishNewResults()
    }

    init {
        if (wifi.isScanThrottleEnabled) {
            env.notice("wifi", "Wi-Fiスキャン：Androidの制限で2分に4回までです。開発者向けオプションの「Wi-Fiスキャン スロットリング」で切れます")
        }
        env.context.registerReceiver(receiver, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION))
    }

    private val ticker = Ticker("wifi", rateHz) {
        @Suppress("DEPRECATION") // 代わりのAPIは用意されていない
        wifi.startScan()
    }

    private fun publishNewResults() {
        val results = wifi.scanResults
        val newest = results.maxOfOrNull { it.timestamp } ?: return
        if (newest <= newestMicros) return // スキャンに失敗して、前の結果が返った
        newestMicros = newest
        publisher.publish(WifiScan(env.header(SystemClock.elapsedRealtimeNanos(), "base_link"), results.map {
            @Suppress("DEPRECATION") // 代わりのwifiSsidは、引用符の付いた表記になる
            WifiAccessPoint(
                Time.ofNanos(env.clock.toWallNanos(it.timestamp * 1000)), it.SSID.orEmpty(), it.BSSID.orEmpty(), it.level, it.frequency)
        }))
    }

    override fun close() {
        env.context.unregisterReceiver(receiver)
        ticker.close()
        publisher.close()
    }
}
