package com.quangdev.callmanager

import android.content.Context
import android.os.Build
import android.os.StatFs
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Đồng bộ với máy chủ quản lý tập trung QuangDev Call Server v0.5.
 * App đăng ký bằng mã kết nối từng máy, nhận token riêng lưu mã hoá.
 * Bản ghi MP3 tải lên máy chủ; tuỳ chọn mã hoá AES-GCM trước khi tải
 * (khoá do quản trị đặt, lưu mã hoá trên máy; máy chủ không giải mã được).
 */
object ServerSync {
    const val APP_VERSION = "0.6"
    private fun base(store: Store) = store.getStr("serverUrl").trim().trimEnd('/')

    fun isConnected(store: Store) =
        base(store).isNotEmpty() && Crypto.decrypt(store.getStr("serverTokenEnc")).isNotEmpty()

    fun health(store: Store): String {
        val conn = URL("${base(store)}/api/v1/health").openConnection() as HttpURLConnection
        conn.connectTimeout = 15000; conn.readTimeout = 15000
        val resp = readResp(conn)
        val json = JSONObject(resp)
        if (!json.optBoolean("ok")) throw IllegalStateException("Máy chủ trả lỗi: ${resp.take(200)}")
        return "Máy chủ ${json.optString("service")} v${json.optString("version")} đang hoạt động"
    }

    fun enroll(ctx: Context, store: Store, pairCode: String): String {
        if (base(store).isEmpty()) throw IllegalStateException("Nhập địa chỉ máy chủ trước")
        val body = JSONObject().apply {
            put("pairCode", pairCode.trim().uppercase())
            put("deviceName", Build.MODEL ?: "Android")
            put("model", "${Build.MANUFACTURER} ${Build.MODEL}")
            put("appVersion", APP_VERSION)
        }
        val json = postJson(store, "/api/v1/enroll", body, auth = false)
        val token = json.optString("token")
        if (token.isEmpty()) throw IllegalStateException("Máy chủ không trả token")
        store.setStr("serverTokenEnc", Crypto.encrypt(token))
        store.setStr("serverDeviceId", json.optString("deviceId"))
        store.setStr("serverEmployeeName", json.optString("employeeName"))
        Audit.log(store, "Kết nối máy chủ tập trung", json.optString("employeeName"))
        return "Đã kết nối máy chủ, nhân viên: ${json.optString("employeeName")}"
    }

    fun heartbeat(ctx: Context, store: Store): String {
        var free = 0L; var total = 0L
        try {
            val stat = StatFs(ctx.getExternalFilesDir(null)?.absolutePath ?: ctx.filesDir.absolutePath)
            free = stat.availableBytes; total = stat.totalBytes
        } catch (_: Throwable) {}
        val body = JSONObject().apply {
            put("appVersion", APP_VERSION)
            put("model", "${Build.MANUFACTURER} ${Build.MODEL}")
            put("deviceName", Build.MODEL ?: "Android")
            put("storageFreeBytes", free)
            put("storageTotalBytes", total)
            put("batteryPercent", try {
                val bm = ctx.getSystemService(android.os.BatteryManager::class.java)
                bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
            } catch (_: Throwable) { -1 })
        }
        postJson(store, "/api/v1/heartbeat", body, auth = true)
        store.setStr("serverLastHeartbeat", System.currentTimeMillis().toString())
        return "Đã báo máy đang hoạt động lên máy chủ"
    }

    /** Tải mọi bản ghi MP3 chưa lên máy chủ. Trả (thành công, thất bại). */
    fun uploadPending(ctx: Context, store: Store): Pair<Int, Int> {
        if (!isConnected(store)) return 0 to 0
        // Tôn trọng cài đặt chỉ tải khi Wi-Fi để khỏi tốn dữ liệu di động của nhân viên.
        if (store.getBool("autoUploadWifi", true) && !Drive.isWifi(ctx)) return 0 to 0
        var ok = 0; var fail = 0
        val encrypt = store.getBool("encryptBeforeUpload", false)
        val done = mutableListOf<CallRecord>()
        for (r in store.activeRecords().filter {
            it.serverUploadedAt == 0L && it.kind != "log" && it.filePath.isNotEmpty() && !it.localDeleted
        }.sortedBy { it.startedAt }.take(50)) {
            try {
                Drive.ensureMp3(ctx, store, r)
                uploadRecord(store, r, encrypt)
                r.serverUploadedAt = System.currentTimeMillis()
                done.add(r); ok++
            } catch (e: Exception) {
                fail++
                try { CrashLog.write(ctx, "Tải máy chủ ${r.id}", e) } catch (_: Throwable) {}
            }
        }
        if (done.isNotEmpty()) store.updateRecords(done)
        return ok to fail
    }

    private fun uploadRecord(store: Store, r: CallRecord, encrypt: Boolean) {
        val mp3 = when {
            r.mp3Path.isNotEmpty() && File(r.mp3Path).exists() -> File(r.mp3Path)
            r.filePath.endsWith(".mp3", true) && File(r.filePath).exists() -> File(r.filePath)
            else -> throw IllegalStateException("Chưa có file MP3 để tải máy chủ")
        }
        var uploadFile = mp3
        var encrypted = false
        if (encrypt) {
            val keyB64 = Crypto.decrypt(store.getStr("recordEncKeyEnc"))
            if (keyB64.isEmpty())
                throw IllegalStateException("Chưa đặt khoá mã hoá bản ghi trong cài đặt máy chủ")
            val key = android.util.Base64.decode(keyB64, android.util.Base64.NO_WRAP)
            val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            val encFile = File(mp3.parentFile, mp3.name + ".enc")
            // Mã hoá theo dòng chảy, không nạp cả file vào RAM.
            encFile.outputStream().use { out ->
                out.write(iv)
                mp3.inputStream().use { input ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf); if (n <= 0) break
                        cipher.update(buf, 0, n)?.let { out.write(it) }
                    }
                    out.write(cipher.doFinal())
                }
            }
            uploadFile = encFile
            encrypted = true
        }
        val metadata = JSONObject().apply {
            put("clientRecordId", r.id)
            put("app", r.app); put("contact", r.contact); put("number", r.number)
            put("direction", r.direction); put("startedAt", r.startedAt)
            put("durationSec", r.durationSec); put("kind", "audio")
            put("note", r.note); put("tag", r.tag); put("important", r.important)
            put("transcript", r.transcript); put("summary", r.summary)
            put("encrypted", encrypted)
            if (encrypted) put("encAlg", "AES-GCM")
        }
        try {
        val boundary = "----QuangDev" + UUID.randomUUID().toString().replace("-", "")
        val conn = URL("${base(store)}/api/v1/records").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.setRequestProperty("Authorization",
            "Bearer " + Crypto.decrypt(store.getStr("serverTokenEnc")))
        conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        conn.connectTimeout = 30000; conn.readTimeout = 300000
        conn.setChunkedStreamingMode(64 * 1024) // tránh nạp cả file vào RAM khi gửi
        conn.doOutput = true
        conn.outputStream.use { out ->
            out.write(("--$boundary\r\nContent-Disposition: form-data; name=\"metadata\"\r\n" +
                "Content-Type: application/json; charset=UTF-8\r\n\r\n").toByteArray())
            out.write(metadata.toString().toByteArray(Charsets.UTF_8))
            out.write(("\r\n--$boundary\r\nContent-Disposition: form-data; name=\"file\"; " +
                "filename=\"${uploadFile.name}\"\r\nContent-Type: audio/mpeg\r\n\r\n").toByteArray())
            uploadFile.inputStream().use { it.copyTo(out, 64 * 1024) }
            out.write("\r\n--$boundary--\r\n".toByteArray())
        }
        val resp = readResp(conn)
        val json = JSONObject(resp)
        if (conn.responseCode !in 200..299 || !json.optBoolean("ok"))
            throw IllegalStateException("Máy chủ lỗi ${conn.responseCode}: " +
                json.optString("error", resp.take(200)))
        } finally {
            if (encrypted) try { uploadFile.delete() } catch (_: Throwable) {}
        }
    }

    fun generateEncryptionKey(store: Store): String {
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val b64 = android.util.Base64.encodeToString(key, android.util.Base64.NO_WRAP)
        store.setStr("recordEncKeyEnc", Crypto.encrypt(b64))
        Audit.log(store, "Tạo khoá mã hoá bản ghi mới")
        return b64
    }

    private fun postJson(store: Store, path: String, body: JSONObject, auth: Boolean): JSONObject {
        val conn = URL(base(store) + path).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        if (auth) conn.setRequestProperty("Authorization",
            "Bearer " + Crypto.decrypt(store.getStr("serverTokenEnc")))
        conn.connectTimeout = 20000; conn.readTimeout = 60000
        conn.doOutput = true
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val resp = readResp(conn)
        val json = JSONObject(resp)
        if (conn.responseCode !in 200..299 || !json.optBoolean("ok"))
            throw IllegalStateException(json.optString("error",
                "Máy chủ lỗi ${conn.responseCode}: ${resp.take(200)}"))
        return json
    }

    private fun readResp(conn: HttpURLConnection): String {
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        return stream?.bufferedReader()?.readText() ?: "{}"
    }
}
