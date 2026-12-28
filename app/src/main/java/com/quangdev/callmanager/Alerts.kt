package com.quangdev.callmanager

import android.content.Context
import android.os.StatFs
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Base64
import javax.net.ssl.SSLSocketFactory

/** Nhật ký thao tác chống xoá/tắt ghi âm lén: ghi mọi thao tác nhạy cảm. */
object Audit {
    fun log(store: Store, action: String, detail: String = "") {
        try {
            val arr = JSONArray(store.getStr("auditLog", "[]"))
            arr.put(JSONObject().apply {
                put("at", System.currentTimeMillis()); put("action", action); put("detail", detail)
                put("employee", store.deviceEmployee()?.name ?: "")
            })
            while (arr.length() > 500) arr.remove(0)
            store.setStr("auditLog", arr.toString())
        } catch (_: Throwable) {}
    }
    fun entries(store: Store): List<Triple<Long, String, String>> {
        val arr = JSONArray(store.getStr("auditLog", "[]"))
        val out = mutableListOf<Triple<Long, String, String>>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(Triple(o.optLong("at"), o.optString("action"),
                (o.optString("employee") + " " + o.optString("detail")).trim()))
        }
        return out.sortedByDescending { it.first }
    }
}

/** Cảnh báo quản trị qua Telegram/email: lâu không gọi, nhỡ chưa gọi lại,
 *  sắp hết dung lượng, bản ghi chưa tải Drive lâu. */
object Alerts {
    fun checkProblems(ctx: Context, store: Store): List<String> {
        val problems = mutableListOf<String>()
        val records = store.records()
        val now = System.currentTimeMillis()
        val emp = store.deviceEmployee()?.name ?: "Máy chưa gán nhân viên"
        val idleHours = store.getInt("alertIdleHours", 4)
        val lastCall = records.maxOfOrNull { it.startedAt } ?: 0
        if (idleHours > 0 && lastCall > 0 && now - lastCall > idleHours * 3600000L)
            problems.add("⏰ $emp: đã ${((now - lastCall) / 3600000)} giờ không có cuộc gọi nào")
        val lastOutgoing = HashMap<String, Long>()
        for (r in records) if (r.direction == "Đi") {
            val k = Crm.normalizePhone(r.number)
            if (r.startedAt > (lastOutgoing[k] ?: 0)) lastOutgoing[k] = r.startedAt
        }
        val missed = records.filter { it.direction == "Nhỡ" && now - it.startedAt < 86400000 }
            .filter { m -> (lastOutgoing[Crm.normalizePhone(m.number)] ?: 0) <= m.startedAt }
        if (missed.isNotEmpty())
            problems.add("📞 $emp: ${missed.size} cuộc gọi nhỡ hôm nay chưa gọi lại (" +
                missed.take(3).joinToString(", ") { it.contact.ifEmpty { it.number } } + ")")
        val pendingOld = records.count {
            it.uploadState in listOf("pending", "error") && now - it.startedAt > 86400000
        }
        if (pendingOld > 0)
            problems.add("☁️ $emp: $pendingOld bản ghi chưa tải lên Drive quá 24 giờ")
        try {
            val stat = StatFs(ctx.getExternalFilesDir(null)?.absolutePath ?: ctx.filesDir.absolutePath)
            val freeMb = stat.availableBytes / 1000000
            if (freeMb < 500)
                problems.add("💾 $emp: điện thoại sắp hết dung lượng (còn ${freeMb} MB)")
        } catch (_: Throwable) {}
        if (!store.getBool("monitorEnabled", true))
            problems.add("🔴 $emp: dịch vụ theo dõi/ghi âm đang TẮT")
        return problems
    }

    fun sendTelegram(store: Store, text: String): String {
        val token = Crypto.decrypt(store.getStr("telegramTokenEnc"))
        val chatId = store.getStr("telegramChatId").trim()
        if (token.isEmpty() || chatId.isEmpty())
            throw IllegalStateException("Chưa nhập Telegram bot token/chat ID")
        val url = "https://api.telegram.org/bot$token/sendMessage"
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 15000; conn.readTimeout = 30000
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        conn.doOutput = true
        val body = "chat_id=${URLEncoder.encode(chatId, "UTF-8")}" +
            "&text=${URLEncoder.encode(text, "UTF-8")}"
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        if (conn.responseCode !in 200..299)
            throw IllegalStateException("Telegram lỗi ${conn.responseCode}: " +
                (conn.errorStream?.bufferedReader()?.readText()?.take(200) ?: ""))
        return "Đã gửi cảnh báo Telegram"
    }

    /** Gửi email qua SMTP SSL 465 (Gmail app password do quản trị tự nhập, lưu mã hoá). */
    fun sendEmail(store: Store, subject: String, text: String): String {
        val host = store.getStr("smtpHost", "smtp.gmail.com").trim()
        val port = store.getInt("smtpPort", 465)
        val user = store.getStr("smtpUser").trim()
        val pass = Crypto.decrypt(store.getStr("smtpPassEnc"))
        val to = store.getStr("alertEmailTo").trim()
        if (user.isEmpty() || pass.isEmpty() || to.isEmpty())
            throw IllegalStateException("Chưa nhập đủ SMTP/email nhận cảnh báo")
        val socket = SSLSocketFactory.getDefault().createSocket()
        socket.connect(java.net.InetSocketAddress(host, port), 15000)
        socket.soTimeout = 20000
        val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
        val writer = socket.getOutputStream().bufferedWriter()
        fun readExpect(vararg codes: Int): String {
            var line = reader.readLine() ?: throw IllegalStateException("SMTP đóng kết nối")
            var full = line
            while (line.length > 3 && line[3] == '-') {
                line = reader.readLine() ?: break; full += "\n" + line
            }
            val code = full.take(3).toIntOrNull() ?: 0
            if (code !in codes) throw IllegalStateException("SMTP lỗi: ${full.take(200)}")
            return full
        }
        fun cmd(c: String, vararg codes: Int): String {
            writer.write(c + "\r\n"); writer.flush(); return readExpect(*codes)
        }
        try {
            readExpect(220)
            cmd("EHLO quangdev-call-manager", 250)
            cmd("AUTH LOGIN", 334)
            cmd(Base64.getEncoder().encodeToString(user.toByteArray()), 334)
            cmd(Base64.getEncoder().encodeToString(pass.toByteArray()), 235)
            cmd("MAIL FROM:<$user>", 250)
            cmd("RCPT TO:<$to>", 250, 251)
            cmd("DATA", 354)
            val msg = "From: QuangDev Call Manager <$user>\r\nTo: <$to>\r\n" +
                "Subject: =?UTF-8?B?${Base64.getEncoder().encodeToString(subject.toByteArray(Charsets.UTF_8))}?=\r\n" +
                "Content-Type: text/plain; charset=UTF-8\r\n\r\n$text\r\n.\r\n"
            writer.write(msg); writer.flush(); readExpect(250)
            cmd("QUIT", 221)
        } finally {
            try { socket.close() } catch (_: Throwable) {}
        }
        return "Đã gửi cảnh báo email"
    }

    /** Kiểm tra + gửi cảnh báo nếu có vấn đề (không gửi trùng trong 6 giờ). */
    fun runCheck(ctx: Context, force: Boolean = false): String {
        val store = Store(ctx)
        if (!store.getBool("alertsEnabled", false) && !force) return "Cảnh báo đang tắt"
        val problems = checkProblems(ctx, store)
        if (problems.isEmpty()) return "Không có vấn đề cần cảnh báo"
        val key = problems.joinToString("|").hashCode().toString()
        val lastAt = store.getStr("lastAlertAt").toLongOrNull() ?: 0
        if (!force && store.getStr("lastAlertKey") == key &&
            System.currentTimeMillis() - lastAt < 6 * 3600000L)
            return "Đã cảnh báo vấn đề này trong 6 giờ qua"
        val text = "🚨 QuangDev Call Manager\n" + problems.joinToString("\n")
        val results = mutableListOf<String>()
        if (Crypto.decrypt(store.getStr("telegramTokenEnc")).isNotEmpty())
            results.add(try { sendTelegram(store, text) } catch (e: Exception) { "Telegram: ${e.message}" })
        if (store.getStr("alertEmailTo").isNotEmpty())
            results.add(try { sendEmail(store, "Cảnh báo QuangDev Call Manager", text) }
                catch (e: Exception) { "Email: ${e.message}" })
        if (results.isEmpty()) return "Có vấn đề nhưng chưa cấu hình Telegram/email nhận cảnh báo"
        store.setStr("lastAlertKey", key)
        store.setStr("lastAlertAt", System.currentTimeMillis().toString())
        Audit.log(store, "Gửi cảnh báo quản trị", problems.joinToString("; "))
        return results.joinToString(" · ")
    }
}
