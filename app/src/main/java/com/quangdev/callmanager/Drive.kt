package com.quangdev.callmanager

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Google Drive qua OAuth 2.0 PKCE, phạm vi drive.file (chỉ file do app tạo).
 * Cần OAuth Client ID loại Android do chủ tài khoản tự tạo trong Google Cloud
 * (hướng dẫn trong app); app không nhúng credential nào.
 */
object Drive {
    const val REDIRECT = "com.quangdev.callmanager:/oauth2redirect"
    private const val SCOPE = "https://www.googleapis.com/auth/drive.file"

    fun authIntent(store: Store): Intent? {
        val clientId = store.getStr("driveClientId").trim()
        if (clientId.isEmpty()) return null
        val verifier = Base64.encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) },
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        store.setStr("pkceVerifier", verifier)
        val challenge = Base64.encodeToString(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val url = "https://accounts.google.com/o/oauth2/v2/auth" +
            "?client_id=${enc(clientId)}&redirect_uri=${enc(REDIRECT)}" +
            "&response_type=code&scope=${enc(SCOPE)}&code_challenge=$challenge" +
            "&code_challenge_method=S256&access_type=offline&prompt=consent"
        return Intent(Intent.ACTION_VIEW, Uri.parse(url))
    }

    fun handleRedirect(store: Store, uri: Uri): String {
        val code = uri.getQueryParameter("code") ?: return "Google không trả mã đăng nhập."
        val clientId = store.getStr("driveClientId").trim()
        val body = "code=${enc(code)}&client_id=${enc(clientId)}" +
            "&redirect_uri=${enc(REDIRECT)}&grant_type=authorization_code" +
            "&code_verifier=${enc(store.getStr("pkceVerifier"))}"
        val resp = postForm("https://oauth2.googleapis.com/token", body)
        val json = JSONObject(resp)
        val access = json.optString("access_token")
        if (access.isEmpty()) return "Đăng nhập Drive thất bại: ${json.optString("error_description", resp.take(200))}"
        store.setStr("driveAccessEnc", Crypto.encrypt(access))
        json.optString("refresh_token").takeIf { it.isNotEmpty() }
            ?.let { store.setStr("driveRefreshEnc", Crypto.encrypt(it)) }
        store.setStr("driveTokenExpiry", (System.currentTimeMillis() + json.optLong("expires_in", 3600) * 1000).toString())
        store.setBool("driveConnected", true)
        return "Đã kết nối Google Drive."
    }

    private fun accessToken(store: Store): String {
        val expiry = store.getStr("driveTokenExpiry").toLongOrNull() ?: 0
        val current = Crypto.decrypt(store.getStr("driveAccessEnc"))
        if (current.isNotEmpty() && System.currentTimeMillis() < expiry - 60000) return current
        val refresh = Crypto.decrypt(store.getStr("driveRefreshEnc"))
        if (refresh.isEmpty()) return current
        val body = "client_id=${enc(store.getStr("driveClientId").trim())}" +
            "&refresh_token=${enc(refresh)}&grant_type=refresh_token"
        val json = JSONObject(postForm("https://oauth2.googleapis.com/token", body))
        val access = json.optString("access_token")
        if (access.isNotEmpty()) {
            store.setStr("driveAccessEnc", Crypto.encrypt(access))
            store.setStr("driveTokenExpiry",
                (System.currentTimeMillis() + json.optLong("expires_in", 3600) * 1000).toString())
            return access
        }
        return ""
    }

    fun disconnect(store: Store) {
        store.remove("driveAccessEnc"); store.remove("driveRefreshEnc")
        store.setBool("driveConnected", false)
    }

    /** Tải một bản ghi lên Drive: thư mục QuangDev Call Manager/<nhân viên>/<tháng>.
     *  Ghi âm là MP3; video tải MP4 kèm file MP3 tiếng đi kèm nếu có. */
    fun upload(store: Store, r: CallRecord): String {
        val token = accessToken(store)
        if (token.isEmpty()) throw IllegalStateException("Chưa kết nối Google Drive hoặc phiên đã hết hạn")
        val file = File(r.filePath)
        if (!file.exists()) throw IllegalStateException("File trên máy không còn")
        val root = ensureFolder(store, token, "QuangDev Call Manager", null)
        val empFolder = ensureFolder(store, token, r.employeeName.ifEmpty { "Chưa gán nhân viên" }, root)
        val monthFolder = ensureFolder(store, token, Fmt.month(r.startedAt), empFolder)
        val desc = "QuangDev Call Manager · ${r.app} · ${r.contact} ${r.number} · ${Fmt.dateTime(r.startedAt)}"
        // Video: mặc định chỉ tải MP3 tiếng lên Drive; MP4 hình giữ trên điện thoại,
        // chỉ tải khi quản trị bật riêng trong cài đặt.
        if (r.kind == "video") {
            val mp3 = if (r.mp3Path.isNotEmpty()) File(r.mp3Path) else null
            var mp3Id = ""
            if (mp3 != null && mp3.exists()) {
                mp3Id = uploadFile(token, mp3, mp3.name, "audio/mpeg",
                    "$desc · tiếng MP3 của cuộc gọi video", monthFolder, r.id + "-mp3")
            }
            if (store.getBool("uploadVideoMp4", false)) {
                val mp4Id = uploadFile(token, file, Fmt.driveFileName(r), "video/mp4", desc, monthFolder, r.id + "-mp4")
                return if (mp3Id.isNotEmpty()) mp3Id else mp4Id
            }
            if (mp3Id.isNotEmpty()) return mp3Id
            throw IllegalStateException("Chưa có file MP3 tiếng của video để tải Drive")
        }
        return uploadFile(token, file, Fmt.driveFileName(r), "audio/mpeg", desc, monthFolder, r.id)
    }

    private fun uploadFile(token: String, file: File, name: String, mime: String,
                           description: String, folderId: String, recordKey: String = ""): String {
        // Chống trùng: nếu lần tải trước đã lên Drive nhưng app chưa kịp ghi nhận
        // (mất mạng/tắt máy), tìm lại file theo mã bản ghi thay vì tải bản thứ hai.
        if (recordKey.isNotEmpty()) findByRecordKey(token, recordKey)?.let { return it }
        val meta = JSONObject().apply {
            put("name", name); put("parents", org.json.JSONArray().put(folderId))
            put("description", description)
            if (recordKey.isNotEmpty())
                put("appProperties", JSONObject().put("quangdevRecordId", recordKey))
        }
        val conn = (URL("https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable")
            .openConnection() as HttpURLConnection).timeouts()
        conn.requestMethod = "POST"
        conn.setRequestProperty("Authorization", "Bearer $token")
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        conn.setRequestProperty("X-Upload-Content-Type", mime)
        conn.setRequestProperty("X-Upload-Content-Length", file.length().toString())
        conn.doOutput = true
        conn.outputStream.use { it.write(meta.toString().toByteArray(Charsets.UTF_8)) }
        if (conn.responseCode !in 200..299)
            throw IllegalStateException("Drive từ chối tạo phiên tải (${conn.responseCode}): ${readErr(conn)}")
        val session = conn.getHeaderField("Location")
            ?: throw IllegalStateException("Drive không trả địa chỉ phiên tải")
        val up = (URL(session).openConnection() as HttpURLConnection).timeouts(30000, 300000)
        up.requestMethod = "PUT"
        up.setRequestProperty("Content-Type", mime)
        up.setFixedLengthStreamingMode(file.length())
        up.doOutput = true
        file.inputStream().use { input -> up.outputStream.use { out -> input.copyTo(out, 64 * 1024) } }
        if (up.responseCode !in 200..299)
            throw IllegalStateException("Tải lên Drive lỗi (${up.responseCode}): ${readErr(up)}")
        val id = JSONObject(up.inputStream.bufferedReader().readText()).optString("id")
        if (id.isEmpty()) throw IllegalStateException("Drive không trả mã file")
        return id
    }

    private fun findByRecordKey(token: String, recordKey: String): String? {
        return try {
            val q = "appProperties has { key='quangdevRecordId' and value='$recordKey' } and trashed = false"
            val url = "https://www.googleapis.com/drive/v3/files?q=${enc(q)}&fields=files(id)&spaces=drive"
            val conn = (URL(url).openConnection() as HttpURLConnection).timeouts()
            conn.setRequestProperty("Authorization", "Bearer $token")
            if (conn.responseCode in 200..299) {
                val files = JSONObject(conn.inputStream.bufferedReader().readText()).optJSONArray("files")
                if (files != null && files.length() > 0) files.getJSONObject(0).getString("id") else null
            } else null
        } catch (_: Exception) { null }
    }

    private fun ensureFolder(store: Store, token: String, name: String, parent: String?): String {
        // Cache mã thư mục để khỏi gọi API liệt kê 3 lần cho mỗi file tải lên.
        val cacheKey = "driveFolder:" + (parent ?: "root") + ":" + name
        store.getStr(cacheKey).takeIf { it.isNotEmpty() }?.let { return it }
        val q = "name = '${name.replace("'", "\\'")}' and mimeType = 'application/vnd.google-apps.folder' and trashed = false" +
            if (parent != null) " and '$parent' in parents" else ""
        val listUrl = "https://www.googleapis.com/drive/v3/files?q=${enc(q)}&fields=files(id,name)&spaces=drive"
        val conn = (URL(listUrl).openConnection() as HttpURLConnection).timeouts()
        conn.setRequestProperty("Authorization", "Bearer $token")
        if (conn.responseCode in 200..299) {
            val files = JSONObject(conn.inputStream.bufferedReader().readText()).optJSONArray("files")
            if (files != null && files.length() > 0) {
                val id = files.getJSONObject(0).getString("id")
                store.setStr(cacheKey, id); return id
            }
        }
        val meta = JSONObject().apply {
            put("name", name); put("mimeType", "application/vnd.google-apps.folder")
            if (parent != null) put("parents", org.json.JSONArray().put(parent))
        }
        val create = (URL("https://www.googleapis.com/drive/v3/files").openConnection() as HttpURLConnection).timeouts()
        create.requestMethod = "POST"
        create.setRequestProperty("Authorization", "Bearer $token")
        create.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        create.doOutput = true
        create.outputStream.use { it.write(meta.toString().toByteArray(Charsets.UTF_8)) }
        if (create.responseCode !in 200..299)
            throw IllegalStateException("Không tạo được thư mục Drive '$name' (${create.responseCode})")
        val newId = JSONObject(create.inputStream.bufferedReader().readText()).getString("id")
        store.setStr(cacheKey, newId); return newId
    }

    fun isWifi(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    /** Tải mọi bản ghi đang chờ/lỗi (tối đa 50 bản/lượt, ghi kết quả theo lô).
     *  Bản kẹt ở trạng thái uploading do tắt máy giữa chừng được tải lại. Trả (thành công, thất bại). */
    fun uploadPending(ctx: Context): Pair<Int, Int> {
        val store = Store(ctx)
        if (!store.getBool("driveConnected", false)) return 0 to 0
        var ok = 0; var fail = 0
        val queue = store.activeRecords().filter {
            it.uploadState in listOf("pending", "error", "uploading") &&
                it.filePath.isNotEmpty() && !it.localDeleted
        }.sortedBy { it.startedAt }.take(50)
        val done = mutableListOf<CallRecord>()
        for (r in queue) {
            try {
                ensureMp3(ctx, store, r)
                r.driveFileId = upload(store, r)
                r.uploadState = "uploaded"; r.uploadedAt = System.currentTimeMillis(); r.uploadError = ""
                ok++
            } catch (e: Exception) {
                r.uploadState = "error"; r.uploadError = e.message ?: "Lỗi không rõ"; fail++
            }
            done.add(r)
        }
        if (done.isNotEmpty()) store.updateRecords(done)
        store.cleanupRetention()
        return ok to fail
    }

    /** Bảo đảm bản ghi có MP3 thật trước khi tải: chuyển file cũ/video sang MP3. */
    fun ensureMp3(ctx: Context, store: Store, r: CallRecord) {
        val br = store.mp3Bitrate()
        val src = File(r.filePath)
        if (!src.exists()) return
        if (r.kind == "video") {
            if (r.mp3Path.isEmpty() || !File(r.mp3Path).exists()) {
                val out = File(src.parentFile, src.nameWithoutExtension + ".mp3")
                if (Mp3Convert.convertToMp3(ctx, src, out, br)) {
                    r.mp3Path = out.absolutePath; r.bitrateKbps = br; store.updateRecord(r)
                }
            }
        } else if (!r.filePath.endsWith(".mp3", true)) {
            val out = File(src.parentFile, src.nameWithoutExtension + ".mp3")
            if (Mp3Convert.convertToMp3(ctx, src, out, br)) {
                r.filePath = out.absolutePath; r.mp3Path = out.absolutePath
                r.fileSize = out.length(); r.bitrateKbps = br; store.updateRecord(r)
            }
        }
    }

    private fun postForm(url: String, body: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).timeouts()
        conn.requestMethod = "POST"
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        conn.doOutput = true
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        return stream?.bufferedReader()?.readText() ?: "{}"
    }
    private fun readErr(conn: HttpURLConnection): String =
        try { conn.errorStream?.bufferedReader()?.readText()?.take(300) ?: "" } catch (_: Exception) { "" }
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun HttpURLConnection.timeouts(connectMs: Int = 20000, readMs: Int = 60000) =
        apply { connectTimeout = connectMs; readTimeout = readMs }
}

/** Việc nền: chỉ chạy khi có mạng không giới hạn (Wi-Fi), tải Drive + dọn bản cũ.
 *  Lên lịch một lần có backoff khi có bản ghi mới; không đặt lại lịch định kỳ
 *  mỗi lần gọi schedule() (tránh đẩy lùi giờ chạy mãi). */
class DriveUploadJob : JobService() {
    @Volatile private var worker: Thread? = null
    override fun onStartJob(params: JobParameters): Boolean {
        worker = Thread {
            var fail = 0
            try { fail = Drive.uploadPending(this).second } catch (_: Exception) { fail = 1 }
            // Còn lỗi (mất mạng/Drive bận) thì xin hệ thống chạy lại với backoff.
            jobFinished(params, fail > 0)
        }.apply { start() }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean {
        worker?.interrupt(); worker = null
        return true
    }

    companion object {
        fun schedule(ctx: Context) {
            val store = Store(ctx)
            if (!store.getBool("autoUploadWifi", true)) return
            val js = ctx.getSystemService(JobScheduler::class.java)
            if (js.getPendingJob(2001) != null) return
            val job = JobInfo.Builder(2001, ComponentName(ctx, DriveUploadJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setPersisted(true)
                .setBackoffCriteria(15 * 60 * 1000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .setMinimumLatency(30 * 1000L)
                .build()
            js.schedule(job)
        }
    }
}
