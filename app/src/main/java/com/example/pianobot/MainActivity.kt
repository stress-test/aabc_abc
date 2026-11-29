package com.example.pianobot

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.text.InputType
import java.io.File
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var progressText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var listBox: LinearLayout
    private lateinit var settingsBox: LinearLayout
    private lateinit var fuseBox: LinearLayout
    private val sheetFiles = ArrayList<File>()
    private var refMidi: ByteArray? = null
    private var refMidiName = ""
    private var useCurrentMidi = false
    private var fuseLevel = 1
    private var provider = 1   // 0 = Claude, 1 = Gemini (có gói miễn phí)
    private val ui = Handler(Looper.getMainLooper())

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun btn(t: String, f: () -> Unit) = Button(this).apply { text = t; setOnClickListener { f() } }

    private fun label(t: String, size: Float = 16f) = TextView(this).apply { text = t; textSize = size }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val pad = dp(16)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
        }
        status = label("")
        progressText = label("", 14f)
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; visibility = android.view.View.GONE }
        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        settingsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fuseBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        root.addView(label("PianoBot", 26f))
        root.addView(label("1. Cài đặt (làm 1 lần)", 18f))
        root.addView(btn("Bật Trợ năng (tìm PianoBot → Bật)") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        root.addView(btn("Cấp quyền hiện trên ứng dụng khác") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })
        root.addView(status)
        root.addView(label("\n2. Thư viện bài hát", 18f))
        root.addView(btn("➕ Thêm bài (MIDI hoặc MP3/âm thanh)") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }, 1)
        })
        root.addView(progressText)
        root.addView(progressBar)
        root.addView(listBox)
        root.addView(settingsBox)
        root.addView(label("\n3. Ghép phổ giấy + MIDI bằng AI (tuỳ chọn)", 18f))
        root.addView(fuseBox)
        root.addView(label("\n4. Chơi", 18f))
        root.addView(btn("Hiện bảng điều khiển nổi (rồi mở game)") {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Cấp quyền hiện trên ứng dụng khác trước", Toast.LENGTH_SHORT).show()
            } else if (!Session.ensureLoaded(this)) {
                Toast.makeText(this, "Hãy thêm và chọn một bài trước", Toast.LENGTH_SHORT).show()
            } else startForegroundService(Intent(this, OverlayService::class.java))
        })
        root.addView(label(
            "\nTrong game: mở bàn phím đàn, bấm \"Căn phím\" trên bảng nổi, chạm GIỮA phím DO hàng trên cùng rồi GIỮA phím XI hàng dưới cùng. " +
                "Kéo bảng bằng nút ≡ sang vùng trống bên trái. Bấm ▶ để đánh.", 14f))
        setContentView(ScrollView(this).apply { addView(root) })

        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        Player.endMode = getSharedPreferences("app", 0).getInt("endMode", 0)
        Player.latencyMs = getSharedPreferences("app", 0).getInt("latency", 0)
        Session.ensureLoaded(this)
        refreshAll()
    }

    override fun onResume() { super.onResume(); refreshStatus() }

    private fun refreshAll() { refreshStatus(); refreshList(); buildSettings(); buildFuseBox() }

    private fun refreshStatus() {
        status.text = "Trợ năng: " + (if (PianoService.instance != null) "đã bật ✓" else "chưa bật") +
            "\nHiện trên ứng dụng khác: " + (if (Settings.canDrawOverlays(this)) "đã cấp ✓" else "chưa cấp")
    }

    private fun refreshList() {
        listBox.removeAllViews()
        val songs = Library.list(this)
        if (songs.isEmpty()) { listBox.addView(label("Chưa có bài nào. Bấm ➕ để thêm.", 14f)); return }
        for (s in songs) {
            val cur = Session.meta?.id == s.id
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(TextView(this).apply {
                text = (if (cur) "● " else "○ ") + s.title + when (s.source) { "audio" -> "  (từ mp3)"; "fused" -> "  (ghép phổ)"; else -> "" }
                textSize = 16f
                setPadding(0, dp(10), 0, dp(10))
                setOnClickListener { Session.open(this@MainActivity, s.id); refreshList(); buildSettings() }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(btn("Xóa") {
                AlertDialog.Builder(this).setMessage("Xóa \"${s.title}\"?")
                    .setPositiveButton("Xóa") { _, _ ->
                        if (Session.meta?.id == s.id) { Player.stop(); Session.forget() }
                        Library.delete(this, s.id); refreshList(); buildSettings()
                    }.setNegativeButton("Hủy", null).show()
            })
            listBox.addView(row)
        }
    }

    private fun buildSettings() {
        settingsBox.removeAllViews()
        val m = Session.meta ?: return
        val c = m.cfg
        settingsBox.addView(label("\nCài đặt riêng cho: ${m.title}", 17f))

        val presets = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun preset(t: String, f: () -> Unit) =
            presets.addView(btn(t) { f(); buildSettings() }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        preset("Nguyên bản") { Session.update(this) { it.copy(exact = true) } }
        preset("Giai điệu") { Session.update(this) { it.copy(maxNotes = 1, minGap = 100, exact = false) } }
        preset("Cân bằng") { Session.update(this) { it.copy(maxNotes = 3, minGap = 70, exact = false) } }
        preset("Đầy đủ") { Session.update(this) { it.copy(maxNotes = 5, minGap = 50, exact = false) } }
        preset("Tự tối ưu") { Session.autoTune(this) }
        settingsBox.addView(presets)

        if (Session.infos.size > 1) {
            settingsBox.addView(label("Track nhạc cụ (nên chọn track giai điệu):", 14f))
            Session.infos.forEach { t ->
                settingsBox.addView(CheckBox(this).apply {
                    text = "Track ${t.index} ${t.name}: ${t.count} nốt, cao độ TB ${t.avgPitch}"
                    isChecked = t.index in c.tracks
                    setOnCheckedChangeListener { _, on ->
                        Session.update(this@MainActivity) { cfg -> cfg.copy(tracks = if (on) cfg.tracks + t.index else cfg.tracks - t.index) }
                        buildSettings()
                    }
                })
            }
        }

        if (c.exact) {
            val r = Arranger.exactReport(Session.all, c)
            settingsBox.addView(label("Chế độ NGUYÊN BẢN: đánh mọi nốt trong file, không lọc, không bỏ nốt.\n" +
                "${r.exactOctave}/${r.total} nốt đúng quãng tám gốc" +
                (if (r.folded > 0) ", ${r.folded} nốt nằm ngoài dải 3 quãng tám của đàn nên bị gập quãng tám" else "") +
                (if (r.accidental > 0) ", ${r.accidental} nốt thăng/giáng không có phím nên bị hạ nửa cung" else "") + ".", 14f))
            settingsBox.addView(btn("Phím đen trong game: " + if (c.black) "CÓ (36 phím)" else "KHÔNG (21 phím)") {
                Session.update(this) { it.copy(black = !it.black) }; buildSettings()
            })
            if (!c.black) settingsBox.addView(btn("Tự đổi giọng cho vừa phím trắng: " + if (c.autoKey) "BẬT" else "TẮT") {
                Session.update(this) { it.copy(autoKey = !it.autoKey) }; buildSettings()
            })
            settingsBox.addView(btn("Số phím bấm cùng lúc tối đa: ${c.maxTouch}") {
                val next = if (c.maxTouch >= 10) 1 else c.maxTouch + 1
                Session.update(this) { it.copy(maxTouch = next) }; buildSettings()
            })
            addTranspose(c)
            addFooter()
            return
        }

        fun cycle(name: String, cur: Int, opts: IntArray, unit: String, set: (ArrangeConfig, Int) -> ArrangeConfig) {
            settingsBox.addView(btn("$name: $cur$unit") {
                val next = opts[(opts.indexOf(cur) + 1) % opts.size]
                Session.update(this) { set(it, next) }; buildSettings()
            })
        }
        cycle("Số nốt tối đa cùng lúc", c.maxNotes, intArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10), "") { cfg, v -> cfg.copy(maxNotes = v) }
        cycle("Bỏ nốt nhẹ hơn (velocity)", c.minVel, intArrayOf(0, 40, 50, 60, 70), "") { cfg, v -> cfg.copy(minVel = v) }
        cycle("Khoảng cách tối thiểu giữa 2 lần bấm", c.minGap, intArrayOf(50, 70, 100, 150, 200, 300), " ms") { cfg, v -> cfg.copy(minGap = v) }

        fun toggle(name: String, on: Boolean, offText: String, set: (ArrangeConfig, Boolean) -> ArrangeConfig) {
            settingsBox.addView(btn("$name: " + if (on) "BẬT" else offText) {
                Session.update(this) { set(it, !on) }; buildSettings()
            })
        }
        toggle("Tự động làm sạch nốt", c.auto, "TẮT") { cfg, v -> cfg.copy(auto = v) }
        toggle("Phím đen trong game", c.black, "KHÔNG (21 phím)") { cfg, v -> cfg.copy(black = v) }
        if (!c.black) toggle("Tự đổi giọng cho vừa phím trắng", c.autoKey, "TẮT") { cfg, v -> cfg.copy(autoKey = v) }
        toggle("Gập nốt ngoài dải vào đàn", c.fold, "TẮT (bỏ nốt)") { cfg, v -> cfg.copy(fold = v) }

        addTranspose(c)
        addFooter()
    }

    private fun addTranspose(c: ArrangeConfig) {
        val tr = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        tr.addView(btn("−") { Session.update(this) { it.copy(transpose = (it.transpose - 1).coerceIn(-12, 12)) }; buildSettings() })
        tr.addView(TextView(this).apply { text = "  Dịch giọng: ${if (c.transpose > 0) "+" else ""}${c.transpose} nửa cung  "; textSize = 15f })
        tr.addView(btn("+") { Session.update(this) { it.copy(transpose = (it.transpose + 1).coerceIn(-12, 12)) }; buildSettings() })
        settingsBox.addView(tr)

    }

    private fun addFooter() {
        val modes = arrayOf("Hết bài thì dừng", "Hết bài thì lặp lại bài", "Hết bài thì sang bài kế")
        settingsBox.addView(btn(modes[Player.endMode]) {
            Player.endMode = (Player.endMode + 1) % 3
            getSharedPreferences("app", 0).edit().putInt("endMode", Player.endMode).apply()
            buildSettings()
        })

        val lat = intArrayOf(0, 10, 20, 30, 50, 80, 120)
        settingsBox.addView(btn("Bù độ trễ (bấm sớm hơn): ${Player.latencyMs} ms") {
            Player.latencyMs = lat[(lat.indexOf(Player.latencyMs) + 1) % lat.size]
            getSharedPreferences("app", 0).edit().putInt("latency", Player.latencyMs).apply()
            buildSettings()
        })

        val g = Session.groups
        val dens = Arranger.density(g)
        val sec = Session.durationMs / 1000
        settingsBox.addView(label(
            "→ ${g.size} lần bấm, dài ${sec / 60}:${"%02d".format(sec % 60)}, tối đa khoảng $dens lần bấm/giây" +
                if (dens > 9) "\n⚠ Hơi dày, có thể bị sót nốt: hãy bấm \"Tự tối ưu\" hoặc \"Giai điệu\"." else "", 14f))
    }

    // ---------------------------------------------------------------- Ghép phổ giấy + MIDI bằng AI

    private fun prefs() = getSharedPreferences("ai", 0)

    private fun buildFuseBox() {
        fuseBox.removeAllViews()
        provider = prefs().getInt("provider", 1)
        fuseBox.addView(label("AI đọc phổ giấy (ảnh/PDF), rồi đối chiếu với file MIDI để sửa nốt sai, thêm nốt thiếu. " +
            "Kết quả là một bài MỚI, bài gốc giữ nguyên. Cần mạng; phổ được gửi lên máy chủ của hãng AI bạn chọn.", 14f))
        fuseBox.addView(btn("AI dùng: " + if (provider == AiClient.GEMINI) "Gemini (có gói miễn phí)" else "Claude (trả phí)") {
            prefs().edit().putInt("provider", 1 - provider).apply(); buildFuseBox()
        })
        if (provider == AiClient.GEMINI) fuseBox.addView(label(
            "Lấy khóa miễn phí tại aistudio.google.com (Get API key). Gói miễn phí có giới hạn lượt gọi mỗi phút/ngày, " +
                "và theo trang giá của Google, dữ liệu gửi lên ở gói miễn phí có thể được Google dùng để cải thiện sản phẩm.", 13f))
        fun field(hint: String, value: String, secret: Boolean, save: (String) -> Unit) = EditText(this).apply {
            this.hint = hint; setText(value); setSingleLine(true)
            if (secret) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(e: android.text.Editable?) { save(e?.toString()?.trim() ?: "") }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        val gem = provider == AiClient.GEMINI
        val keyName = if (gem) "gkey" else "key"
        val modelName = if (gem) "gmodel" else "model"
        val defModel = if (gem) AiClient.DEFAULT_GEMINI_MODEL else AiClient.DEFAULT_MODEL
        fuseBox.addView(field(if (gem) "Khóa API Gemini (AIza...)" else "Khóa API Claude (sk-ant-...)", prefs().getString(keyName, "") ?: "", true) { prefs().edit().putString(keyName, it).apply() })
        fuseBox.addView(field("Mô hình", prefs().getString(modelName, defModel) ?: defModel, false) { prefs().edit().putString(modelName, it).apply() })

        fuseBox.addView(btn("📄 Chọn phổ giấy (ảnh hoặc PDF, nhiều trang được)") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "application/pdf"))
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }, 2)
        })
        fuseBox.addView(label(if (sheetFiles.isEmpty()) "Chưa chọn phổ." else "Đã chọn ${sheetFiles.size} tệp phổ (tối đa ${SheetPages.MAX_PAGES} trang được đọc).", 14f))
        if (sheetFiles.isNotEmpty()) fuseBox.addView(btn("Bỏ hết phổ đã chọn") { sheetFiles.clear(); buildFuseBox() })

        fuseBox.addView(btn("🎹 Chọn file MIDI") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }, 3)
        })
        val cur = Session.meta
        if (cur != null) fuseBox.addView(btn(if (useCurrentMidi) "✓ Đang dùng MIDI của bài \"${cur.title}\"" else "Dùng MIDI của bài đang chọn: ${cur.title}") {
            useCurrentMidi = !useCurrentMidi; buildFuseBox()
        })
        fuseBox.addView(label(
            when {
                useCurrentMidi && cur != null -> "MIDI: bài đang chọn (${cur.title})"
                refMidi != null -> "MIDI: $refMidiName"
                else -> "Chưa chọn MIDI."
            }, 14f))

        val levels = arrayOf("Nhẹ: chỉ thêm nốt MIDI còn thiếu", "Chuẩn: thêm nốt thiếu + sửa nốt sai quãng tám/nửa cung", "Nghiêm: như Chuẩn + bỏ nốt MIDI không có trong phổ")
        fuseBox.addView(btn("Mức dùng phổ: " + levels[fuseLevel - 1]) { fuseLevel = fuseLevel % 3 + 1; buildFuseBox() })
        fuseBox.addView(btn("🤖 AI ghép → tạo bài mới") { runFusion() })
    }

    private fun copyToCache(uri: Uri): File {
        val dir = File(cacheDir, "fuse").also { it.mkdirs() }
        val f = File(dir, System.nanoTime().toString())
        contentResolver.openInputStream(uri)!!.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
        return f
    }

    private fun onFusePicked(req: Int, data: Intent) {
        try {
            if (req == 2) {
                val uris = ArrayList<Uri>()
                data.data?.let { uris.add(it) }
                data.clipData?.let { cd -> for (i in 0 until cd.itemCount) uris.add(cd.getItemAt(i).uri) }
                uris.forEach { sheetFiles.add(copyToCache(it)) }
            } else {
                val uri = data.data ?: return
                val bytes = contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                if (bytes.size < 14 || String(bytes, 0, 4, Charsets.ISO_8859_1) != "MThd") {
                    Toast.makeText(this, "Đây không phải file MIDI", Toast.LENGTH_LONG).show(); return
                }
                refMidi = bytes; refMidiName = displayName(uri); useCurrentMidi = false
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Không đọc được tệp: ${e.message}", Toast.LENGTH_LONG).show()
        }
        buildFuseBox()
    }

    private fun runFusion() {
        val prov = prefs().getInt("provider", 1)
        val gem = prov == AiClient.GEMINI
        val key = prefs().getString(if (gem) "gkey" else "key", "") ?: ""
        val defModel = if (gem) AiClient.DEFAULT_GEMINI_MODEL else AiClient.DEFAULT_MODEL
        val model = (prefs().getString(if (gem) "gmodel" else "model", defModel) ?: "").ifBlank { defModel }
        val cur = Session.meta
        val midiBytes: ByteArray? = if (useCurrentMidi && cur != null) {
            try { Library.midiFile(this, cur.id).readBytes() } catch (_: Exception) { null }
        } else refMidi
        val title = if (useCurrentMidi && cur != null) cur.title else refMidiName
        when {
            key.isBlank() -> { Toast.makeText(this, "Hãy nhập khóa API", Toast.LENGTH_LONG).show(); return }
            sheetFiles.isEmpty() -> { Toast.makeText(this, "Hãy chọn phổ giấy", Toast.LENGTH_LONG).show(); return }
            midiBytes == null -> { Toast.makeText(this, "Hãy chọn file MIDI", Toast.LENGTH_LONG).show(); return }
        }
        val files = ArrayList(sheetFiles)
        val level = fuseLevel
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        thread {
            try {
                val midi = MidiParser.parse(midiBytes!!)
                if (midi.notes.isEmpty()) throw IllegalArgumentException("File MIDI không có nốt")
                progress("Đang chuẩn bị phổ...", 0)
                val pages = SheetPages.load(files) { progress(it, 0) }
                val sheet = ArrayList<SheetNote>()
                val omr = StringBuilder()
                var beat = 0.0
                var header = ""
                var skipped = 0
                var truncated = 0
                for ((i, pg) in pages.withIndex()) {
                    progress("AI đang đọc trang ${i + 1}/${pages.size} (${pg.label})... mỗi trang có thể mất 1-2 phút", i * 100 / pages.size)
                    val prompt = "This is page ${i + 1} of ${pages.size}." +
                        (if (header.isNotEmpty()) " Header read on the previous page (key/time still apply unless this page changes them): $header" else "") +
                        " Transcribe all measures on this page in the required format."
                    val r = AiClient.ask(prov, key, model, pg.tilesB64, prompt)
                    if (r.truncated) truncated++
                    val parsed = SheetParse.parse(r.text, beat)
                    omr.append("# ${pg.label}\n").append(r.text).append('\n')
                    sheet.addAll(parsed.notes)
                    beat = parsed.endBeat
                    if (parsed.header.isNotEmpty()) header = parsed.header
                    skipped += parsed.skipped
                }
                if (sheet.isEmpty()) throw IllegalArgumentException("AI không đọc được nốt nào từ phổ. Thử ảnh rõ hơn hoặc mô hình mạnh hơn.")
                progress("Đang đối chiếu phổ với MIDI...", 100)
                val res = Fusion.fuse(midi.notes, sheet, level)
                val m = Library.addFused(this, "$title (ghép phổ)", res.notes, omr.toString())
                val rp = res.report
                val msg = "Khớp ${rp.matched}/${rp.sheetChords} hợp âm của phổ với MIDI (${rp.matchPct}%).\n" +
                    "MIDI ${rp.midiNotesIn} nốt → bài mới ${rp.notesOut} nốt.\n" +
                    "• Thêm nốt thiếu: ${rp.added}\n• Sửa cao độ theo phổ: ${rp.fixed}\n• Bỏ nốt thừa: ${rp.dropped}\n" +
                    "• Giữ nguyên nốt MIDI ở chỗ không khớp phổ: ${rp.keptUnmatched}\n• Chỗ phổ không chèn được vì mơ hồ: ${rp.skippedGaps}" +
                    (if (skipped > 0) "\n• Ký hiệu AI viết sai định dạng, đã bỏ qua: $skipped" else "") +
                    (if (truncated > 0) "\n⚠ $truncated trang bị cắt do quá dài, phổ có thể thiếu cuối trang." else "") +
                    (if (rp.matchPct < 50) "\n\n⚠ Độ khớp thấp: có thể phổ và MIDI khác bản, phổ có dấu lặp mà MIDI không lặp, hoặc AI đọc phổ chưa tốt. " +
                        "Nên nghe thử và so sánh với bài MIDI gốc trước khi dùng." else "")
                ui.post {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    progress("Xong.")
                    Session.open(this, m.id)
                    refreshAll()
                    AlertDialog.Builder(this).setTitle("Đã tạo \"${m.title}\"").setMessage(msg).setPositiveButton("OK", null).show()
                }
            } catch (e: Throwable) {
                ui.post {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    progress("Lỗi.")
                    AlertDialog.Builder(this).setTitle("Không ghép được").setMessage(e.message ?: e.javaClass.simpleName).setPositiveButton("OK", null).show()
                }
            }
        }
    }

    private fun progress(text: String, pct: Int = -1) = ui.post {
        progressText.text = text
        progressBar.visibility = if (pct >= 0) android.view.View.VISIBLE else android.view.View.GONE
        if (pct >= 0) progressBar.progress = pct
    }

    private fun displayName(uri: Uri): String {
        var n: String? = null
        contentResolver.query(uri, null, null, null, null)?.use {
            if (it.moveToFirst()) { val i = it.getColumnIndex(OpenableColumns.DISPLAY_NAME); if (i >= 0) n = it.getString(i) }
        }
        return (n ?: "Bài mới").substringBeforeLast('.')
    }

    private fun isMidi(uri: Uri): Boolean =
        contentResolver.openInputStream(uri)?.use { s ->
            val h = ByteArray(4); s.read(h) == 4 && String(h, Charsets.ISO_8859_1) == "MThd"
        } ?: false

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if ((req == 2 || req == 3) && res == RESULT_OK && data != null) { onFusePicked(req, data); return }
        if (req != 1 || res != RESULT_OK || data == null) return
        val uris = ArrayList<Uri>()
        data.data?.let { uris.add(it) }
        data.clipData?.let { cd -> for (i in 0 until cd.itemCount) uris.add(cd.getItemAt(i).uri) }
        if (uris.isEmpty()) return
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        thread {
            var lastId: String? = null
            for ((i, uri) in uris.withIndex()) {
                val name = displayName(uri)
                val tag = "(${i + 1}/${uris.size}) $name"
                try {
                    lastId = if (isMidi(uri)) {
                        progress("$tag: đang đọc MIDI...", 0)
                        val bytes = contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                        Library.addMidi(this, name, bytes, "mid").id
                    } else {
                        progress("$tag: đang giải mã âm thanh...", 0)
                        val audio = AudioDecoder.decode(this, uri) { p -> progress("$tag: giải mã ${(p * 100).toInt()}%", (p * 100).toInt()) }
                        if (audio.size < BasicPitch.SR) throw IllegalArgumentException("Âm thanh quá ngắn")
                        val runner = OrtRunner(this)
                        val raw = try {
                            BasicPitch.transcribe(audio, runner::infer) { d, n -> progress("$tag: nhận diện nốt $d/$n", d * 100 / n) }
                        } finally { runner.close() }
                        Library.addNotes(this, name, MidiWriter.fromRaw(raw), "audio").id
                    }
                } catch (e: Throwable) {
                    ui.post { Toast.makeText(this, "Lỗi \"$name\": ${e.message ?: e.javaClass.simpleName}", Toast.LENGTH_LONG).show() }
                }
            }
            ui.post {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                progress("Xong.")
                lastId?.let { Session.open(this, it) }
                refreshAll()
            }
        }
    }
}
