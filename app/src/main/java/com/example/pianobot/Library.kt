package com.example.pianobot

import android.content.Context
import android.util.DisplayMetrics
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class SongMeta(val id: String, var title: String, val source: String, var cfg: ArrangeConfig, var speed: Int = 100)

/** Thư viện bài hát: mỗi bài là 1 file .mid + 1 file .json lưu cài đặt riêng. */
object Library {
    private fun dir(ctx: Context) = File(ctx.filesDir, "songs").also { it.mkdirs() }
    fun midiFile(ctx: Context, id: String) = File(dir(ctx), "$id.mid")
    private fun metaFile(ctx: Context, id: String) = File(dir(ctx), "$id.json")

    fun list(ctx: Context): List<SongMeta> =
        (dir(ctx).listFiles { f -> f.name.endsWith(".json") } ?: emptyArray())
            .mapNotNull { f -> try { fromJson(f.nameWithoutExtension, JSONObject(f.readText())) } catch (_: Exception) { null } }
            .sortedBy { it.title.lowercase() }

    fun get(ctx: Context, id: String): SongMeta? = try {
        fromJson(id, JSONObject(metaFile(ctx, id).readText()))
    } catch (_: Exception) { null }

    fun save(ctx: Context, m: SongMeta) { metaFile(ctx, m.id).writeText(toJson(m).toString()) }

    fun omrFile(ctx: Context, id: String) = File(dir(ctx), "$id.omr.txt")

    fun delete(ctx: Context, id: String) { midiFile(ctx, id).delete(); metaFile(ctx, id).delete(); omrFile(ctx, id).delete() }

    /** Thêm bài từ byte của file MIDI. Ném lỗi nếu file hỏng hoặc không có nốt. */
    fun addMidi(ctx: Context, title: String, bytes: ByteArray, source: String): SongMeta {
        val midi = MidiParser.parse(bytes)
        if (midi.notes.isEmpty()) throw IllegalArgumentException("File không có nốt nhạc")
        return register(ctx, title, bytes, midi.notes, midi.notes.map { it.track }.toSet(), source, exact = true)
    }

    /** Thêm bài từ danh sách nốt (kết quả nhận diện mp3). */
    fun addNotes(ctx: Context, title: String, notes: List<Note>, source: String): SongMeta {
        if (notes.isEmpty()) throw IllegalArgumentException("Không nhận diện được nốt nào")
        return register(ctx, title, MidiWriter.write(notes), notes, setOf(0), source, exact = false)
    }

    /** Thêm bài đã ghép phổ giấy + MIDI. Giữ chế độ Nguyên bản (đánh mọi nốt). omrText = văn bản AI đã đọc từ phổ (để kiểm tra lại). */
    fun addFused(ctx: Context, title: String, notes: List<Note>, omrText: String): SongMeta {
        if (notes.isEmpty()) throw IllegalArgumentException("Không có nốt nào sau khi ghép")
        val m = register(ctx, title, MidiWriter.write(notes), notes, setOf(0), "fused", exact = true)
        try { omrFile(ctx, m.id).writeText(omrText) } catch (_: Exception) {}
        return m
    }

    private fun register(ctx: Context, title: String, bytes: ByteArray, notes: List<Note>, tracks: Set<Int>, source: String, exact: Boolean): SongMeta {
        val id = newId(ctx)
        midiFile(ctx, id).writeBytes(bytes)
        val base = ArrangeConfig(tracks = tracks)
        val cfg = if (exact) base.copy(exact = true) else Arranger.autoTune(notes, base)
        val m = SongMeta(id, title, source, cfg)
        save(ctx, m)
        return m
    }

    private fun newId(ctx: Context): String {
        var id: String
        do { id = "s" + java.lang.Long.toString(System.currentTimeMillis(), 36) + (0..99).random() } while (metaFile(ctx, id).exists())
        return id
    }

    private fun toJson(m: SongMeta) = JSONObject().apply {
        put("title", m.title); put("source", m.source); put("speed", m.speed)
        val c = m.cfg
        put("tracks", JSONArray(c.tracks.toList()))
        put("maxNotes", c.maxNotes); put("minVel", c.minVel); put("minGap", c.minGap)
        put("fold", c.fold); put("black", c.black); put("auto", c.auto); put("transpose", c.transpose); put("exact", c.exact); put("autoKey", c.autoKey); put("maxTouch", c.maxTouch); put("v", 4)
    }

    private fun fromJson(id: String, j: JSONObject): SongMeta {
        val ta = j.optJSONArray("tracks") ?: JSONArray()
        val tracks = (0 until ta.length()).map { ta.getInt(it) }.toSet()
        val cfg = ArrangeConfig(
            tracks, j.optInt("maxNotes", 3), j.optInt("minVel", 40), j.optInt("minGap", 70),
            j.optBoolean("fold", false), if (j.optInt("v", 0) < 4) true else j.optBoolean("black", true), j.optBoolean("auto", true), j.optInt("transpose", 0), j.optBoolean("exact", true), j.optBoolean("autoKey", true), j.optInt("maxTouch", 10)
        )
        return SongMeta(id, j.optString("title", id), j.optString("source", "mid"), cfg, j.optInt("speed", 100))
    }
}

/** Vị trí 4 mốc căn phím, lưu theo máy. */
object Calibration {
    fun load(ctx: Context): Calib {
        val dm: DisplayMetrics = ctx.resources.displayMetrics
        val w = maxOf(dm.widthPixels, dm.heightPixels).toFloat()
        val h = minOf(dm.widthPixels, dm.heightPixels).toFloat()
        val p = ctx.getSharedPreferences("cal", 0)
        return Calib(
            p.getFloat("x0", 0.233f * w), p.getFloat("x1", 0.792f * w),
            p.getFloat("y0", 0.252f * h), p.getFloat("y2", 0.711f * h)
        )
    }

    fun save(ctx: Context, x0: Float, x1: Float, y0: Float, y2: Float) {
        ctx.getSharedPreferences("cal", 0).edit()
            .putFloat("x0", x0).putFloat("x1", x1).putFloat("y0", y0).putFloat("y2", y2).apply()
    }
}
