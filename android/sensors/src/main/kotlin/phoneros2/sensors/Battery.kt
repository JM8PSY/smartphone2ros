package phoneros2.sensors

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import phoneros2.cdr.BatteryState
import phoneros2.cdr.Header

/** 電池の状態。端末が教えてくれなかった項目はnull。電流は充電中が正（ROSと同じ）。 */
class BatteryReading(
    val millivolts: Int?,
    val deciCelsius: Int?,
    val microamps: Int?,
    val microampHours: Int?,
    val percent: Double?,
    /** BatteryManager.BATTERY_STATUS_*。 */
    val androidStatus: Int,
    /** BatteryManager.BATTERY_HEALTH_*。 */
    val androidHealth: Int,
    val technology: String?,
    val present: Boolean,
) {
    val celsius: Float? get() = deciCelsius?.let { it / 10f }

    fun toMessage(header: Header) = BatteryState(
        header,
        voltage = millivolts.scaled(1e-3f),
        temperature = deciCelsius.scaled(0.1f),
        current = microamps.scaled(1e-6f),
        charge = microampHours.scaled(1e-6f),
        capacity = Float.NaN,
        designCapacity = Float.NaN,
        percentage = percent?.let { (it / 100).toFloat() } ?: Float.NaN,
        // Androidの1（不明）から5（満充電）が、ROSの0から4に並び順のまま対応する。healthも同じ
        status = (androidStatus - 1).takeIf { it in 0..4 } ?: 0,
        health = (androidHealth - 1).takeIf { it in 0..6 } ?: 0,
        technology = TECHNOLOGIES[technology] ?: 0,
        present = present)

    private fun Int?.scaled(factor: Float) = if (this == null) Float.NaN else this * factor

    private companion object {
        /** 左はAndroidの文字列、右はBatteryStateのPOWER_SUPPLY_TECHNOLOGY_*。 */
        val TECHNOLOGIES = mapOf("Li-ion" to 2, "Li-poly" to 3, "NiMH" to 1, "LiFe" to 4, "NiCd" to 5, "LiMn" to 6)
    }
}

fun readBattery(context: Context): BatteryReading? {
    // 受け手をnullにすると、最後に配られた値がすぐに返る
    val noReceiver: BroadcastReceiver? = null
    val intent = context.registerReceiver(noReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
    val manager = context.getSystemService(BatteryManager::class.java)
    fun extra(name: String) = intent.getIntExtra(name, Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE }
    fun property(id: Int) = manager.getIntProperty(id).takeIf { it != Int.MIN_VALUE }
    val level = extra(BatteryManager.EXTRA_LEVEL)
    val scale = extra(BatteryManager.EXTRA_SCALE)
    return BatteryReading(
        millivolts = extra(BatteryManager.EXTRA_VOLTAGE),
        deciCelsius = extra(BatteryManager.EXTRA_TEMPERATURE),
        microamps = property(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW),
        microampHours = property(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER),
        percent = if (level != null && scale != null && scale > 0) 100.0 * level / scale else null,
        androidStatus = extra(BatteryManager.EXTRA_STATUS) ?: BatteryManager.BATTERY_STATUS_UNKNOWN,
        androidHealth = extra(BatteryManager.EXTRA_HEALTH) ?: BatteryManager.BATTERY_HEALTH_UNKNOWN,
        technology = intent.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY),
        present = intent.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true))
}
