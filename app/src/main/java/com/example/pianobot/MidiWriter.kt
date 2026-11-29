package com.example.pianobot

import java.io.ByteArrayOutputStream

object MidiWriter {
    /** Ghi danh sách nốt thành file MIDI (format 0, 120 BPM, 480 tick/nốt đen => 1 ms = 0.96 tick). */
    fun write(notes: List<Note>): ByteArray {
        class Ev(val tick: Long, val order: Int, val b: IntArray)
        val evs = ArrayList<Ev>()
        for (n in notes) {
            val s = Math.round(n.timeMs * 0.96)
            val e = maxOf(s + 1, Math.round((n.timeMs + maxOf(n.durMs, 30L)) * 0.96))
            evs.add(Ev(s, 1, intArrayOf(0x90, n.midi and 0x7F, n.vel.coerceIn(1, 127))))
            evs.add(Ev(e, 0, intArrayOf(0x80, n.midi and 0x7F, 0)))
        }
        evs.sortWith(compareBy<Ev>({ it.tick }, { it.order }))
        val tr = ByteArrayOutputStream()
        fun vlq(v: Long) {
            var x = v
            val tmp = ArrayList<Int>()
            tmp.add((x and 0x7F).toInt()); x = x shr 7
            while (x > 0) { tmp.add(((x and 0x7F) or 0x80).toInt()); x = x shr 7 }
            for (i in tmp.indices.reversed()) tr.write(tmp[i])
        }
        vlq(0); tr.write(0xFF); tr.write(0x51); tr.write(3); tr.write(0x07); tr.write(0xA1); tr.write(0x20)
        var last = 0L
        for (e in evs) {
            vlq(e.tick - last); last = e.tick
            for (x in e.b) tr.write(x)
        }
        vlq(0); tr.write(0xFF); tr.write(0x2F); tr.write(0)
        val body = tr.toByteArray()
        val out = ByteArrayOutputStream()
        fun u32(v: Int) { out.write(v ushr 24); out.write(v ushr 16 and 0xFF); out.write(v ushr 8 and 0xFF); out.write(v and 0xFF) }
        fun u16(v: Int) { out.write(v ushr 8 and 0xFF); out.write(v and 0xFF) }
        out.write("MThd".toByteArray()); u32(6); u16(0); u16(1); u16(480)
        out.write("MTrk".toByteArray()); u32(body.size); out.write(body)
        return out.toByteArray()
    }

    fun fromRaw(raw: List<RawNote>): List<Note> = raw.sortedBy { it.startSec }.map {
        Note(Math.round(it.startSec * 1000), it.midi, 0,
            Math.round(it.amp * 127).toInt().coerceIn(1, 127),
            Math.round((it.endSec - it.startSec) * 1000))
    }
}
