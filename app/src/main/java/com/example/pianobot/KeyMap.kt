package com.example.pianobot

class Pt(val x: Float, val y: Float)

/** Vị trí 4 mốc căn phím (pixel màn hình). x0,x1: tâm phím DO và XI; y0: hàng trên cùng; y2: hàng dưới cùng. */
class Calib(val x0: Float, val x1: Float, val y0: Float, val y2: Float)

/** Bàn phím trong game: 3 hàng x 12 nốt (7 phím trắng + 5 phím đen). Chỉ số phím 0..35, 0 = DO hàng dưới. */
object KeyMap {
    const val BASE = 48 // C3
    const val SPAN = 36
    val WHITE = intArrayOf(0, 2, 4, 5, 7, 9, 11)
    private val BLACK = setOf(1, 3, 6, 8, 10)
    private val POS = floatArrayOf(0f, 0.5f, 1f, 1.5f, 2f, 3f, 3.5f, 4f, 4.5f, 5f, 5.5f, 6f)

    fun isWhite(semi: Int) = semi % 12 in WHITE

    /** Chọn mức dịch theo quãng tám để nhiều nốt nằm trong dải đàn nhất. */
    fun bestOctaveShift(pitches: List<Int>): Int {
        var best = 0
        var bestCount = -1
        for (s in -48..48 step 12) {
            val c = pitches.count { it + s in BASE until BASE + SPAN }
            if (c > bestCount || (c == bestCount && Math.abs(s) < Math.abs(best))) { bestCount = c; best = s }
        }
        return best
    }

    fun keyOrNull(midi: Int, fold: Boolean, black: Boolean, up: Set<Int> = emptySet()): Int? {
        var m = midi
        if (!fold && m !in BASE until BASE + SPAN) return null
        while (m < BASE) m += 12
        while (m >= BASE + SPAN) m -= 12
        var idx = m - BASE
        if (!black) {
            val oct = idx / 12
            val semi = idx % 12
            idx = if (semi in up && semi !in WHITE) oct * 12 + semi + 1 else oct * 12 + WHITE.last { it <= semi }
        }
        return idx
    }

    fun point(c: Calib, key: Int): Pt {
        val oct = key / 12
        val semi = key % 12
        val rowSpacing = (c.y2 - c.y0) / 2f
        val x = c.x0 + (c.x1 - c.x0) * POS[semi] / 6f
        var y = c.y2 - rowSpacing * oct
        if (semi in BLACK) y -= rowSpacing * 0.16f
        return Pt(x, y)
    }
}
