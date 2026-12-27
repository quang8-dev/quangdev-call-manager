package com.quangdev.callmanager

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.UUID

/** Khách hàng CRM: một khách gắn nhiều số/tài khoản Zalo/Messenger/Telegram. */
data class Customer(
    var id: String = UUID.randomUUID().toString(),
    var name: String = "",
    var phones: MutableList<String> = mutableListOf(),
    var zalo: String = "",
    var messenger: String = "",
    var telegram: String = "",
    var status: String = "Mới", // Mới|Đang chăm sóc|Tiềm năng|Đã chốt|Từ chối|Hẹn gọi lại
    var tags: String = "",
    var note: String = "",
    var ownerEmployee: String = "",
    var nextCallAt: Long = 0,
    var createdAt: Long = System.currentTimeMillis()
) {
    fun toJson() = JSONObject().apply {
        put("id", id); put("name", name); put("phones", JSONArray(phones))
        put("zalo", zalo); put("messenger", messenger); put("telegram", telegram)
        put("status", status); put("tags", tags); put("note", note)
        put("ownerEmployee", ownerEmployee); put("nextCallAt", nextCallAt); put("createdAt", createdAt)
    }
    companion object {
        fun fromJson(o: JSONObject): Customer {
            val phones = mutableListOf<String>()
            val arr = o.optJSONArray("phones")
            if (arr != null) for (i in 0 until arr.length()) phones.add(arr.optString(i))
            return Customer(o.optString("id", UUID.randomUUID().toString()), o.optString("name"),
                phones, o.optString("zalo"), o.optString("messenger"), o.optString("telegram"),
                o.optString("status", "Mới"), o.optString("tags"), o.optString("note"),
                o.optString("ownerEmployee"), o.optLong("nextCallAt"), o.optLong("createdAt"))
        }
        val STATUSES = listOf("Mới", "Đang chăm sóc", "Tiềm năng", "Đã chốt", "Từ chối", "Hẹn gọi lại")
    }
}

data class CrmTask(
    var id: String = UUID.randomUUID().toString(),
    var customerId: String = "",
    var customerName: String = "",
    var title: String = "",
    var dueAt: Long = 0,
    var done: Boolean = false,
    var employeeName: String = ""
) {
    fun toJson() = JSONObject().apply {
        put("id", id); put("customerId", customerId); put("customerName", customerName)
        put("title", title); put("dueAt", dueAt); put("done", done); put("employeeName", employeeName)
    }
    companion object {
        fun fromJson(o: JSONObject) = CrmTask(o.optString("id", UUID.randomUUID().toString()),
            o.optString("customerId"), o.optString("customerName"), o.optString("title"),
            o.optLong("dueAt"), o.optBoolean("done"), o.optString("employeeName"))
    }
}

data class CallScript(
    var id: String = UUID.randomUUID().toString(),
    var name: String = "",
    var body: String = "",
    var checklist: MutableList<String> = mutableListOf()
) {
    fun toJson() = JSONObject().apply {
        put("id", id); put("name", name); put("body", body); put("checklist", JSONArray(checklist))
    }
    companion object {
        fun fromJson(o: JSONObject): CallScript {
            val cl = mutableListOf<String>()
            val arr = o.optJSONArray("checklist")
            if (arr != null) for (i in 0 until arr.length()) cl.add(arr.optString(i))
            return CallScript(o.optString("id", UUID.randomUUID().toString()),
                o.optString("name"), o.optString("body"), cl)
        }
        fun defaults() = listOf(
            CallScript(name = "Chào hàng khách mới",
                body = "Chào anh/chị, em là … bên QuangDev. Em gọi trao đổi ngắn về …\n" +
                    "1) Hỏi nhu cầu hiện tại.\n2) Giới thiệu lợi ích chính, không nói quá.\n" +
                    "3) Báo giá rõ ràng, điều kiện kèm theo.\n4) Hẹn bước tiếp theo cụ thể.",
                checklist = mutableListOf("Chào hỏi + giới thiệu tên/công ty", "Hỏi nhu cầu khách",
                    "Giới thiệu lợi ích chính", "Báo giá rõ ràng", "Xử lý băn khoăn",
                    "Chốt bước tiếp theo/hẹn gọi lại", "Cảm ơn + nhắc kênh liên hệ")),
            CallScript(name = "Chăm sóc sau bán / bảo hành",
                body = "Chào anh/chị, em gọi hỏi thăm tình hình sử dụng …\n" +
                    "1) Sản phẩm dùng ổn không, có lỗi gì không?\n2) Hướng dẫn xử lý nếu có.\n" +
                    "3) Hỏi nhu cầu bổ sung/gia hạn.",
                checklist = mutableListOf("Hỏi thăm tình hình sử dụng", "Ghi nhận lỗi/yêu cầu",
                    "Hướng dẫn hoặc hẹn kỹ thuật", "Hỏi nhu cầu bổ sung", "Cảm ơn")),
            CallScript(name = "Nhắc thanh toán / gia hạn",
                body = "Chào anh/chị, em nhắc nhẹ về khoản … đến hạn ngày …\n" +
                    "Giữ giọng nhẹ nhàng, xác nhận thời gian thanh toán cụ thể.",
                checklist = mutableListOf("Nhắc khoản + hạn", "Xác nhận thời gian thanh toán",
                    "Gửi thông tin chuyển khoản", "Cảm ơn"))
        )
    }
}

object Crm {
    fun normalizePhone(s: String): String {
        var d = s.filter { it.isDigit() || it == '+' }
        if (d.startsWith("+84")) d = "0" + d.drop(3)
        if (d.startsWith("84") && d.length >= 11) d = "0" + d.drop(2)
        return d.filter { it.isDigit() }
    }

    fun customers(store: Store): MutableList<Customer> {
        val arr = JSONArray(store.getStr("customers", "[]"))
        val out = mutableListOf<Customer>()
        for (i in 0 until arr.length()) out.add(Customer.fromJson(arr.getJSONObject(i)))
        return out
    }
    fun saveCustomers(store: Store, list: List<Customer>) {
        val arr = JSONArray(); list.forEach { arr.put(it.toJson()) }
        store.setStr("customers", arr.toString())
    }
    fun tasks(store: Store): MutableList<CrmTask> {
        val arr = JSONArray(store.getStr("crmTasks", "[]"))
        val out = mutableListOf<CrmTask>()
        for (i in 0 until arr.length()) out.add(CrmTask.fromJson(arr.getJSONObject(i)))
        return out.sortedBy { it.dueAt }.toMutableList()
    }
    fun saveTasks(store: Store, list: List<CrmTask>) {
        val arr = JSONArray(); list.forEach { arr.put(it.toJson()) }
        store.setStr("crmTasks", arr.toString())
    }
    fun scripts(store: Store): MutableList<CallScript> {
        val raw = store.getStr("callScripts", "")
        if (raw.isEmpty()) {
            val def = CallScript.defaults().toMutableList()
            saveScripts(store, def); return def
        }
        val arr = JSONArray(raw)
        val out = mutableListOf<CallScript>()
        for (i in 0 until arr.length()) out.add(CallScript.fromJson(arr.getJSONObject(i)))
        return out
    }
    fun saveScripts(store: Store, list: List<CallScript>) {
        val arr = JSONArray(); list.forEach { arr.put(it.toJson()) }
        store.setStr("callScripts", arr.toString())
    }

    /** Tìm khách theo số điện thoại hoặc tên/tài khoản ứng dụng của bản ghi. */
    fun matchCustomer(store: Store, r: CallRecord): Customer? {
        val list = customers(store)
        val num = normalizePhone(r.number)
        if (num.length >= 7) {
            list.firstOrNull { c -> c.phones.any { normalizePhone(it) == num } }?.let { return it }
        }
        val contact = Fmt.noAccent(r.contact.trim())
        if (contact.isNotEmpty()) {
            return list.firstOrNull { c ->
                Fmt.noAccent(c.name) == contact ||
                    Fmt.noAccent(c.zalo) == contact ||
                    Fmt.noAccent(c.messenger) == contact ||
                    Fmt.noAccent(c.telegram) == contact
            }
        }
        return null
    }

    /** Đồng bộ danh bạ máy vào CRM, gộp theo số điện thoại. Trả (thêm mới, cập nhật). */
    fun importContacts(ctx: Context, store: Store): Pair<Int, Int> {
        val list = customers(store)
        var added = 0; var updated = 0
        val uri = android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val cols = arrayOf(android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER)
        ctx.contentResolver.query(uri, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(0) ?: continue
                val phone = c.getString(1) ?: continue
                val norm = normalizePhone(phone)
                if (norm.length < 7) continue
                val existing = list.firstOrNull { cust ->
                    cust.phones.any { normalizePhone(it) == norm }
                }
                if (existing == null) {
                    list.add(Customer(name = name, phones = mutableListOf(phone),
                        ownerEmployee = store.deviceEmployee()?.name ?: ""))
                    added++
                } else if (existing.name.isBlank()) {
                    existing.name = name; updated++
                }
            }
        }
        saveCustomers(store, list)
        return added to updated
    }

    /** Cảm xúc ước lượng từ văn bản/tóm tắt/ghi chú (AI chấm chi tiết ở v0.4). */
    fun sentimentOf(r: CallRecord): String {
        val text = Fmt.noAccent("${r.transcript} ${r.summary} ${r.note}")
        if (text.isBlank()) return "Chưa rõ"
        val positive = listOf("cam on", "hai long", "dong y", "chot", "tot", "vui", "ung ho", "dat hang")
        val negative = listOf("khong hai long", "phan nan", "buc xuc", "tu choi", "khong mua",
            "qua dat", "that vong", "khieu nai", "loi", "hong")
        val p = positive.count { text.contains(it) }
        val n = negative.count { text.contains(it) }
        return when {
            p > n -> "Tích cực"
            n > p -> "Tiêu cực"
            else -> "Trung tính"
        }
    }

    fun scheduleReminder(ctx: Context, task: CrmTask) {
        try {
            val am = ctx.getSystemService(AlarmManager::class.java)
            val intent = Intent(ctx, ReminderReceiver::class.java)
                .putExtra("title", task.title)
                .putExtra("customer", task.customerName)
            val pi = PendingIntent.getBroadcast(ctx, task.id.hashCode(), intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            if (task.dueAt > System.currentTimeMillis()) {
                if (Build.VERSION.SDK_INT >= 23)
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, task.dueAt, pi)
                else am.set(AlarmManager.RTC_WAKEUP, task.dueAt, pi)
            }
        } catch (_: Throwable) {}
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        try {
            RecorderService.ensureChannel(ctx)
            val title = intent.getStringExtra("title") ?: "Nhắc việc gọi khách"
            val customer = intent.getStringExtra("customer") ?: ""
            val open = PendingIntent.getActivity(ctx, 7, Intent(ctx, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val n = Notification.Builder(ctx, RecorderService.CHANNEL)
                .setSmallIcon(android.R.drawable.sym_call_outgoing)
                .setContentTitle("⏰ $title")
                .setContentText(if (customer.isEmpty()) "Đến giờ gọi lại khách" else "Khách: $customer")
                .setContentIntent(open).setAutoCancel(true).build()
            ctx.getSystemService(NotificationManager::class.java)
                .notify((System.currentTimeMillis() % 100000).toInt(), n)
        } catch (_: Throwable) {}
    }
}

object Kpi {
    data class EmployeeKpi(val name: String, val calls: Int, val seconds: Long,
                           val answered: Int, val missed: Int, val recorded: Int) {
        val avgSec: Long get() = if (calls == 0) 0 else seconds / calls
        val answerRate: Int get() = if (calls == 0) 0 else answered * 100 / calls
        val score: Long get() = calls * 10L + seconds / 60 + answered * 5L
    }

    fun byEmployee(records: List<CallRecord>): List<EmployeeKpi> =
        records.groupBy { it.employeeName.ifEmpty { "Chưa gán" } }
            .map { (name, list) ->
                EmployeeKpi(name, list.size, list.sumOf { it.durationSec },
                    list.count { it.durationSec > 0 && it.direction != "Nhỡ" },
                    list.count { it.direction == "Nhỡ" },
                    list.count { it.kind != "log" })
            }.sortedByDescending { it.score }

    /** Giờ vàng: số cuộc gọi + thời lượng theo giờ trong ngày. */
    fun goldenHours(records: List<CallRecord>): List<Report.Row> =
        (0..23).map { h ->
            val list = records.filter {
                Calendar.getInstance().apply { timeInMillis = it.startedAt }
                    .get(Calendar.HOUR_OF_DAY) == h
            }
            Report.Row("%02d:00".format(h), list.size, list.sumOf { it.durationSec })
        }.filter { it.calls > 0 }.sortedByDescending { it.calls }

    fun kpiCsv(records: List<CallRecord>): String {
        val sb = StringBuilder("﻿")
        sb.append("Nhân viên;Cuộc gọi;Tổng thời lượng (giây);Trung bình (giây);Nghe máy;Nhỡ;Tỷ lệ nghe %;Có bản ghi;Điểm KPI\n")
        for (k in byEmployee(records)) {
            sb.append(listOf(k.name, k.calls, k.seconds, k.avgSec, k.answered, k.missed,
                k.answerRate, k.recorded, k.score).joinToString(";")).append("\n")
        }
        sb.append("\nGiờ vàng;Cuộc gọi;Thời lượng (giây)\n")
        for (r in goldenHours(records)) sb.append("${r.label};${r.calls};${r.seconds}\n")
        return sb.toString()
    }
}
