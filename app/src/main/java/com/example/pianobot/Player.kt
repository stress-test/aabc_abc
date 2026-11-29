package com.example.pianobot

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast

/** Phát bản sắp xếp: hẹn giờ từng lần bấm, hỗ trợ dừng/tiếp tục, tua, đổi tốc độ khi đang phát. */
object Player {
    @Volatile var playing = false
    @Volatile var posMs = 0L
    @Volatile private var speed = 1.0
    @Volatile private var anchorReal = 0L
    @Volatile private var anchorPos = 0.0
    @Volatile private var gen = 0
    private val main = Handler(Looper.getMainLooper())

    /** 0 = dừng khi hết bài, 1 = lặp lại bài, 2 = sang bài kế tiếp */
    @Volatile var endMode = 0

    /** Bù độ trễ của hệ thống (ms): bấm sớm hơn để âm thanh trong game khớp đúng nhịp. */
    @Volatile var latencyMs = 0

    fun setSpeed(pct: Int) {
        if (playing) {
            val now = SystemClock.uptimeMillis()
            anchorPos = anchorPos + (now - anchorReal) * speed
            anchorReal = now
        }
        speed = pct / 100.0
    }

    fun positionMs(): Long {
        if (!playing) return posMs
        val p = anchorPos + (SystemClock.uptimeMillis() - anchorReal) * speed
        return p.toLong().coerceIn(0L, Session.durationMs)
    }

    private fun toast(ctx: Context, s: String) = main.post { Toast.makeText(ctx, s, Toast.LENGTH_LONG).show() }

    fun toggle(ctx: Context) { if (playing) stop() else play(ctx) }

    fun play(ctx: Context) {
        val app = ctx.applicationContext
        if (playing) return
        if (PianoService.instance == null) { toast(app, "Chưa bật Trợ năng cho PianoBot"); return }
        if (!Session.ensureLoaded(app)) { toast(app, "Chưa chọn bài hát"); return }
        val groups = Session.groups
        if (groups.isEmpty()) { toast(app, "Bài này không có nốt nào để đánh"); return }
        var start = posMs
        if (start >= groups.last().timeMs) start = 0
        val myGen = ++gen
        playing = true
        anchorPos = start.toDouble()
        anchorReal = SystemClock.uptimeMillis() + 800   // 0,8 giây chuẩn bị
        Thread { run(app, groups, myGen) }.apply { isDaemon = true; start() }
    }

    private fun run(app: Context, groups: List<Group>, myGen: Int) {
        var finished = false
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY)
            val cal = Calibration.load(app)
            var idx = groups.indexOfFirst { it.timeMs >= anchorPos }
            if (idx < 0) idx = groups.size
            while (idx < groups.size && gen == myGen) {
                val g = groups[idx]
                while (gen == myGen) {
                    val due = anchorReal + ((g.timeMs - anchorPos) / speed).toLong() - latencyMs
                    val wait = due - SystemClock.uptimeMillis()
                    if (wait <= 0) break
                    if (wait > 4) Thread.sleep(minOf(wait - 3, 40L)) else Thread.yield()   // 3-4ms cuối chờ sát để không bị trễ
                }
                if (gen != myGen) break
                posMs = g.timeMs
                PianoService.instance?.tap(g.keys.map { KeyMap.point(cal, it) })
                idx++
            }
            finished = idx >= groups.size && gen == myGen
        } catch (_: InterruptedException) {
        }
        if (gen == myGen) {
            playing = false
            if (finished) {
                posMs = 0
                when (endMode) {
                    1 -> main.post { play(app) }
                    2 -> main.post { Session.step(app, 1); play(app) }
                }
            }
        }
    }

    /** Dừng tại vị trí hiện tại (bấm ▶ để tiếp tục). */
    fun stop() {
        if (playing) posMs = positionMs()
        gen++
        playing = false
    }

    fun seek(ctx: Context, ms: Long) {
        val was = playing
        stop()
        posMs = ms.coerceIn(0L, Session.durationMs)
        if (was) play(ctx)
    }
}
