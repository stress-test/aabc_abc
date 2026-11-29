package com.example.pianobot

import kotlin.math.abs

class Group(val timeMs: Long, val keys: List<Int>)
class TrackInfo(val index: Int, val name: String, val count: Int, val avgPitch: Int)

class ArrangeConfig(
    val tracks: Set<Int> = emptySet(),
    val maxNotes: Int = 3,
    val minVel: Int = 40,
    val minGap: Int = 70,
    val fold: Boolean = false,
    val black: Boolean = true,
    val auto: Boolean = true,
    val transpose: Int = 0,
    val exact: Boolean = false,
    val autoKey: Boolean = true,
    val maxTouch: Int = 10
) {
    fun copy(
        tracks: Set<Int> = this.tracks, maxNotes: Int = this.maxNotes, minVel: Int = this.minVel,
        minGap: Int = this.minGap, fold: Boolean = this.fold, black: Boolean = this.black,
        auto: Boolean = this.auto, transpose: Int = this.transpose, exact: Boolean = this.exact, autoKey: Boolean = this.autoKey, maxTouch: Int = this.maxTouch
    ) = ArrangeConfig(tracks, maxNotes, minVel, minGap, fold, black, auto, transpose, exact, autoKey, maxTouch)
}

/** Biến danh sách nốt MIDI thành chuỗi các lần bấm phù hợp với đàn 36 phím trong game. */
object Arranger {
    val PRESETS = listOf(          // (số nốt tối đa, khoảng cách tối thiểu ms)
        1 to 100, 3 to 70, 5 to 50
    )

    fun trackInfos(all: List<Note>, names: Map<Int, String> = emptyMap()): List<TrackInfo> =
        all.groupBy { it.track }.map { (i, l) ->
            TrackInfo(i, names[i] ?: "", l.size, l.sumOf { it.midi } / l.size)
        }.sortedBy { it.index }

    /** Chọn track giai điệu: track cao độ trung bình cao nhất trong các track có số nốt đáng kể. */
    fun defaultTracks(infos: List<TrackInfo>): Set<Int> {
        val maxC = infos.maxOfOrNull { it.count } ?: return emptySet()
        val pick = infos.filter { it.count * 10 >= maxC * 3 }.maxByOrNull { it.avgPitch } ?: return emptySet()
        return setOf(pick.index)
    }

    private fun pick(g: List<Pair<Int, Int>>, maxN: Int, auto: Boolean): List<Int> {
        val best = g.groupBy { it.first }.map { (p, l) -> p to l.maxOf { it.second } }
        if (!auto) return best.map { it.first }.sortedDescending().take(maxN)
        // bỏ "bội âm ma": nốt cao hơn nốt khác đúng 1, 1.5 hay 2 quãng tám mà yếu hơn hẳn
        val keep = best.filter { (p, v) ->
            best.none { (q, w) -> (p - q == 12 || p - q == 19 || p - q == 24) && v < w * 0.75 }
        }.sortedByDescending { it.first }
        if (keep.size <= maxN) return keep.map { it.first }
        val chosen = LinkedHashSet<Int>()
        chosen.add(keep.first().first)                 // giai điệu = nốt cao nhất
        if (maxN >= 2) chosen.add(keep.last().first)   // bass = nốt thấp nhất
        keep.sortedByDescending { it.second }.forEach { if (chosen.size < maxN) chosen.add(it.first) }
        return chosen.toList()
    }

    /** Khi đàn không có phím đen: chọn giọng (dịch -5..+6 nửa cung) để nhiều nốt trùng phím trắng nhất; hòa thì ưu tiên giữ nguyên giọng. */
    private fun bestKeyShift(pitches: List<Int>): Int {
        var best = 0
        var bestWhite = -1
        var bestRange = -1
        for (s in -5..6) {
            val moved = pitches.map { it + s }
            val white = moved.count { KeyMap.isWhite(it) }
            val oct = KeyMap.bestOctaveShift(moved)
            val range = moved.count { it + oct in KeyMap.BASE until KeyMap.BASE + KeyMap.SPAN }
            val better = white > bestWhite || (white == bestWhite && (range > bestRange || (range == bestRange && abs(s) < abs(best))))
            if (better) { bestWhite = white; bestRange = range; best = s }
        }
        return best
    }

    /** Nốt thăng/giáng không có phím: làm tròn lên hay xuống? Chọn phím trắng bên cạnh mà bài hát dùng nhiều hơn. */
    fun roundUpSet(pitches: List<Int>, shift: Int): Set<Int> {
        val h = IntArray(12)
        pitches.forEach { h[((it + shift) % 12 + 12) % 12]++ }
        return setOf(1, 3, 6, 8, 10).filter { h[it + 1] > h[it - 1] }.toSet()
    }

    /** Tổng mức dịch (nửa cung) áp dụng cho bài: dịch giọng thủ công + tự đổi giọng về phím trắng + dịch quãng tám cho vừa dải. */
    fun totalShift(pitches: List<Int>, c: ArrangeConfig): Int {
        var semis = c.transpose
        if (!c.black && c.autoKey) semis += bestKeyShift(pitches.map { it + c.transpose })
        return semis + KeyMap.bestOctaveShift(pitches.map { it + semis })
    }

    /** Giữ tối đa n phím cho 1 lần bấm: ưu tiên nốt cao nhất và thấp nhất, rồi đến các nốt còn lại từ cao xuống thấp. */
    fun limitKeys(keys: List<Int>, n: Int): List<Int> {
        if (keys.size <= n) return keys
        val s = keys.sortedDescending()
        val out = LinkedHashSet<Int>()
        out.add(s.first())
        if (n >= 2) out.add(s.last())
        for (k in s) if (out.size < n) out.add(k)
        return out.toList()
    }

    /** Chế độ nguyên bản: đánh MỌI nốt trong file đúng thời điểm, không lọc, không giới hạn số nốt (tối đa 10 ngón). */
    private fun buildExact(all: List<Note>, c: ArrangeConfig): List<Group> {
        val notes = all.filter { it.track in c.tracks }.sortedBy { it.timeMs }
        if (notes.isEmpty()) return emptyList()
        val shift = totalShift(notes.map { it.midi }, c)
        val up = roundUpSet(notes.map { it.midi }, shift)

        val out = ArrayList<Group>()
        var curTime = -1000L
        var cur = ArrayList<Int>()
        fun flush() {
            if (cur.isEmpty()) return
            val keys = cur.mapNotNull { KeyMap.keyOrNull(it, true, c.black, up) }.distinct()
            cur = ArrayList()
            if (keys.isEmpty()) return
            val last = out.lastOrNull()
            if (last != null && curTime - last.timeMs < 40) {      // 2 lần bấm sát nhau quá sẽ hủy nhau (lần bấm mới hủy lần đang chạy 30ms): gộp lại
                out[out.size - 1] = Group(last.timeMs, limitKeys((last.keys + keys).distinct(), c.maxTouch))
            } else out.add(Group(curTime, limitKeys(keys, c.maxTouch)))
        }
        for (n in notes) {
            if (n.timeMs - curTime > 15) { flush(); curTime = n.timeMs }
            cur.add(n.midi + shift)
        }
        flush()
        return out
    }

    class Report(val total: Int, val exactOctave: Int, val folded: Int, val accidental: Int)

    /** Thống kê chế độ nguyên bản: bao nhiêu nốt đúng quãng tám, bao nhiêu bị gập quãng tám, bao nhiêu nốt thăng/giáng bị làm tròn (khi đàn không có phím đen). */
    fun exactReport(all: List<Note>, c: ArrangeConfig): Report {
        val notes = all.filter { it.track in c.tracks }
        if (notes.isEmpty()) return Report(0, 0, 0, 0)
        val shift = totalShift(notes.map { it.midi }, c)
        val inRange = notes.count { it.midi + shift in KeyMap.BASE until KeyMap.BASE + KeyMap.SPAN }
        val acc = if (c.black) 0 else notes.count { !KeyMap.isWhite(it.midi + shift) }
        return Report(notes.size, inRange, notes.size - inRange, acc)
    }

    fun build(all: List<Note>, c: ArrangeConfig): List<Group> {
        if (c.exact) return buildExact(all, c)
        var notes = all.filter { it.track in c.tracks && it.vel >= c.minVel }
        if (c.auto && notes.isNotEmpty()) {
            val vs = notes.map { it.vel }.sorted()
            val th = vs[vs.size * 15 / 100]
            notes = notes.filter { it.vel >= th && it.durMs >= 60 }
        }
        notes = notes.sortedBy { it.timeMs }
        if (notes.isEmpty()) return emptyList()

        val shift = totalShift(notes.map { it.midi }, c)
        val up = roundUpSet(notes.map { it.midi }, shift)

        val out = ArrayList<Group>()
        val lastKeyTime = HashMap<Int, Long>()
        var lastPlayed = -100000L
        var curTime = -1000L
        var cur = ArrayList<Pair<Int, Int>>()

        fun flush() {
            val g = cur
            cur = ArrayList()
            if (g.isEmpty() || curTime - lastPlayed < c.minGap) return
            var keys = pick(g, c.maxNotes, c.auto).mapNotNull { KeyMap.keyOrNull(it, c.fold, c.black, up) }.distinct()
            if (c.auto) keys = keys.filter { curTime - (lastKeyTime[it] ?: -100000L) >= 100 }
            if (keys.isEmpty()) return
            keys.forEach { lastKeyTime[it] = curTime }
            out.add(Group(curTime, keys))
            lastPlayed = curTime
        }
        for (n in notes) {
            if (n.timeMs - curTime > 40) { flush(); curTime = n.timeMs }
            cur.add((n.midi + shift) to n.vel)
        }
        flush()
        return out
    }

    /** Mật độ lần bấm cao nhất trong 1 giây (phân vị 95) - thước đo độ "khó" của bản sắp xếp. */
    fun density(groups: List<Group>): Int {
        if (groups.isEmpty()) return 0
        val counts = ArrayList<Int>()
        var j = 0
        for (i in groups.indices) {
            while (groups[i].timeMs - groups[j].timeMs >= 1000) j++
            counts.add(i - j + 1)
        }
        counts.sort()
        return counts[(counts.size * 95 / 100).coerceAtMost(counts.size - 1)]
    }

    /** Tự tối ưu: chọn bản sắp xếp đầy đủ nhất mà vẫn đánh được (không quá 8 lần bấm/giây ở 95% thời gian). */
    fun autoTune(all: List<Note>, c: ArrangeConfig, limit: Int = 8): ArrangeConfig {
        for ((n, gap) in PRESETS.reversed()) {
            val t = c.copy(maxNotes = n, minGap = gap, exact = false)
            if (density(build(all, t)) <= limit) return t
        }
        val (n, gap) = PRESETS.first()
        return c.copy(maxNotes = n, minGap = maxOf(gap, 120), exact = false)
    }
}
