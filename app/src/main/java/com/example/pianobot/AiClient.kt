package com.example.pianobot

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Gửi ảnh phổ giấy cho Claude và nhận lại bản chép nốt dạng văn bản (xem SheetParse). */
object AiClient {
    const val CLAUDE = 0
    const val GEMINI = 1
    const val DEFAULT_MODEL = "claude-sonnet-5-5"
    const val DEFAULT_GEMINI_MODEL = "gemini-3.5-flash"

    class Reply(val text: String, val truncated: Boolean)

    val SYSTEM = """
You are an expert optical music recognition (OMR) engine for piano sheet music. You receive images of one printed page (a tall page may be split into a top half and a bottom half that overlap slightly: if a staff system is cut by the split, read it only in the image where it is complete, and never read the same measure twice). Transcribe EXACTLY what is printed, measure by measure, in reading order (system by system, left to right). The upper and lower staves of a grand staff belong to the same measure.

OUTPUT FORMAT - plain text only, no markdown, no commentary:
Line 1: HEADER key=<e.g. G major> time=<e.g. 4/4> tempo=<number or ?>
Then ONE line per measure:
M<number> R: <events> | L: <events>
- R = upper staff, L = lower staff. If a staff has a second independent voice, add another part such as R2: or L2: separated by '|'.
- <events> are separated by spaces. A note or chord is <pitch>[+<pitch>...]:<duration>. A rest is r:<duration>.
- pitch = letter A-G, optional # or b, then octave in scientific pitch notation (middle C = C4). Write the ACTUAL SOUNDING pitch: apply the key signature and any accidentals that are still in force in that measure (in G major a printed F is F#). Respect clefs, clef changes and 8va/8vb/15ma marks.
- duration = length in quarter-note beats: whole 4, dotted half 3, half 2, dotted quarter 1.5, quarter 1, eighth 0.5, sixteenth 0.25, eighth-note triplet 1/3 (fractions allowed). Merge tied notes into one note with the summed duration.
- The durations of each part must add up to the measure length. A pickup (anacrusis) measure is shorter.
- Omit grace notes and ornaments (write only the main note), and ignore dynamics, pedal marks, fingering, lyrics and chord symbols.
- Write every measure once, in printed order. Do NOT expand repeats, D.C., D.S. or endings.
- Never invent measures that are not in the image. If a note is hard to read, give your best guess.
""".trimIndent()

    fun ask(provider: Int, key: String, model: String, imagesB64: List<String>, prompt: String): Reply =
        if (provider == GEMINI) askGemini(key, model, imagesB64, prompt) else askClaude(key, model, imagesB64, prompt)

    /** Gemini (Google AI Studio). Khóa miễn phí lấy ở aistudio.google.com; gói miễn phí có giới hạn số lượt gọi. */
    private fun askGemini(key: String, model: String, imagesB64: List<String>, prompt: String): Reply {
        val parts = JSONArray()
        for (b in imagesB64) parts.put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", b)))
        parts.put(JSONObject().put("text", prompt))
        val body = JSONObject()
            .put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", SYSTEM))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put("generation_config", JSONObject().put("max_output_tokens", 30000))
            .toString().toByteArray(Charsets.UTF_8)

        var lastErr = ""
        for (attempt in 0 until 4) {
            val conn = (URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"; connectTimeout = 30_000; readTimeout = 300_000; doOutput = true
                setFixedLengthStreamingMode(body.size)
                setRequestProperty("x-goog-api-key", key)
                setRequestProperty("content-type", "application/json")
            }
            try {
                conn.outputStream.use { it.write(body) }
                val code = conn.responseCode
                val txt = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
                if (code in 200..299) {
                    val j = JSONObject(txt)
                    val cand = j.optJSONArray("candidates")?.optJSONObject(0)
                        ?: throw IllegalStateException("Gemini không trả kết quả" + (j.optJSONObject("promptFeedback")?.let { ": " + it.optString("blockReason") } ?: ""))
                    val arr = cand.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
                    val sb = StringBuilder()
                    for (i in 0 until arr.length()) {
                        val t = arr.getJSONObject(i)
                        if (!t.optBoolean("thought", false) && t.has("text")) sb.append(t.getString("text")).append('\n')
                    }
                    val fin = cand.optString("finishReason")
                    if (sb.isEmpty()) throw IllegalStateException("Gemini không trả văn bản (finishReason=$fin). Thử lại hoặc đổi mô hình.")
                    return Reply(sb.toString(), fin == "MAX_TOKENS")
                }
                val msg = try { JSONObject(txt).getJSONObject("error").getString("message") } catch (_: Exception) { txt.take(200) }
                lastErr = "Gemini lỗi $code: $msg"
                if (code != 429 && code != 500 && code != 503) throw IllegalStateException(lastErr)
            } finally { conn.disconnect() }
            Thread.sleep(15_000L * (attempt + 1))   // gói miễn phí hay bị giới hạn theo phút: chờ rồi thử lại
        }
        throw IllegalStateException(lastErr + "\n(Hết hạn mức miễn phí hoặc quá nhiều lượt trong 1 phút: đợi một lát rồi thử lại.)")
    }

    private fun askClaude(key: String, model: String, imagesB64: List<String>, prompt: String): Reply {
        val content = JSONArray()
        for (b in imagesB64) {
            content.put(JSONObject().put("type", "image").put("source",
                JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", b)))
        }
        content.put(JSONObject().put("type", "text").put("text", prompt))
        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", 12000)
            .put("system", SYSTEM)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
            .toString().toByteArray(Charsets.UTF_8)

        var lastErr = ""
        for (attempt in 0 until 3) {
            val conn = (URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"; connectTimeout = 30_000; readTimeout = 300_000; doOutput = true
                setFixedLengthStreamingMode(body.size)
                setRequestProperty("x-api-key", key)
                setRequestProperty("anthropic-version", "2023-06-01")
                setRequestProperty("content-type", "application/json")
            }
            try {
                conn.outputStream.use { it.write(body) }
                val code = conn.responseCode
                val txt = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
                if (code in 200..299) {
                    val j = JSONObject(txt)
                    val arr = j.optJSONArray("content") ?: JSONArray()
                    val sb = StringBuilder()
                    for (i in 0 until arr.length()) {
                        val b = arr.getJSONObject(i)
                        if (b.optString("type") == "text") sb.append(b.optString("text")).append('\n')
                    }
                    return Reply(sb.toString(), j.optString("stop_reason") == "max_tokens")
                }
                val msg = try { JSONObject(txt).getJSONObject("error").getString("message") } catch (_: Exception) { txt.take(200) }
                lastErr = "API lỗi $code: $msg"
                if (code != 429 && code != 500 && code != 529) throw IllegalStateException(lastErr)
            } finally { conn.disconnect() }
            Thread.sleep(4000L * (attempt + 1))
        }
        throw IllegalStateException(lastErr)
    }
}
