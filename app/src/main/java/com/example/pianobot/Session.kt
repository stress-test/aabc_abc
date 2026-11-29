package com.example.pianobot

import android.content.Context

/** Bài đang được chọn + bản sắp xếp (các lần bấm) của nó. */
object Session {
    @Volatile var meta: SongMeta? = null
    @Volatile var groups: List<Group> = emptyList()
    var all: List<Note> = emptyList()
    var infos: List<TrackInfo> = emptyList()

    val durationMs: Long get() = groups.lastOrNull()?.timeMs ?: 0L

    fun open(ctx: Context, id: String): Boolean {
        val m = Library.get(ctx, id) ?: return false
        val midi = try { MidiParser.parse(Library.midiFile(ctx, id).readBytes()) } catch (_: Exception) { return false }
        Player.stop()
        all = midi.notes
        infos = Arranger.trackInfos(all, midi.names)
        if (m.cfg.tracks.isEmpty()) m.cfg = m.cfg.copy(tracks = Arranger.defaultTracks(infos))
        meta = m
        Player.posMs = 0
        Player.setSpeed(m.speed)
        groups = Arranger.build(all, m.cfg)
        ctx.getSharedPreferences("app", 0).edit().putString("last", id).apply()
        return true
    }

    fun ensureLoaded(ctx: Context): Boolean {
        if (meta != null) return true
        val last = ctx.getSharedPreferences("app", 0).getString("last", null) ?: return false
        return open(ctx, last)
    }

    fun update(ctx: Context, f: (ArrangeConfig) -> ArrangeConfig) {
        val m = meta ?: return
        m.cfg = f(m.cfg)
        Library.save(ctx, m)
        groups = Arranger.build(all, m.cfg)
    }

    fun autoTune(ctx: Context) {
        if (meta == null) return
        update(ctx) { Arranger.autoTune(all, it) }
    }

    fun setSpeedPct(ctx: Context, pct: Int) {
        val m = meta ?: return
        m.speed = pct.coerceIn(50, 200)
        Library.save(ctx, m)
        Player.setSpeed(m.speed)
    }

    fun step(ctx: Context, d: Int) {
        val list = Library.list(ctx)
        if (list.isEmpty()) return
        val i = list.indexOfFirst { it.id == meta?.id }
        val n = list[((if (i < 0) 0 else i) + d + list.size) % list.size]
        val was = Player.playing
        if (open(ctx, n.id) && was) Player.play(ctx)
    }

    fun forget() { meta = null; groups = emptyList(); all = emptyList(); infos = emptyList() }
}
