package com.quangdev.callmanager

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class Employee(var id: String, var code: String, var name: String, var department: String, var phone: String)

data class CallRecord(
    var id: String = UUID.randomUUID().toString(),
    var employeeId: String = "",
    var employeeName: String = "",
    var app: String = "Điện thoại",
    var contact: String = "",
    var number: String = "",
    var direction: String = "Không rõ",
    var startedAt: Long = System.currentTimeMillis(),
    var durationSec: Long = 0,
    var kind: String = "audio", // audio | video | log
    var filePath: String = "",
    var fileSize: Long = 0,
    var note: String = "",
    var tag: String = "",
    var important: Boolean = false,
    var transcript: String = "",
    var summary: String = "",
    var uploadState: String = "pending", // pending|uploading|uploaded|error|none
    var driveFileId: String = "",
    var uploadedAt: Long = 0,
    var uploadError: String = "",
    var localDeleted: Boolean = false,
    var mp3Path: String = "",          // file MP3 đi kèm (video) hoặc chính file ghi âm
    var bitrateKbps: Int = 0,
    var audioInfo: String = "",        // nguồn âm thanh/mức tín hiệu khi ghi
    var aiScore: Int = -1,             // điểm AI chấm cuộc gọi 0..10, -1 chưa chấm
    var aiReview: String = "",         // nhận xét AI: điểm mạnh/yếu/từ cấm/nhu cầu/việc tiếp theo
    var deletedAt: Long = 0,           // thùng rác: thời điểm xoá mềm, 0 = chưa xoá
    var serverUploadedAt: Long = 0     // đã tải lên máy chủ tập trung lúc nào
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("employeeId", employeeId); put("employeeName", employeeName)
        put("app", app); put("contact", contact); put("number", number); put("direction", direction)
        put("startedAt", startedAt); put("durationSec", durationSec); put("kind", kind)
        put("filePath", filePath); put("fileSize", fileSize); put("note", note); put("tag", tag)
        put("important", important); put("transcript", transcript); put("summary", summary)
        put("uploadState", uploadState); put("driveFileId", driveFileId); put("uploadedAt", uploadedAt)
        put("uploadError", uploadError); put("localDeleted", localDeleted)
        put("mp3Path", mp3Path); put("bitrateKbps", bitrateKbps); put("audioInfo", audioInfo)
        put("aiScore", aiScore); put("aiReview", aiReview); put("deletedAt", deletedAt)
        put("serverUploadedAt", serverUploadedAt)
    }
    companion object {
        fun fromJson(o: JSONObject) = CallRecord(
            id = o.optString("id", UUID.randomUUID().toString()),
            employeeId = o.optString("employeeId"), employeeName = o.optString("employeeName"),
            app = o.optString("app", "Điện thoại"), contact = o.optString("contact"),
            number = o.optString("number"), direction = o.optString("direction", "Không rõ"),
            startedAt = o.optLong("startedAt"), durationSec = o.optLong("durationSec"),
            kind = o.optString("kind", "audio"), filePath = o.optString("filePath"),
            fileSize = o.optLong("fileSize"), note = o.optString("note"), tag = o.optString("tag"),
            important = o.optBoolean("important"), transcript = o.optString("transcript"),
            summary = o.optString("summary"), uploadState = o.optString("uploadState", "pending"),
            driveFileId = o.optString("driveFileId"), uploadedAt = o.optLong("uploadedAt"),
            uploadError = o.optString("uploadError"), localDeleted = o.optBoolean("localDeleted"),
            mp3Path = o.optString("mp3Path"), bitrateKbps = o.optInt("bitrateKbps"),
            audioInfo = o.optString("audioInfo"), aiScore = o.optInt("aiScore", -1),
            aiReview = o.optString("aiReview"), deletedAt = o.optLong("deletedAt"),
            serverUploadedAt = o.optLong("serverUploadedAt")
        )
    }
}

object Apps {
    val packages = linkedMapOf(
        "com.android.dialer" to "Điện thoại", "com.google.android.dialer" to "Điện thoại",
        "com.samsung.android.dialer" to "Điện thoại",
        "com.zing.zalo" to "Zalo",
        "com.facebook.orca" to "Messenger",
        "org.telegram.messenger" to "Telegram", "org.telegram.messenger.web" to "Telegram",
        "com.viber.voip" to "Viber",
        "com.whatsapp" to "WhatsApp", "com.whatsapp.w4b" to "WhatsApp Business",
        "com.viettel.tammi" to "Tammi", "vn.viettel.tammi" to "Tammi", "com.tammi" to "Tammi"
    )
    val names = listOf("Điện thoại", "Zalo", "Tammi", "Messenger", "Telegram", "Viber", "WhatsApp", "Khác")
    fun nameFor(pkg: String): String? = packages[pkg] ?: when {
        pkg.contains("tammi", true) -> "Tammi"
        pkg.contains("zalo", true) -> "Zalo"
        else -> null
    }
}

class Store(private val ctx: Context) {
    private val prefs = ctx.getSharedPreferences("callmanager", Context.MODE_PRIVATE)

    // ---------- PIN (hash + muối, không lưu PIN rõ) ----------
    fun hasPin() = prefs.contains("pinHash")
    fun setPin(pin: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        prefs.edit()
            .putString("pinSalt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString("pinHash", hash(pin, salt)).apply()
    }
    fun hasAdminPin() = prefs.contains("adminPinHash")
    fun setAdminPin(pin: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        prefs.edit()
            .putString("adminPinSalt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString("adminPinHash", hash(pin, salt)).apply()
    }
    fun checkAdminPin(pin: String): Boolean {
        val salt = Base64.decode(prefs.getString("adminPinSalt", "") ?: return false, Base64.NO_WRAP)
        return MessageDigest.isEqual(hash(pin, salt).toByteArray(),
            (prefs.getString("adminPinHash", "") ?: "").toByteArray())
    }
    fun checkPin(pin: String): Boolean {
        val salt = Base64.decode(prefs.getString("pinSalt", "") ?: return false, Base64.NO_WRAP)
        return MessageDigest.isEqual(hash(pin, salt).toByteArray(), (prefs.getString("pinHash", "") ?: "").toByteArray())
    }
    private fun hash(pin: String, salt: ByteArray): String {
        var data = salt + pin.toByteArray(Charsets.UTF_8)
        repeat(20000) { data = MessageDigest.getInstance("SHA-256").digest(data) }
        return Base64.encodeToString(data, Base64.NO_WRAP)
    }

    // ---------- Cài đặt ----------
    fun getBool(k: String, def: Boolean) = prefs.getBoolean(k, def)
    fun setBool(k: String, v: Boolean) = prefs.edit().putBoolean(k, v).apply()
    fun getInt(k: String, def: Int) = prefs.getInt(k, def)
    fun setInt(k: String, v: Int) = prefs.edit().putInt(k, v).apply()
    fun getStr(k: String, def: String = "") = prefs.getString(k, def) ?: def
    fun setStr(k: String, v: String) = prefs.edit().putString(k, v).apply()
    fun remove(k: String) = prefs.edit().remove(k).apply()

    var deviceEmployeeId: String
        get() = getStr("deviceEmployeeId")
        set(v) = setStr("deviceEmployeeId", v)

    // ---------- Nhân viên ----------
    fun employees(): MutableList<Employee> {
        val arr = JSONArray(getStr("employees", "[]"))
        val out = mutableListOf<Employee>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(Employee(o.optString("id"), o.optString("code"), o.optString("name"),
                o.optString("department"), o.optString("phone")))
        }
        return out
    }
    fun saveEmployees(list: List<Employee>) {
        val arr = JSONArray()
        list.forEach { e -> arr.put(JSONObject().apply {
            put("id", e.id); put("code", e.code); put("name", e.name)
            put("department", e.department); put("phone", e.phone) }) }
        setStr("employees", arr.toString())
    }
    fun deviceEmployee(): Employee? = employees().firstOrNull { it.id == deviceEmployeeId }

    // ---------- Bản ghi ----------
    fun records(): MutableList<CallRecord> {
        val arr = JSONArray(getStr("records", "[]"))
        val out = mutableListOf<CallRecord>()
        for (i in 0 until arr.length()) out.add(CallRecord.fromJson(arr.getJSONObject(i)))
        return out.sortedByDescending { it.startedAt }.toMutableList()
    }
    fun saveRecords(list: List<CallRecord>) {
        val arr = JSONArray(); list.forEach { arr.put(it.toJson()) }
        setStr("records", arr.toString())
    }
    fun addRecord(r: CallRecord) { val l = records(); l.add(0, r); saveRecords(l) }
    fun updateRecord(r: CallRecord) {
        val l = records(); val i = l.indexOfFirst { it.id == r.id }
        if (i >= 0) { l[i] = r; saveRecords(l) }
    }
    fun deleteRecord(id: String) = saveRecords(records().filter { it.id != id })
    fun activeRecords() = records().filter { it.deletedAt == 0L }
    fun trashedRecords() = records().filter { it.deletedAt > 0 }

    fun recordingsDir(): File = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "recordings").apply { mkdirs() }

    /** Xoá bản trên máy đã tải Drive quá số ngày giữ; không xoá bản chưa tải. Trả số file đã xoá. */
    fun cleanupRetention(): Int {
        val days = getInt("retentionDays", 30)
        if (days <= 0) return 0
        val cutoff = System.currentTimeMillis() - days.toLong() * 86400000L
        var n = 0; val list = records(); var changed = false
        for (r in list) {
            if (r.uploadState == "uploaded" && r.uploadedAt in 1 until cutoff && !r.localDeleted && r.filePath.isNotEmpty()) {
                val f = File(r.filePath); if (f.exists() && f.delete()) n++
                r.localDeleted = true; changed = true
            }
        }
        if (changed) saveRecords(list)
        return n
    }
}

object Fmt {
    private val dt = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("vi", "VN"))
    private val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
    private val month = SimpleDateFormat("yyyy-MM", Locale.US)
    fun dateTime(ms: Long) = dt.format(Date(ms))
    fun stamp(ms: Long) = stamp.format(Date(ms))
    fun month(ms: Long) = month.format(Date(ms))
    fun duration(sec: Long): String {
        val h = sec / 3600; val m = (sec % 3600) / 60; val s = sec % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }
    fun size(bytes: Long): String = when {
        bytes >= 1_000_000_000 -> "%.2f GB".format(bytes / 1e9)
        bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1e6)
        bytes >= 1000 -> "%.0f KB".format(bytes / 1e3)
        else -> "$bytes B"
    }
    fun safeName(s: String): String {
        val noAccent = Normalizer.normalize(s, Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "").replace('đ', 'd').replace('Đ', 'D')
        return noAccent.replace(Regex("[^A-Za-z0-9._-]+"), "_").trim('_').ifEmpty { "khong-ten" }
    }
    fun driveFileName(r: CallRecord): String {
        val who = r.contact.ifEmpty { r.number }.ifEmpty { "khong-ro" }
        val ext = if (r.kind == "video") "mp4" else "mp3"
        return "${safeName(r.employeeName.ifEmpty { "nhan-vien" })}_${safeName(r.app)}_${safeName(who)}_${stamp(r.startedAt)}.$ext"
    }
    fun noAccent(s: String): String = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "").replace('đ', 'd')
}
