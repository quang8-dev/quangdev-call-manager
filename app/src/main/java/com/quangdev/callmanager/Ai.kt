package com.quangdev.callmanager

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Chuyển giọng nói thành văn bản + tóm tắt cuộc gọi bằng Gemini.
 * Hai cách: key riêng tự nhập (mã hoá AndroidKeyStore) hoặc máy chủ AI trung gian QuangDev.
 */
object Ai {
    data class AiResult(val transcript: String, val summary: String,
                        val score: Int, val review: String)

    fun forbiddenHits(store: Store, transcript: String): List<String> {
        val words = store.getStr("forbiddenWords",
            "cam kết 100%, đảm bảo chắc chắn, rẻ nhất thị trường, không cần hợp đồng")
            .split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val text = Fmt.noAccent(transcript)
        return words.filter { text.contains(Fmt.noAccent(it)) }
    }

    fun transcribeAndSummarize(store: Store, r: CallRecord): Pair<String, String> {
        val res = analyzeCall(store, r)
        return res.transcript to res.summary
    }

    fun analyzeCall(store: Store, r: CallRecord): AiResult {
        // Ưu tiên file MP3 (nhẹ, AI nghe tốt); video dùng MP3 tiếng đi kèm nếu có.
        val file = when {
            r.mp3Path.isNotEmpty() && File(r.mp3Path).exists() -> File(r.mp3Path)
            else -> File(r.filePath)
        }
        if (!file.exists()) throw IllegalStateException("Bản ghi không còn trên máy")
        if (file.length() > 18_000_000)
            throw IllegalStateException("File lớn hơn 18 MB, hãy cắt ngắn hoặc dùng máy chủ AI trung gian")
        val b64 = Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
        val mime = if (file.extension.equals("mp3", true)) "audio/mpeg" else "video/mp4"
        val forbidden = store.getStr("forbiddenWords",
            "cam kết 100%, đảm bảo chắc chắn, rẻ nhất thị trường, không cần hợp đồng")
        val prompt = "Bạn là trợ lý ghi chép và chấm điểm cuộc gọi bán hàng/chăm sóc khách hàng bằng tiếng Việt. " +
            "Hãy nghe bản ghi và trả lời đúng định dạng:\n" +
            "===VAN_BAN===\n<toàn văn hội thoại, ghi rõ Người gọi/Người nghe nếu phân biệt được>\n" +
            "===TOM_TAT===\n<tóm tắt ngắn: nhu cầu khách, điều đã chốt, việc cần làm tiếp, hẹn lại nếu có>\n" +
            "===DIEM===\n<điểm tổng 0-10, chỉ ghi số>\n" +
            "===NHAN_XET===\n<chấm theo tiêu chí: chào hỏi/giới thiệu, khai thác nhu cầu, trình bày lợi ích, " +
            "xử lý phản đối, chốt bước tiếp theo, thái độ/lắng nghe. Nêu điểm mạnh, điểm yếu, " +
            "từ/cụm từ cấm đã dùng nếu có (danh sách cấm: $forbidden), nhu cầu khách, việc cần làm tiếp>"
        val mode = store.getStr("aiMode", "gemini")
        val text = if (mode == "proxy") callProxy(store, prompt, b64, mime) else callGemini(store, prompt, b64, mime)
        val transcript = text.substringAfter("===VAN_BAN===").substringBefore("===TOM_TAT===").trim()
        val summary = text.substringAfter("===TOM_TAT===", "").substringBefore("===DIEM===").trim()
        val scoreText = text.substringAfter("===DIEM===", "").substringBefore("===NHAN_XET===")
        val score = Regex("\\d+").find(scoreText)?.value?.toIntOrNull()?.coerceIn(0, 10) ?: -1
        var review = text.substringAfter("===NHAN_XET===", "").trim()
        val hits = forbiddenHits(store, transcript)
        if (hits.isNotEmpty())
            review = "⚠️ Từ cấm đã dùng: ${hits.joinToString(", ")}\n" + review
        if (transcript.isEmpty()) throw IllegalStateException("AI không trả văn bản, thử lại sau")
        return AiResult(transcript, summary, score, review)
    }

    private fun callGemini(store: Store, prompt: String, b64: String, mime: String): String {
        val key = Crypto.decrypt(store.getStr("geminiKeyEnc"))
        if (key.isEmpty()) throw IllegalStateException("Chưa nhập Gemini API key trong mục Drive & AI")
        val model = store.getStr("geminiModel", "gemini-3.8-flash").ifEmpty { "gemini-3.8-flash" }
        val body = JSONObject().apply {
            put("contents", JSONArray().put(JSONObject().apply {
                put("parts", JSONArray()
                    .put(JSONObject().put("text", prompt))
                    .put(JSONObject().put("inline_data",
                        JSONObject().put("mime_type", mime).put("data", b64))))
            }))
        }
        val conn = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
            .openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("x-goog-api-key", key)
        conn.connectTimeout = 30000; conn.readTimeout = 180000
        conn.doOutput = true
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val resp = readResp(conn)
        val json = JSONObject(resp)
        if (conn.responseCode !in 200..299)
            throw IllegalStateException("Gemini lỗi (${conn.responseCode}): " +
                json.optJSONObject("error")?.optString("message", resp.take(200)))
        return json.optJSONArray("candidates")?.optJSONObject(0)
            ?.optJSONObject("content")?.optJSONArray("parts")
            ?.let { parts -> (0 until parts.length()).joinToString("") { parts.optJSONObject(it)?.optString("text") ?: "" } }
            ?: ""
    }

    private fun callProxy(store: Store, prompt: String, b64: String, mime: String): String {
        val base = store.getStr("proxyUrl").trim().trimEnd('/')
        val code = Crypto.decrypt(store.getStr("proxyCodeEnc"))
        if (base.isEmpty() || code.isEmpty())
            throw IllegalStateException("Chưa nhập địa chỉ máy chủ AI và mã lớp trong mục Drive & AI")
        val body = JSONObject().apply {
            put("code", code); put("device", store.getStr("deviceId").ifEmpty { "android" })
            put("prompt", prompt); put("audioBase64", b64); put("mimeType", mime)
            put("model", store.getStr("geminiModel", "gemini-3.8-flash"))
        }
        val conn = URL("$base/api/ai").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.setRequestProperty("Content-Type", "application/json")
        conn.connectTimeout = 30000; conn.readTimeout = 180000
        conn.doOutput = true
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val resp = readResp(conn)
        if (conn.responseCode !in 200..299)
            throw IllegalStateException("Máy chủ AI lỗi (${conn.responseCode}): ${resp.take(200)}")
        val json = JSONObject(resp)
        return json.optString("text").ifEmpty { json.optString("result") }
    }

    private fun readResp(conn: HttpURLConnection): String {
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        return stream?.bufferedReader(Charsets.UTF_8)?.readText() ?: "{}"
    }
}
