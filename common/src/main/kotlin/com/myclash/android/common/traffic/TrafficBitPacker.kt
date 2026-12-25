package com.myclash.android.common.traffic

/**
 * Packs upload (upper 32-bit unsigned word) and download (lower 32-bit unsigned word)
 * byte values into a single zero-allocation 64-bit [Long].
 *
 * Each 32-bit word layout: `[bits 31..30: 2-bit scale][bits 29..0: 30-bit mantissa]`.
 * Scales:
 * - 0: shift 0  (1 B exact,    [0, 64 KiB))
 * - 1: shift 4  (16 B unit,    [64 KiB, 1 MiB))
 * - 2: shift 8  (256 B unit,   [1 MiB, 256 MiB))
 * - 3: shift 14 (16 KiB unit,  [256 MiB, 16 TiB))
 */
object TrafficBitPacker {
    private val SHIFTS = intArrayOf(0, 4, 8, 14)
    private const val MANTISSA_MASK: UInt = 0x3FFF_FFFFu
    private const val THRESHOLD_64K = 65_536L
    private const val THRESHOLD_1M = 1_048_576L
    private const val THRESHOLD_256M = 268_435_456L

    fun pack(uploadBytes: Long, downloadBytes: Long): Long {
        val hi = encodeWord(uploadBytes).toULong()
        val lo = encodeWord(downloadBytes).toULong()
        return ((hi shl 32) or lo).toLong()
    }

    fun unpack(packed: Long): Pair<Long, Long> {
        val raw = packed.toULong()
        val hi = (raw shr 32).toUInt()
        val lo = (raw and 0xFFFF_FFFFuL).toUInt()
        return decodeWord(hi) to decodeWord(lo)
    }

    fun encodeWord(bytes: Long): UInt {
        val safe = bytes.coerceAtLeast(0L)
        val scale = when {
            safe < THRESHOLD_64K -> 0
            safe < THRESHOLD_1M -> 1
            safe < THRESHOLD_256M -> 2
            else -> 3
        }
        val shifted = (safe ushr SHIFTS[scale]).coerceAtMost(MANTISSA_MASK.toLong()).toUInt()
        return ((scale.toUInt() and 0x3u) shl 30) or (shifted and MANTISSA_MASK)
    }

    fun decodeWord(word: UInt): Long {
        val scale = ((word shr 30) and 0x3u).toInt()
        val mantissa = (word and MANTISSA_MASK).toLong()
        return mantissa shl SHIFTS[scale]
    }
}
