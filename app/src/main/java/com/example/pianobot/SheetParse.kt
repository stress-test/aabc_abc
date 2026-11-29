package com.example.pianobot

/**
 * Đọc văn bản AI trả về cho 1 trang phổ. Định dạng mỗi ô nhịp 1 dòng:
 *   M12 R: C5:1 E5:0.5 C4+E4+G4:2 r:1 | L: C3+G3:2 r:2
 * (R = khuông trên, L = khuông dưới, R2/L2 = bè phụ). Độ dài tính bằng phách nốt đen, cho phép phân số như 1/3.
 */
object SheetParse {
    class Page(val notes: List<SheetNote>, val header: String, val endBeat: Double, val measures: Int, val skipped: Int)

    private val PITCH = Regex("^([A-Ga-g])([#b]{0,2})(-?\\d)$")
    private val PART = Regex("^([RLrl]\\d?)\\s*:\\s*(.*)$")
    private val MEASURE = Regex("^[Mm]\\s*\\d*\\b[\\s:.-]*(.*)$")
    private val BASE = intArrayOf(9, 11, 0, 2, 4, 5, 7)   // A..G -> nửa cung so với C

    fun pitch(s: String): Int? {
        val m = PITCH.matchEntire(s.trim()) ?: return null
        val letter = m.groupValues[1].uppercase()[0]
        var acc = 0
        for (c in m.groupValues[2]) acc += if (c == '#') 1 else -1
        val midi = (m.groupValues[3].toInt() + 1) * 12 + BASE[letter - 'A'] + acc
        return if (midi in 21..108) midi else null
    }

    fun duration(s: String): Double? {
        val t = s.trim()
        val slash = t.indexOf('/')
        val v = try {
            if (slash > 0) t.substring(0, slash).toDouble() / t.substring(slash + 1).toDouble() else t.toDouble()
        } catch (_: NumberFormatException) { return null }
        return if (v > 0 && v <= 16 && !v.isNaN() && !v.isInfinite()) v else null
    }

    fun parse(text: String, startBeat: Double): Page {
        var header = ""
        var beat = startBeat
        var measures = 0
        var skipped = 0
        val notes = ArrayList<SheetNote>()
        for (raw in text.lines()) {
            val line = raw.trim().removePrefix("`").removeSuffix("`").trim()
            if (line.isEmpty()) continue
            if (line.startsWith("HEADER", ignoreCase = true)) { header = line; continue }
            val mm = MEASURE.matchEntire(line) ?: continue
            var longest = 0.0
            for (seg in mm.groupValues[1].split('|')) {
                val pm = PART.matchEntire(seg.trim()) ?: continue
                var pos = 0.0
                for (tok in pm.groupValues[2].trim().split(Regex("\\s+"))) {
                    if (tok.isEmpty()) continue
                    val colon = tok.lastIndexOf(':')
                    if (colon <= 0) { skipped++; continue }
                    val dur = duration(tok.substring(colon + 1)) ?: run { skipped++; null } ?: continue
                    val head = tok.substring(0, colon)
                    if (head.equals("r", ignoreCase = true)) { pos += dur; continue }
                    for (p in head.split('+')) {
                        val midi = pitch(p)
                        if (midi == null) { skipped++; continue }
                        notes.add(SheetNote(beat + pos, midi, dur))
                    }
                    pos += dur
                }
                if (pos > longest) longest = pos
            }
            if (longest > 0) { beat += longest; measures++ }
        }
        return Page(notes, header, beat, measures, skipped)
    }
}
