package com.example.pianobot

import kotlin.math.max
import kotlin.math.min

class RawNote(val startSec: Double, val endSec: Double, val midi: Int, val amp: Double)

/**
 * Chuyển âm thanh (mono, 22050 Hz) thành nốt nhạc bằng mô hình Basic Pitch (Spotify, Apache-2.0).
 * Phần chạy mô hình được truyền vào qua [infer] để phần còn lại không phụ thuộc Android.
 */
object BasicPitch {
    const val SR = 22050
    const val HOP = 256
    const val WIN = SR * 2 - HOP        // 43844 mẫu mỗi cửa sổ
    const val OVERLAP = 30 * HOP
    const val STRIDE = WIN - OVERLAP    // 36164
    const val OUT_FRAMES = 172
    const val CUT = 15                  // số frame bỏ ở mỗi đầu cửa sổ
    const val KEEP = OUT_FRAMES - 2 * CUT // 142
    const val BINS = 88
    const val MIDI_OFFSET = 21

    /** infer: cửa sổ 43844 mẫu -> (note[172][88], onset[172][88]) */
    fun transcribe(
        audio: FloatArray,
        infer: (FloatArray) -> Pair<Array<FloatArray>, Array<FloatArray>>,
        progress: (Int, Int) -> Unit = { _, _ -> }
    ): List<RawNote> {
        val pad = OVERLAP / 2
        val total = audio.size + pad
        val nWin = (total + STRIDE - 1) / STRIDE
        val frames = Array(nWin * KEEP) { FloatArray(BINS) }
        val onsets = Array(nWin * KEEP) { FloatArray(BINS) }
        val win = FloatArray(WIN)
        for (w in 0 until nWin) {
            val start = w * STRIDE
            for (i in 0 until WIN) {
                val src = start + i - pad
                win[i] = if (src >= 0 && src < audio.size) audio[src] else 0f
            }
            val (n, o) = infer(win)
            for (j in 0 until KEEP) {
                System.arraycopy(n[CUT + j], 0, frames[w * KEEP + j], 0, BINS)
                System.arraycopy(o[CUT + j], 0, onsets[w * KEEP + j], 0, BINS)
            }
            progress(w + 1, nWin)
        }
        val t = min(audio.size / HOP, frames.size)
        return decode(frames.copyOfRange(0, t), onsets.copyOfRange(0, t))
    }

    /** Thời gian thật (giây) của frame f, đã bù độ lệch do cắt chồng lấn giữa các cửa sổ. */
    fun frameTime(f: Int): Double = (f.toLong() * HOP - (f / KEEP).toLong() * (KEEP * HOP - STRIDE)) / SR.toDouble()

    fun decode(frames: Array<FloatArray>, onsets: Array<FloatArray>): List<RawNote> =
        NoteDecoder.decode(frames, onsets).map {
            RawNote(frameTime(it.start), frameTime(it.end), it.midi, it.amp)
        }
}

/** Bản port của output_to_notes_polyphonic (basic-pitch), kết quả trùng khớp với bản gốc. */
object NoteDecoder {
    class Ev(val start: Int, val end: Int, val midi: Int, val amp: Double)

    fun decode(
        framesIn: Array<FloatArray>, onsetsIn: Array<FloatArray>,
        onsetThresh: Double = 0.5, frameThresh: Double = 0.3, minLen: Int = 11, energyTol: Int = 11
    ): List<Ev> {
        val T = framesIn.size
        val B = BasicPitch.BINS
        if (T < 3) return emptyList()
        val fr = DoubleArray(T * B)
        val on = DoubleArray(T * B)
        for (t in 0 until T) for (f in 0 until B) {
            fr[t * B + f] = framesIn[t][f].toDouble()
            on[t * B + f] = onsetsIn[t][f].toDouble()
        }

        // onset suy ra từ biến thiên biên độ frame
        var maxOn = 0.0
        for (v in on) if (v > maxOn) maxOn = v
        val fd = DoubleArray(T * B)
        var maxFd = 0.0
        for (t in 2 until T) for (f in 0 until B) {
            val d1 = fr[t * B + f] - fr[(t - 1) * B + f]
            val d2 = fr[t * B + f] - fr[(t - 2) * B + f]
            val d = max(0.0, min(d1, d2))
            fd[t * B + f] = d
            if (d > maxFd) maxFd = d
        }
        val on2 = DoubleArray(T * B)
        for (i in on2.indices) {
            val scaled = if (maxFd > 0) (maxOn * fd[i]) / maxFd else 0.0
            on2[i] = max(on[i], scaled)
        }

        val rem = fr.copyOf()
        val out = ArrayList<Ev>()

        fun clearAround(t0: Int, t1: Int, f: Int) {
            for (t in t0 until t1) {
                rem[t * B + f] = 0.0
                if (f < B - 1) rem[t * B + f + 1] = 0.0
                if (f > 0) rem[t * B + f - 1] = 0.0
            }
        }
        fun mean(s: Int, e: Int, f: Int): Double {
            var sum = 0.0
            for (t in s until e) sum += fr[t * B + f]
            return sum / (e - s)
        }

        // đi ngược thời gian qua các đỉnh onset
        for (s in T - 1 downTo 0) {
            if (s < 1 || s > T - 2) continue
            for (f in B - 1 downTo 0) {
                val v = on2[s * B + f]
                if (v < onsetThresh) continue
                if (!(v > on2[(s - 1) * B + f] && v > on2[(s + 1) * B + f])) continue
                if (s >= T - 1) continue
                var i = s + 1
                var k = 0
                while (i < T - 1 && k < energyTol) {
                    if (rem[i * B + f] < frameThresh) k++ else k = 0
                    i++
                }
                i -= k
                if (i - s <= minLen) continue
                clearAround(s, i, f)
                out.add(Ev(s, i, f + BasicPitch.MIDI_OFFSET, mean(s, i, f)))
            }
        }

        // "melodia trick": nhặt các đoạn năng lượng còn lại, từ mạnh đến yếu
        val cand = ArrayList<Int>()
        for (i in rem.indices) if (rem[i] > frameThresh) cand.add(i)
        cand.sortWith(Comparator { a, b ->
            val c = rem[b].compareTo(rem[a])
            if (c != 0) c else a.compareTo(b)
        })
        for (c in cand) {
            if (rem[c] <= frameThresh) continue
            val iMid = c / B
            val f = c % B
            rem[c] = 0.0
            var i = iMid + 1
            var k = 0
            while (i < T - 1 && k < energyTol) {
                if (rem[i * B + f] < frameThresh) k++ else k = 0
                rem[i * B + f] = 0.0
                if (f < B - 1) rem[i * B + f + 1] = 0.0
                if (f > 0) rem[i * B + f - 1] = 0.0
                i++
            }
            val iEnd = i - 1 - k
            i = iMid - 1
            k = 0
            while (i > 0 && k < energyTol) {
                if (rem[i * B + f] < frameThresh) k++ else k = 0
                rem[i * B + f] = 0.0
                if (f < B - 1) rem[i * B + f + 1] = 0.0
                if (f > 0) rem[i * B + f - 1] = 0.0
                i--
            }
            val iStart = i + 1 + k
            if (iEnd - iStart <= minLen) continue
            out.add(Ev(iStart, iEnd, f + BasicPitch.MIDI_OFFSET, mean(iStart, iEnd, f)))
        }
        return out
    }
}
