package phoneros2.sensors

import phoneros2.cdr.Quaternion
import kotlin.math.abs

/** 同じ時刻にそろえたIMUの値。[orientation]は、近い時刻の回転ベクトルがなければnull。 */
class ImuSample(val timeNanos: Long, val gyro: DoubleArray, val accel: DoubleArray, val orientation: Quaternion?)

/**
 * 別々に届くジャイロ、加速度、回転ベクトルを、ジャイロの時刻にそろえて1つにする。
 *
 * 加速度は前後の2つから直線で補間するため、次の加速度が届くまで待つ（1周期分の遅れ）。
 * 同じスレッドから呼ぶこと。
 */
class ImuCombiner(private val emit: (ImuSample) -> Unit) {
    private class Reading(val timeNanos: Long, val values: DoubleArray)

    private val pendingGyro = ArrayDeque<Reading>()
    private val rotations = ArrayDeque<Pair<Long, Quaternion>>()
    private var before: Reading? = null
    private var after: Reading? = null

    fun onAccel(timeNanos: Long, x: Double, y: Double, z: Double) {
        before = after
        after = Reading(timeNanos, doubleArrayOf(x, y, z))
        flush()
    }

    fun onGyro(timeNanos: Long, x: Double, y: Double, z: Double) {
        if (pendingGyro.size == MAX_PENDING) pendingGyro.removeFirst()
        pendingGyro += Reading(timeNanos, doubleArrayOf(x, y, z))
        flush()
    }

    fun onRotation(timeNanos: Long, orientation: Quaternion) {
        if (rotations.size == MAX_ROTATIONS) rotations.removeFirst()
        rotations += timeNanos to orientation
    }

    private fun flush() {
        val next = after ?: return
        while (pendingGyro.isNotEmpty() && pendingGyro.first().timeNanos <= next.timeNanos) {
            val gyro = pendingGyro.removeFirst()
            val previous = before ?: next.takeIf { it.timeNanos == gyro.timeNanos } ?: continue
            emit(ImuSample(gyro.timeNanos, gyro.values, interpolate(previous, next, gyro.timeNanos), nearestRotation(gyro.timeNanos)))
        }
    }

    private fun interpolate(a: Reading, b: Reading, timeNanos: Long): DoubleArray {
        val span = (b.timeNanos - a.timeNanos).toDouble()
        val ratio = if (span > 0) ((timeNanos - a.timeNanos) / span).coerceIn(0.0, 1.0) else 1.0
        return DoubleArray(3) { a.values[it] + (b.values[it] - a.values[it]) * ratio }
    }

    private fun nearestRotation(timeNanos: Long): Quaternion? =
        rotations.minByOrNull { abs(it.first - timeNanos) }
            ?.takeIf { abs(it.first - timeNanos) <= MAX_ROTATION_AGE_NANOS }?.second

    companion object {
        const val MAX_PENDING = 50
        private const val MAX_ROTATIONS = 8
        private const val MAX_ROTATION_AGE_NANOS = 100_000_000L
    }
}
