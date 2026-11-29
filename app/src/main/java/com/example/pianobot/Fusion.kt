package com.example.pianobot

import kotlin.math.abs

/** Một nốt đọc được từ phổ giấy: vị trí tính bằng phách (nốt đen = 1), cao độ MIDI, độ dài (phách). */
class SheetNote(val beat: Double, val midi: Int, val durBeats: Double)

/**
 * Ghép MIDI (thời gian thật, thường đúng nhịp) với phổ giấy do AI đọc (cao độ & cấu trúc, có thể sai vài nốt).
 *
 * Cách làm: gom cả hai thành chuỗi "hợp âm" theo thời gian, căn chỉnh hai chuỗi bằng quy hoạch động
 * (như so sánh 2 đoạn văn bản), rồi dùng các cặp khớp nhau làm mốc:
 *  - nốt có trong phổ mà MIDI thiếu  -> thêm vào (đúng vị trí theo mốc)
 *  - nốt MIDI lệch quãng tám / nửa cung so với phổ -> sửa theo phổ
 *  - nốt MIDI không có trong phổ -> bỏ (chỉ ở mức 3)
 * Chỗ nào hai bên không khớp (ví dụ phổ có dấu lặp mà MIDI không) thì giữ nguyên MIDI, không đoán.
 */
object Fusion {
    private const val THR = 0.3f
    private const val GAP = -0.8f
    private const val MISMATCH = -2f
    private const val MIDI_CLUSTER_MS = 50L
    private const val MAX_CELLS = 30_000_000L

    class Report(
        val sheetChords: Int, val midiChords: Int, val matched: Int,
        val midiNotesIn: Int, val notesOut: Int,
        val added: Int, val fixed: Int, val dropped: Int,
        val keptUnmatched: Int, val skippedGaps: Int
    ) {
        val matchPct: Int get() = if (sheetChords == 0) 0 else matched * 100 / sheetChords
    }

    class Result(val notes: List<Note>, val report: Report)

    private class SChord(val beat: Double, val pitches: IntArray, val durs: DoubleArray)
    private class MChord(val time: Long, val notes: List<Note>, val pitches: IntArray)

    // ---- so khớp 2 tập cao độ (không tạo đối tượng mới trong vòng lặp nóng) ----
    private var sa = IntArray(64)   // sa[i] = chỉ số nốt MIDI ghép với nốt phổ i (-1 nếu không)
    private var ka = IntArray(64)   // loại ghép: 1 đúng hệt, 2 lệch quãng tám, 3 lệch nửa cung
    private var sb = IntArray(64)

    private fun matchSets(a: IntArray, b: IntArray): Float {
        if (a.size > sa.size) { sa = IntArray(a.size * 2); ka = IntArray(a.size * 2) }
        if (b.size > sb.size) sb = IntArray(b.size * 2)
        for (i in a.indices) { sa[i] = -1; ka[i] = 0 }
        for (j in b.indices) sb[j] = -1
        var total = 0f
        for (i in a.indices) for (j in b.indices) {
            if (sa[i] < 0 && sb[j] < 0 && a[i] == b[j]) { sa[i] = j; sb[j] = i; ka[i] = 1; total += 1f }
        }
        for (i in a.indices) if (sa[i] < 0) {
            var bj = -1; var bd = 999
            for (j in b.indices) if (sb[j] < 0 && (a[i] - b[j]) % 12 == 0) {
                val d = abs(a[i] - b[j]); if (d < bd) { bd = d; bj = j }
            }
            if (bj >= 0) { sa[i] = bj; sb[bj] = i; ka[i] = 2; total += 0.5f }
        }
        for (i in a.indices) if (sa[i] < 0) {
            for (j in b.indices) if (sb[j] < 0 && abs(a[i] - b[j]) == 1) { sa[i] = j; sb[j] = i; ka[i] = 3; total += 0.4f; break }
        }
        return 2f * total / (a.size + b.size)
    }

    private fun sheetChords(sheet: List<SheetNote>): List<SChord> {
        val sorted = sheet.sortedWith(compareBy({ it.beat }, { it.midi }))
        val out = ArrayList<SChord>()
        var i = 0
        while (i < sorted.size) {
            var j = i
            while (j < sorted.size && sorted[j].beat - sorted[i].beat <= 0.02) j++
            val grp = sorted.subList(i, j).distinctBy { it.midi }
            out.add(SChord(sorted[i].beat, IntArray(grp.size) { grp[it].midi }, DoubleArray(grp.size) { grp[it].durBeats }))
            i = j
        }
        return out
    }

    private fun midiChords(midi: List<Note>): List<MChord> {
        val sorted = midi.sortedBy { it.timeMs }
        val out = ArrayList<MChord>()
        var i = 0
        while (i < sorted.size) {
            var j = i
            while (j < sorted.size && sorted[j].timeMs - sorted[i].timeMs <= MIDI_CLUSTER_MS) j++
            val grp = sorted.subList(i, j).sortedBy { it.midi }
            out.add(MChord(sorted[i].timeMs, grp, IntArray(grp.size) { grp[it].midi }))
            i = j
        }
        return out
    }

    /** Căn chỉnh 2 chuỗi hợp âm; đầu/cuối chuỗi được bỏ trống miễn phí (phổ có thể chỉ là một đoạn của MIDI). */
    private fun align(sc: List<SChord>, mc: List<MChord>): Pair<IntArray, IntArray> {
        val n = sc.size; val m = mc.size
        val w = m + 1
        val trace = ByteArray((n + 1) * w)
        var prev = FloatArray(w)
        var cur = FloatArray(w)
        var bestScore = -1e9f; var bestI = 0; var bestJ = 0
        for (i in 1..n) {
            cur[0] = 0f
            val a = sc[i - 1].pitches
            for (j in 1..m) {
                val s = matchSets(a, mc[j - 1].pitches)
                var best = prev[j - 1] + (if (s >= THR) 3f * s - 1f else MISMATCH)
                var t: Byte = 1
                val u = prev[j] + GAP
                if (u > best) { best = u; t = 2 }
                val l = cur[j - 1] + GAP
                if (l > best) { best = l; t = 3 }
                cur[j] = best
                trace[i * w + j] = t
            }
            if (cur[m] > bestScore) { bestScore = cur[m]; bestI = i; bestJ = m }
            if (i == n) for (j in 1..m) if (cur[j] > bestScore) { bestScore = cur[j]; bestI = n; bestJ = j }
            val tmp = prev; prev = cur; cur = tmp
        }
        val matchS = IntArray(n) { -1 }
        val matchM = IntArray(m) { -1 }
        var i = bestI; var j = bestJ
        while (i > 0 && j > 0) {
            when (trace[i * w + j].toInt()) {
                1 -> {
                    if (matchSets(sc[i - 1].pitches, mc[j - 1].pitches) >= THR) { matchS[i - 1] = j - 1; matchM[j - 1] = i - 1 }
                    i--; j--
                }
                2 -> i--
                else -> j--
            }
        }
        return matchS to matchM
    }

    private fun near(times: LongArray?, t: Long, tol: Long): Boolean {
        if (times == null) return false
        var idx = java.util.Arrays.binarySearch(times, t)
        if (idx < 0) idx = -idx - 1
        if (idx < times.size && times[idx] - t <= tol) return true
        if (idx > 0 && t - times[idx - 1] <= tol) return true
        return false
    }

    /**
     * level 1: chỉ thêm nốt MIDI còn thiếu.
     * level 2: thêm nốt thiếu + sửa nốt sai quãng tám/nửa cung theo phổ.
     * level 3: như 2 + bỏ nốt MIDI hoàn toàn không có trong phổ (chỉ trong các hợp âm đã khớp).
     */
    fun fuse(midi: List<Note>, sheet: List<SheetNote>, level: Int): Result {
        val sc = sheetChords(sheet)
        val mc = midiChords(midi)
        val n = sc.size; val m = mc.size
        if (n == 0) throw IllegalArgumentException("AI không đọc được nốt nào từ phổ")
        if (m == 0) throw IllegalArgumentException("File MIDI không có nốt")
        if (n.toLong() * m > MAX_CELLS) throw IllegalArgumentException("Bài quá dài để ghép một lần ($n × $m hợp âm). Hãy dùng ít trang phổ hơn.")

        val (matchS, matchM) = align(sc, mc)

        // các mốc: (chỉ số hợp âm phổ, chỉ số hợp âm MIDI) tăng dần
        val aS = ArrayList<Int>(); val aM = ArrayList<Int>()
        for (i in 0 until n) if (matchS[i] >= 0) { aS.add(i); aM.add(matchS[i]) }
        val matched = aS.size
        val anchorOfMidi = IntArray(m) { -1 }
        for (k in aM.indices) anchorOfMidi[aM[k]] = k

        fun mpbAt(k: Int): Double {
            if (aS.size < 2) return 500.0
            val (x, y) = if (k + 1 < aS.size) k to k + 1 else k - 1 to k
            val db = sc[aS[y]].beat - sc[aS[x]].beat
            val dt = (mc[aM[y]].time - mc[aM[x]].time).toDouble()
            return if (db > 0 && dt > 0) (dt / db).coerceIn(150.0, 2000.0) else 500.0
        }

        val times = HashMap<Int, ArrayList<Long>>()
        for (nt in midi) times.getOrPut(nt.midi) { ArrayList() }.add(nt.timeMs)
        val timesArr = times.mapValues { e -> e.value.sorted().toLongArray() }

        val out = ArrayList<Note>()
        var added = 0; var fixed = 0; var dropped = 0; var kept = 0; var skipped = 0

        fun addNote(pitch: Int, t: Long, vel: Int, durMs: Double) {
            if (pitch !in 21..108) return
            if (near(timesArr[pitch], t, 120L)) return      // MIDI đã có đúng nốt này gần đó
            out.add(Note(t, pitch, 0, vel.coerceIn(1, 127), durMs.toLong().coerceIn(80L, 4000L)))
            added++
        }

        // 1) duyệt hợp âm MIDI
        for (j in 0 until m) {
            val ch = mc[j]
            val i = matchM[j]
            if (i < 0) { out.addAll(ch.notes); kept += ch.notes.size; continue }
            val sp = sc[i].pitches
            matchSets(sp, ch.pitches)
            val partnerOfSheet = sa.copyOf(sp.size)
            val kindOfSheet = ka.copyOf(sp.size)
            val midiUsed = BooleanArray(ch.notes.size)
            val avgVel = ch.notes.map { it.vel }.average().toInt().coerceIn(30, 127)
            val mpb = mpbAt(anchorOfMidi[j])
            for (s in sp.indices) {
                val mi = partnerOfSheet[s]
                if (mi >= 0) {
                    midiUsed[mi] = true
                    val nt = ch.notes[mi]
                    if (kindOfSheet[s] == 1 || level < 2) out.add(nt)
                    else { out.add(nt.copy(midi = sp[s])); fixed++ }
                } else if (level >= 1) {
                    addNote(sp[s], ch.time, avgVel, sc[i].durs[s] * mpb)
                }
            }
            for (mi in ch.notes.indices) if (!midiUsed[mi]) {
                if (level >= 3) dropped++ else out.add(ch.notes[mi])
            }
        }

        // 2) hợp âm phổ không khớp: chỉ chèn khi nằm giữa 2 mốc mà MIDI ở đó trống hoàn toàn (MIDI bỏ sót)
        if (level >= 1 && aS.size >= 2) {
            val aSarr = aS.toIntArray()
            for (i in 0 until n) if (matchS[i] < 0) {
                var pos = java.util.Arrays.binarySearch(aSarr, i)
                pos = -pos - 1                          // vị trí chèn: mốc sau là pos, mốc trước là pos-1
                if (pos <= 0 || pos >= aSarr.size) { skipped++; continue }
                val ka0 = pos - 1; val kb0 = pos
                if (aM[kb0] - aM[ka0] != 1) { skipped++; continue }   // giữa 2 mốc MIDI còn nốt khác -> mơ hồ, không đoán
                val bA = sc[aSarr[ka0]].beat; val bB = sc[aSarr[kb0]].beat
                val tA = mc[aM[ka0]].time.toDouble(); val tB = mc[aM[kb0]].time.toDouble()
                if (bB <= bA || tB <= tA) { skipped++; continue }
                val mpb = (tB - tA) / (bB - bA)
                val t = (tA + (sc[i].beat - bA) / (bB - bA) * (tB - tA)).toLong()
                for (s in sc[i].pitches.indices) addNote(sc[i].pitches[s], t, 80, sc[i].durs[s] * mpb)
            }
        }

        out.sortWith(compareBy({ it.timeMs }, { it.midi }))
        return Result(out, Report(n, m, matched, midi.size, out.size, added, fixed, dropped, kept, skipped))
    }
}
