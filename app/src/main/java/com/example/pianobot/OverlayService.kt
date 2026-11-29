package com.example.pianobot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

/** Bảng điều khiển nổi trên game: chọn bài, phát/dừng, tua, tốc độ, căn phím. Kéo bằng nút ≡. */
class OverlayService : Service() {
    private lateinit var wm: WindowManager
    private lateinit var panel: LinearLayout
    private lateinit var lp: WindowManager.LayoutParams
    private lateinit var title: TextView
    private lateinit var playBtn: Button
    private lateinit var seek: SeekBar
    private lateinit var timeTv: TextView
    private lateinit var speedTv: TextView
    private lateinit var body: LinearLayout
    private lateinit var blackBtn: Button
    private var calView: View? = null
    private var seeking = false
    private val ui = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() { refresh(); ui.postDelayed(this, 250) }
    }

    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, s: Int): Int = START_NOT_STICKY

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun small(t: String, onClick: () -> Unit) = Button(this).apply {
        text = t; textSize = 13f
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
        setPadding(dp(6), dp(4), dp(6), dp(4))
        setOnClickListener { onClick() }
    }

    private fun row(vararg v: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        v.forEach { addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)) }
    }

    private fun startFg() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("piano", "PianoBot", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "piano")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("PianoBot đang chạy")
            .setContentText("Bảng điều khiển nổi đang hiển thị")
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, n)
    }

    override fun onCreate() {
        super.onCreate()
        startFg()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        lp = WindowManager.LayoutParams(
            dp(170), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 0; y = dp(40) }

        val handle = TextView(this).apply {
            text = "≡"; textSize = 22f; setTextColor(Color.WHITE); setPadding(dp(6), 0, dp(10), 0)
            var dx = 0f; var dy = 0f; var sx = 0; var sy = 0
            setOnTouchListener { _, e ->
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { dx = e.rawX; dy = e.rawY; sx = lp.x; sy = lp.y }
                    MotionEvent.ACTION_MOVE -> {
                        lp.x = sx + (e.rawX - dx).toInt(); lp.y = sy + (e.rawY - dy).toInt()
                        wm.updateViewLayout(panel, lp)
                    }
                }
                true
            }
        }
        title = TextView(this).apply {
            textSize = 12f; setTextColor(Color.WHITE); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        val collapse = small("–") {}
        collapse.setOnClickListener {
            val show = body.visibility != View.VISIBLE
            body.visibility = if (show) View.VISIBLE else View.GONE
            collapse.text = if (show) "–" else "+"
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(handle)
            addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(collapse)
        }

        playBtn = small("▶") { Player.toggle(this) }
        seek = SeekBar(this).apply {
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) timeTv.text = fmt(p * 1000L) + " / " + fmt(Session.durationMs)
                }
                override fun onStartTrackingTouch(s: SeekBar?) { seeking = true }
                override fun onStopTrackingTouch(s: SeekBar?) {
                    seeking = false
                    Player.seek(this@OverlayService, (s?.progress ?: 0) * 1000L)
                }
            })
        }
        timeTv = TextView(this).apply { textSize = 11f; setTextColor(Color.WHITE); gravity = Gravity.CENTER }
        speedTv = TextView(this).apply { textSize = 13f; setTextColor(Color.WHITE); gravity = Gravity.CENTER }

        blackBtn = small("Phím đen: ...") { toggleBlack() }
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(row(small("⏮") { Session.step(this@OverlayService, -1) }, playBtn, small("⏭") { Session.step(this@OverlayService, 1) }))
            addView(seek)
            addView(timeTv)
            addView(row(small("−") { changeSpeed(-10) }, speedTv, small("+") { changeSpeed(10) }))
            addView(row(blackBtn))
            addView(row(small("Căn phím") { startCalibration() }, small("✕") { Player.stop(); stopSelf() }))
        }

        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.argb(170, 0, 0, 0))
            setPadding(dp(4), dp(4), dp(4), dp(4))
            addView(header)
            addView(body)
        }
        wm.addView(panel, lp)
        ui.post(tick)
    }

    private fun fmt(ms: Long): String {
        val s = ms / 1000
        return "%d:%02d".format(s / 60, s % 60)
    }

    private fun changeSpeed(d: Int) {
        val m = Session.meta ?: return
        Session.setSpeedPct(this, m.speed + d)
    }

    private fun toggleBlack() {
        if (Session.meta == null) return
        val was = Player.playing
        val pos = Player.positionMs()
        Player.stop()
        Session.update(this) { it.copy(black = !it.black) }
        Player.posMs = pos
        if (was) Player.play(this)
    }

    private fun refresh() {
        val m = Session.meta
        blackBtn.text = if (m?.cfg?.black == false) "Phím đen: TẮT" else "Phím đen: BẬT"
        
        title.text = m?.title ?: "Chưa chọn bài"
        playBtn.text = if (Player.playing) "⏸" else "▶"
        speedTv.text = "${m?.speed ?: 100}%"
        val dur = Session.durationMs
        seek.max = (dur / 1000).toInt().coerceAtLeast(1)
        if (!seeking) {
            val pos = Player.positionMs()
            seek.progress = (pos / 1000).toInt()
            timeTv.text = fmt(pos) + " / " + fmt(dur)
        }
    }

    private fun startCalibration() {
        if (calView != null) return
        val prompt = TextView(this).apply {
            textSize = 20f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            text = "Chạm vào GIỮA phím trắng DO (hàng TRÊN CÙNG)"
        }
        val v = LinearLayout(this).apply {
            setBackgroundColor(Color.argb(120, 0, 0, 0))
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            addView(prompt)
        }
        calView = v
        panel.visibility = View.GONE
        val clp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        wm.addView(v, clp)
        var step = 0
        var x0 = 0f
        var y0 = 0f
        v.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_DOWN) {
                if (step == 0) {
                    x0 = e.rawX; y0 = e.rawY; step = 1
                    prompt.text = "Giờ chạm vào GIỮA phím trắng XI (hàng DƯỚI CÙNG)"
                } else {
                    Calibration.save(this, x0, e.rawX, y0, e.rawY)
                    wm.removeView(v); calView = null
                    panel.visibility = View.VISIBLE
                }
            }
            true
        }
    }

    override fun onDestroy() {
        ui.removeCallbacks(tick)
        calView?.let { wm.removeView(it) }
        wm.removeView(panel)
        super.onDestroy()
    }
}
