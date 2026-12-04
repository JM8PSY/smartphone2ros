package phoneros2.ros

import java.nio.ByteBuffer
import java.nio.ByteOrder

// XXH3-128（シード0、既定のシークレット）。公式のxxhash.h（BSD 2-Clause、Yann Collet）の計算手順に従う。
// 用途はlivelinessのキーからGIDを作ることだけで、キーは必ず129バイト以上になるため、それより短い入力は扱わない。

private const val P32_1 = 0x9E3779B1L
private const val P32_2 = 0x85EBCA77L
private const val P32_3 = 0xC2B2AE3DL
private const val P64_1 = -0x61c8864e7a143579L
private const val P64_2 = -0x3d4d51c2d82b14b1L
private const val P64_3 = 0x165667B19E3779F9L
private const val P64_4 = -0x7a1435883d4d519dL
private const val P64_5 = 0x27D4EB2F165667C5L
private const val PRIME_MX1 = 0x165667919E3779F9L

private val SECRET = littleEndian(
    ("b8fe6c3923a44bbe7c01812cf721ad1cded46de9839097db7240a4a4b7b3671f" +
        "cb79e64eccc0e578825ad07dccff7221b8084674f743248ee03590e6813a264c" +
        "3c2852bb91c300cb88d0658b1b532ea371644897a20df94e3819ef46a9deacd8" +
        "a8fa763fe39c343ff9dcbbc7c70b4f1d8a51e04bcdb45931c89f7ec9d9787364" +
        "eac5ac8334d3ebc3c581a0fffa1363eb170ddd51b7f0da49d316552629d4689e" +
        "2b16be587d47a1fc8ff8b8d17ad031ce45cb3a8f95160428afd7fbcabb4b407e").hexToByteArray())
private const val SECRET_SIZE = 192
private const val SECRET_SIZE_MIN = 136
private const val STRIPE = 64
private const val STRIPES_PER_BLOCK = (SECRET_SIZE - STRIPE) / 8

/** 結果は、下位64bit、上位64bitの順に、それぞれリトルエンディアンで並べた16バイト（rmw_zenohのGIDの並び）。 */
internal fun xxh3Hash128(input: ByteArray): ByteArray {
    require(input.size > 128) { "129バイト以上だけに対応: ${input.size}" }
    val data = littleEndian(input)
    val (low, high) = if (input.size <= 240) hashMiddle(data, input.size) else hashLong(data, input.size)
    return ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putLong(low).putLong(high).array()
}

private fun littleEndian(bytes: ByteArray) = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

private fun hashMiddle(data: ByteBuffer, length: Int): Pair<Long, Long> {
    var low = length * P64_1
    var high = 0L
    fun mix32(first: Int, second: Int, secret: Int) {
        low += mix16(data, first, secret)
        low = low xor (data.getLong(second) + data.getLong(second + 8))
        high += mix16(data, second, secret + 16)
        high = high xor (data.getLong(first) + data.getLong(first + 8))
    }
    for (i in 32 until 160 step 32) mix32(i - 32, i - 16, i - 32)
    low = avalanche(low)
    high = avalanche(high)
    for (i in 160..length step 32) mix32(i - 32, i - 16, 3 + i - 160)
    mix32(length - 16, length - 32, SECRET_SIZE_MIN - 17 - 16)
    return avalanche(low + high) to -avalanche(low * P64_1 + high * P64_4 + length * P64_2)
}

private fun hashLong(data: ByteBuffer, length: Int): Pair<Long, Long> {
    val acc = longArrayOf(P32_3, P64_1, P64_2, P64_3, P64_4, P32_2, P64_5, P32_1)
    fun accumulate(offset: Int, secret: Int) {
        for (lane in 0 until 8) {
            val value = data.getLong(offset + lane * 8)
            val key = value xor SECRET.getLong(secret + lane * 8)
            acc[lane xor 1] += value
            acc[lane] += (key and 0xFFFFFFFFL) * (key ushr 32)
        }
    }

    val blockSize = STRIPE * STRIPES_PER_BLOCK
    val blocks = (length - 1) / blockSize
    for (block in 0 until blocks) {
        for (s in 0 until STRIPES_PER_BLOCK) accumulate(block * blockSize + s * STRIPE, s * 8)
        for (lane in 0 until 8) {
            val a = acc[lane]
            acc[lane] = (a xor (a ushr 47) xor SECRET.getLong(SECRET_SIZE - STRIPE + lane * 8)) * P32_1
        }
    }
    for (s in 0 until (length - 1 - blocks * blockSize) / STRIPE) accumulate(blocks * blockSize + s * STRIPE, s * 8)
    accumulate(length - STRIPE, SECRET_SIZE - STRIPE - 7)

    fun merge(secret: Int, start: Long): Long {
        var result = start
        for (i in 0 until 4) {
            result += foldedMultiply(
                acc[2 * i] xor SECRET.getLong(secret + 16 * i),
                acc[2 * i + 1] xor SECRET.getLong(secret + 16 * i + 8))
        }
        return avalanche(result)
    }
    return merge(11, length * P64_1) to merge(SECRET_SIZE - STRIPE - 11, (length * P64_2).inv())
}

private fun mix16(data: ByteBuffer, offset: Int, secret: Int) = foldedMultiply(
    data.getLong(offset) xor SECRET.getLong(secret),
    data.getLong(offset + 8) xor SECRET.getLong(secret + 8))

private fun avalanche(value: Long): Long {
    val h = (value xor (value ushr 37)) * PRIME_MX1
    return h xor (h ushr 32)
}

/** 符号なし64bit同士の積（128bit）の、上位と下位のXOR。Math.multiplyHighはAPI 31以降なので使わない。 */
private fun foldedMultiply(a: Long, b: Long): Long {
    val mask = 0xFFFFFFFFL
    val aLow = a and mask
    val aHigh = a ushr 32
    val bLow = b and mask
    val bHigh = b ushr 32
    val lowLow = aLow * bLow
    val highLow = aHigh * bLow
    val lowHigh = aLow * bHigh
    val cross = (lowLow ushr 32) + (highLow and mask) + lowHigh
    val high = (highLow ushr 32) + (cross ushr 32) + aHigh * bHigh
    return high xor (a * b)
}
