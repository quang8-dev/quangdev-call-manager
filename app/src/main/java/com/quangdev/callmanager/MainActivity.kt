package com.quangdev.callmanager

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognizerIntent
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val navy = Color.rgb(13, 38, 76)
    private val navy2 = Color.rgb(24, 64, 128)
    private val gold = Color.rgb(245, 176, 35)
    private val bg = Color.rgb(237, 242, 248)
    private val ink = Color.rgb(24, 34, 48)
    private val muted = Color.rgb(96, 110, 130)
    private val green = Color.rgb(22, 138, 72)
    private val red = Color.rgb(198, 48, 49)

    private lateinit var store: Store
    private var unlocked = false
    private var expectReturn = false
    private var tab = "home"
    private var searchQuery = ""
    private var filterApp = "Tất cả"
    private var filterEmployee = "Tất cả"
    private var filterSentiment = "Tất cả"
    private var period = "week"
    private var player: MediaPlayer? = null
    private var micTestRecorder: Mp3Recorder? = null
    private var adminUnlocked = false
    private var micTestFile: File? = null
    private val io = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        try {
            store = Store(this)
            if (store.getStr("deviceId").isEmpty())
                store.setStr("deviceId", "android-" + UUID.randomUUID().toString().take(8))
            try { RecorderService.ensureChannel(this) } catch (_: Exception) {}
            handleOAuthIntent(intent)
            showPin()
            val crash = CrashLog.read(this)
            if (crash.isNotEmpty()) showCrashDialog(crash)
        } catch (e: Throwable) {
            try { CrashLog.write(this, "Khởi động MainActivity", e) } catch (_: Exception) {}
            showErrorScreen(e)
        }
    }

    private fun showCrashDialog(log: String) {
        AlertDialog.Builder(this)
            .setTitle("Lần mở trước app gặp lỗi")
            .setMessage("App đã ghi lại nhật ký lỗi. Bạn có thể chia sẻ nhật ký này để được sửa lỗi, hoặc bỏ qua để dùng tiếp.")
            .setPositiveButton("Chia sẻ nhật ký") { _, _ -> shareCrashLog(log) }
            .setNegativeButton("Bỏ qua") { _, _ -> CrashLog.clear(this) }
            .show()
    }

    private fun shareCrashLog(log: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Nhật ký lỗi QuangDev Call Manager")
            putExtra(Intent.EXTRA_TEXT, log.take(30000))
        }
        startActivity(Intent.createChooser(send, "Chia sẻ nhật ký lỗi"))
    }

    private fun showErrorScreen(e: Throwable) {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(bg)
            setPadding(dp(24), dp(40), dp(24), dp(24))
        }
        root.addView(tv("⚠️ App gặp lỗi khi khởi động", 20f, navy, true))
        root.addView(tv("Lỗi: ${e.javaClass.simpleName}: ${e.message ?: "không rõ"}\n\nHãy chia sẻ nhật ký lỗi để được hỗ trợ, hoặc gỡ app cài lại bản mới nhất.", 15f, ink))
        root.addView(btn("Chia sẻ nhật ký lỗi", primary = true) { shareCrashLog(CrashLog.read(this)) })
        root.addView(btn("Thử mở lại") { recreate() })
        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (handleOAuthIntent(intent) && unlocked) render()
    }

    private fun handleOAuthIntent(intent: Intent?): Boolean {
        val data = intent?.data ?: return false
        if (data.toString().startsWith(Drive.REDIRECT)) {
            toast("Đang kết nối Google Drive…")
            io.execute {
                val msg = try { Drive.handleRedirect(store, data) }
                    catch (e: Exception) { "Kết nối Drive lỗi: ${e.message}" }
                runOnUiThread { toast(msg); if (unlocked) render() }
            }
            return true
        }
        return false
    }

    override fun onPause() {
        super.onPause()
        if (unlocked && !expectReturn && store.getBool("autoLock", true)) {
            unlocked = false; adminUnlocked = false
        }
    }
    override fun onResume() {
        super.onResume()
        expectReturn = false
        if (!unlocked) showPin() else render()
    }
    override fun onDestroy() { player?.release(); super.onDestroy() }

    // ---------- UI helpers ----------
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun tv(text: String, size: Float = 15f, color: Int = ink, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text; textSize = size; setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setLineSpacing(0f, 1.15f)
        }
    private fun btn(text: String, primary: Boolean = false, danger: Boolean = false, onClick: () -> Unit): Button =
        Button(this).apply {
            this.text = text; isAllCaps = false; textSize = 14f
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(when { danger -> red; primary -> navy2; else -> Color.WHITE })
                if (!primary && !danger) setStroke(dp(1), Color.rgb(196, 208, 224))
            }
            setTextColor(if (primary || danger) Color.WHITE else navy)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { setMargins(0, dp(4), dp(8), dp(4)) }
            setOnClickListener { onClick() }
        }
    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat(); setColor(Color.WHITE)
        }
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(0, 0, 0, dp(12)) }
        elevation = dp(2).toFloat()
    }
    private fun input(hint: String, value: String = "", numeric: Boolean = false,
                      password: Boolean = false, multi: Boolean = false): EditText =
        EditText(this).apply {
            this.hint = hint; setText(value); textSize = 15f
            inputType = when {
                password -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
                numeric -> InputType.TYPE_CLASS_NUMBER
                multi -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                else -> InputType.TYPE_CLASS_TEXT
            }
            if (multi) minLines = 3
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat(); setColor(Color.rgb(246, 248, 251))
                setStroke(dp(1), Color.rgb(196, 208, 224))
            }
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { setMargins(0, dp(4), 0, dp(8)) }
        }
    private fun switchRow(label: String, desc: String, checked: Boolean, onChange: (Boolean) -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(tv(label, 15f, ink, true))
        if (desc.isNotEmpty()) texts.addView(tv(desc, 13f, muted))
        row.addView(texts)
        row.addView(Switch(this).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, v -> onChange(v) }
        })
        return row
    }
    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    private fun confirm(title: String, msg: String, ok: String = "Đồng ý", action: () -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setMessage(msg)
            .setPositiveButton(ok) { _, _ -> action() }
            .setNegativeButton("Huỷ", null).show()
    }
    private fun choose(title: String, options: List<String>, action: (String) -> Unit) {
        AlertDialog.Builder(this).setTitle(title)
            .setItems(options.toTypedArray()) { _, i -> action(options[i]) }.show()
    }

    // ---------- PIN ----------
    private fun showPin() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(navy); setPadding(dp(28), dp(48), dp(28), dp(28))
        }
        root.addView(tv("📞", 54f, gold).apply { gravity = Gravity.CENTER })
        root.addView(tv("QuangDev Call Manager", 24f, Color.WHITE, true).apply { gravity = Gravity.CENTER })
        root.addView(tv("Quản lý cuộc gọi nhân viên", 15f, Color.rgb(180, 200, 230)).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(4), 0, dp(28))
        })
        val first = !store.hasPin()
        root.addView(tv(if (first) "Đặt mã PIN quản trị (4–8 số)" else "Nhập mã PIN để mở app",
            16f, Color.WHITE, true))
        val pin = input("Mã PIN", password = true)
        root.addView(pin)
        var confirmPin: EditText? = null
        if (first) {
            confirmPin = input("Nhập lại mã PIN", password = true)
            root.addView(confirmPin)
            root.addView(tv("PIN chỉ lưu dạng băm trên máy này. Quên PIN sẽ phải xoá dữ liệu app và cài đặt lại; bản ghi đã lên Drive vẫn còn.",
                13f, Color.rgb(180, 200, 230)))
        }
        root.addView(btn(if (first) "Đặt PIN & vào app" else "Mở app", primary = true) {
            val p = pin.text.toString().trim()
            when {
                p.length !in 4..8 || !p.all { it.isDigit() } -> toast("PIN phải là 4–8 chữ số")
                first && p != confirmPin?.text.toString().trim() -> toast("Hai lần nhập PIN chưa khớp")
                first -> { store.setPin(p); unlocked = true; afterUnlock() }
                store.pinLockSeconds() > 0 ->
                    toast("Nhập sai nhiều lần, thử lại sau ${store.pinLockSeconds()} giây")
                store.checkPin(p) -> { unlocked = true; afterUnlock() }
                else -> toast(if (store.pinLockSeconds() > 0)
                    "Sai mã PIN. Đã khoá tạm ${store.pinLockSeconds()} giây" else "Sai mã PIN")
            }
        }.apply {
            background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(gold) }
            setTextColor(navy)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, dp(12), 0, 0) }
        })
        setContentView(ScrollView(this).apply { setBackgroundColor(navy); addView(root) })
    }

    private fun afterUnlock() {
        try { store.cleanupRetention() } catch (_: Exception) {}
        // Chỉ khởi động dịch vụ ghi âm khi đã có quyền micro: Android 14/realme UI
        // giết tiến trình nếu startForegroundService kiểu microphone chưa có quyền.
        if (store.getBool("monitorEnabled", true)) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                try { RecorderService.start(this) } catch (e: Throwable) {
                    try { CrashLog.write(this, "Khởi động dịch vụ ghi âm", e) } catch (_: Exception) {}
                }
            } else {
                toast("Hãy bấm Cấp quyền cơ bản để bật theo dõi & ghi âm")
            }
        }
        try { DriveUploadJob.schedule(this) } catch (_: Exception) {}
        // Việc nền khi mở khoá có giãn cách để khỏi tốn pin/dữ liệu mỗi lần mở app.
        io.execute {
            val now = System.currentTimeMillis()
            fun due(key: String, everyMs: Long): Boolean {
                val last = store.getStr(key).toLongOrNull() ?: 0
                if (now - last < everyMs) return false
                store.setStr(key, now.toString()); return true
            }
            try { if (due("lastCallLogSync", 3600000)) RecorderService.syncCallLog(this) } catch (_: Throwable) {}
            try { if (due("lastAlertCheck", 3600000)) Alerts.runCheck(this) } catch (_: Throwable) {}
            try {
                if (ServerSync.isConnected(store) && due("lastServerSync", 1800000)) {
                    ServerSync.heartbeat(this, store)
                    ServerSync.uploadPending(this, store)
                }
            } catch (_: Throwable) {}
        }
        try { render() } catch (e: Throwable) {
            try { CrashLog.write(this, "Vẽ màn hình chính", e) } catch (_: Exception) {}
            showErrorScreen(e)
        }
    }

    // ---------- Khung chính ----------
    private fun render() {
        if (!unlocked) { showPin(); return }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(bg)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(navy)
            setPadding(dp(18), dp(16), dp(18), dp(10))
        }
        header.addView(tv("📞 QuangDev Call Manager", 20f, Color.WHITE, true))
        val emp = store.deviceEmployee()
        header.addView(tv("Máy của: ${emp?.name ?: "chưa gán nhân viên"} · v0.6 nội bộ · ghi âm MP3",
            13f, Color.rgb(180, 200, 230)))
        root.addView(header)

        val tabs = listOf("home" to "🏠 Tổng quan", "records" to "🎙 Bản ghi",
            "employees" to "👥 Nhân viên", "crm" to "🤝 CRM khách", "report" to "📊 Báo cáo",
            "drive" to "☁️ Drive & AI", "guide" to "📖 Hướng dẫn")
        val tabRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((key, label) in tabs) {
            tabRow.addView(btn(label, primary = tab == key) { tab = key; render() })
        }
        root.addView(HorizontalScrollView(this).apply {
            setBackgroundColor(Color.WHITE); addView(tabRow)
            setPadding(dp(8), dp(4), dp(8), dp(4))
        })

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(14), dp(14), dp(28))
        }
        when (tab) {
            "home" -> homeTab(content)
            "records" -> recordsTab(content)
            "employees" -> employeesTab(content)
            "crm" -> crmTab(content)
            "report" -> reportTab(content)
            "drive" -> driveTab(content)
            "guide" -> guideTab(content)
        }
        root.addView(ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(content)
        })
        setContentView(root)
    }

    // ---------- Tổng quan ----------
    private fun homeTab(content: LinearLayout) {
        val records = store.records()
        val today = Report.filterPeriod(records, "today")
        val pending = records.count { it.uploadState in listOf("pending", "error") }
        val totalSize = records.sumOf { if (it.localDeleted) 0 else it.fileSize }

        val stats = card()
        stats.addView(tv("Hôm nay: ${today.size} cuộc gọi · ${Fmt.duration(today.sumOf { it.durationSec })}", 17f, navy, true))
        stats.addView(tv("Tổng bản ghi: ${records.size} · dung lượng trên máy: ${Fmt.size(totalSize)} · chờ tải Drive: $pending", 14f, muted))
        stats.addView(tv("Drive: ${if (store.getBool("driveConnected", false)) "đã kết nối" else "chưa kết nối (mục Drive & AI)"}", 14f, muted))
        content.addView(stats)

        val control = card()
        control.addView(tv("Theo dõi & ghi âm", 17f, navy, true))
        control.addView(switchRow("Dịch vụ theo dõi cuộc gọi",
            "Luôn hiện thông báo đang theo dõi; tắt là không ghi tự động",
            store.getBool("monitorEnabled", true)) { v ->
            if (!v && store.hasAdminPin() && !adminUnlocked) {
                requireAdmin("tắt theo dõi/ghi âm") {
                    store.setBool("monitorEnabled", false)
                    stopService(Intent(this, RecorderService::class.java))
                    Audit.log(store, "Tắt theo dõi/ghi âm")
                    render()
                }
                render(); return@switchRow
            }
            store.setBool("monitorEnabled", v)
            Audit.log(store, if (v) "Bật theo dõi/ghi âm" else "Tắt theo dõi/ghi âm")
            if (v) try { RecorderService.start(this) } catch (_: Exception) {}
            else stopService(Intent(this, RecorderService::class.java))
        })
        control.addView(switchRow("Ghi âm tự động: điện thoại thường", "",
            store.getBool("autoRecordPhone", true)) { store.setBool("autoRecordPhone", it) })
        control.addView(switchRow("Ghi âm tự động: Zalo/Tammi/Messenger/Telegram/Viber/WhatsApp",
            "Nhận biết qua thông báo cuộc gọi, cần quyền Đọc thông báo",
            store.getBool("autoRecordVoip", true)) { store.setBool("autoRecordVoip", it) })
        control.addView(switchRow("Tiếng bip nhắc đang ghi âm", "Bip lúc bắt đầu và định kỳ",
            store.getBool("beepEnabled", true)) { store.setBool("beepEnabled", it) })
        val beepRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        beepRow.addView(tv("Khoảng cách bip (giây, 0 = chỉ lúc bắt đầu): ", 14f))
        val beepInput = input("30", store.getInt("beepEverySec", 30).toString(), numeric = true)
        beepInput.layoutParams = LinearLayout.LayoutParams(dp(90), ViewGroup.LayoutParams.WRAP_CONTENT)
        beepRow.addView(beepInput)
        beepRow.addView(btn("Lưu") {
            store.setInt("beepEverySec", beepInput.text.toString().toIntOrNull() ?: 30)
            toast("Đã lưu khoảng cách bip")
        })
        control.addView(beepRow)
        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(btn("🎙 Ghi âm thử ngay", primary = true) {
            RecorderService.command(this, RecorderService.ACTION_START, "Khác", "Ghi âm thử", "", "Thử")
            toast("Đang ghi âm thử, bấm Dừng ghi khi xong")
        })
        btnRow.addView(btn("⏹ Dừng ghi") {
            RecorderService.command(this, RecorderService.ACTION_STOP)
            toast("Đã dừng, bản ghi nằm trong mục Bản ghi")
        })
        control.addView(btnRow)
        content.addView(control)

        val video = card()
        video.addView(tv("🎥 Ghi hình cuộc gọi video", 17f, navy, true))
        video.addView(tv("Chỉ ghi khi bấm nút và đồng ý hộp thoại Android. Ghi cả hình + tiếng, có nút dừng nổi.", 14f, muted))
        video.addView(btn("Bắt đầu ghi hình video", primary = true) { startVideoFlow() })
        video.addView(btn("⏹ Dừng ghi hình") { ScreenRecordService.stop(this); toast("Đã gửi lệnh dừng ghi hình") })
        content.addView(video)

        content.addView(micTestCard())

        val perms = card()
        perms.addView(tv("Cấp quyền", 17f, navy, true))
        perms.addView(tv(permissionStatus(), 14f, muted))
        val prow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        prow.addView(btn("Cấp quyền cơ bản", primary = true) { requestBasicPermissions() })
        prow.addView(btn("Quyền Đọc thông báo") {
            expectReturn = true
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        })
        perms.addView(prow)
        val prow2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        prow2.addView(btn("Nút nổi trên ứng dụng khác") {
            expectReturn = true
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")))
        })
        prow2.addView(btn("Tắt tối ưu pin") {
            expectReturn = true
            try {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName")))
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        })
        perms.addView(prow2)
        perms.addView(btn("Đồng bộ nhật ký cuộc gọi") {
            io.execute { RecorderService.syncCallLog(this); runOnUiThread { toast("Đã đồng bộ nhật ký"); render() } }
        })
        content.addView(perms)

        val sec = card()
        sec.addView(tv("Bảo mật", 17f, navy, true))
        sec.addView(switchRow("Tự khóa khi rời app", "Mở lại phải nhập PIN",
            store.getBool("autoLock", true)) { store.setBool("autoLock", it) })
        val srow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        srow.addView(btn("Đổi PIN") { changePinDialog() })
        srow.addView(btn("Khóa ngay") { unlocked = false; adminUnlocked = false; showPin() })
        sec.addView(srow)
        content.addView(sec)
    }


    // ---------- Kiểm tra micro & nguồn âm thanh ----------
    private fun micTestCard(): View {
        val c = card()
        c.addView(tv("🎤 Kiểm tra micro & nguồn âm thanh", 17f, navy, true))
        c.addView(tv("Bản ghi lưu MP3 thật. Nếu file ghi âm im lặng/không nghe được, hãy ghi thử 5 giây, " +
            "nói to gần máy, nghe lại và chọn nguồn nghe rõ nhất cho máy này.", 14f, muted))
        val srcPref = store.getStr("audioSource", AudioSources.AUTO)
        val best = store.getStr("bestAudioSource")
        c.addView(tv("Nguồn đang chọn: ${AudioSources.label(srcPref)}" +
            if (best.isNotEmpty()) "\nNguồn tốt đã biết trên máy này: ${AudioSources.label(best)}" else "",
            14f, ink))
        val srow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        srow.addView(btn("Chọn nguồn âm thanh") {
            choose("Nguồn âm thanh ghi cuộc gọi", AudioSources.options.map { it.second }) { label ->
                val key = AudioSources.options.first { it.second == label }.first
                store.setStr("audioSource", key)
                toast("Đã chọn: $label"); render()
            }
        })
        val br = store.getInt("mp3BitrateKbps", 64)
        srow.addView(btn("MP3: $br kbps") {
            choose("Chất lượng MP3", listOf("32 kbps (tiết kiệm nhất, tiếng nói)", "64 kbps (nhẹ, rõ tiếng nói)", "128 kbps (rõ hơn, file gấp đôi)")) { label ->
                store.setInt("mp3BitrateKbps", when {
                    label.startsWith("128") -> 128; label.startsWith("32") -> 32; else -> 64 })
                toast("Đã lưu chất lượng MP3"); render()
            }
        })
        c.addView(srow)
        val levelLabel = tv("Mức âm lượng: —", 14f, muted)
        val levelBarWrap = LinearLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(18))
            background = GradientDrawable().apply {
                cornerRadius = dp(5).toFloat(); setColor(Color.rgb(226, 233, 244))
            }
        }
        val levelBar = View(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(5).toFloat(); setColor(green)
            }
            layoutParams = LinearLayout.LayoutParams(dp(4), ViewGroup.LayoutParams.MATCH_PARENT)
        }
        levelBarWrap.addView(levelBar)
        c.addView(levelLabel); c.addView(levelBarWrap)
        val resultLabel = tv("", 14f, ink)
        val trow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        trow.addView(btn("🎙 Ghi thử 5 giây", primary = true) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                toast("Hãy bấm Cấp quyền cơ bản và cho phép Micro trước"); return@btn
            }
            val f = File(store.recordingsDir(), "kiem-tra-micro.mp3")
            micTestFile = f
            val rec = Mp3Recorder(this, store, f) { level, db, silent ->
                runOnUiThread {
                    levelBar.layoutParams = LinearLayout.LayoutParams(
                        (resources.displayMetrics.widthPixels * 0.8 * level).toInt().coerceAtLeast(dp(4)),
                        ViewGroup.LayoutParams.MATCH_PARENT)
                    levelLabel.text = "Mức âm lượng: ${"%.0f".format(db)} dB" +
                        if (silent) " · ⚠️ đang im lặng, hãy nói to/bật loa ngoài" else ""
                }
            }
            micTestRecorder = rec
            if (!rec.start()) { toast("Không mở được micro: ${rec.error}"); return@btn }
            resultLabel.text = "Đang ghi thử… hãy nói: A lô, một hai ba bốn năm"
            io.execute {
                Thread.sleep(5000)
                val ok = rec.stop()
                runOnUiThread {
                    val st = rec.stats
                    resultLabel.text = if (ok && !st.isSilent) {
                        store.setStr("bestAudioSource", st.sourceUsed)
                        "✅ Nghe rõ! ${st.describe()}\nĐã nhớ nguồn này cho máy. Bấm Nghe lại để kiểm tra."
                    } else if (ok) {
                        "⚠️ File có tiếng rất nhỏ/im lặng (${st.describe()}). " +
                            "Hãy chọn nguồn âm thanh khác ở trên rồi ghi thử lại, hoặc bật loa ngoài khi gọi."
                    } else "❌ Ghi thử lỗi: ${rec.error}"
                }
            }
        })
        trow.addView(btn("▶ Nghe lại bản ghi thử") {
            val f = micTestFile ?: File(store.recordingsDir(), "kiem-tra-micro.mp3")
            if (!f.exists()) { toast("Chưa có bản ghi thử"); return@btn }
            try {
                player?.release()
                player = MediaPlayer().apply { setDataSource(f.absolutePath); prepare(); start() }
                toast("Đang phát bản ghi thử MP3 (${Fmt.size(f.length())})")
            } catch (e: Exception) { toast("Không phát được: ${e.message}") }
        })
        c.addView(trow)
        c.addView(resultLabel)
        c.addView(btn("🔍 Tự dò nguồn tốt nhất trên máy này") {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                toast("Hãy cấp quyền Micro trước"); return@btn
            }
            resultLabel.text = "Đang dò 3 nguồn, hãy nói liên tục gần máy khoảng 3 giây…"
            io.execute {
                val results = listOf("voice_communication", "mic", "voice_recognition")
                    .map { it to Mp3Recorder.probeSource(this, it) }
                val bestSrc = results.filter { it.second > -999 }.maxByOrNull { it.second }
                runOnUiThread {
                    if (bestSrc == null) {
                        resultLabel.text = "❌ Không nguồn nào mở được micro. Kiểm tra quyền Micro."
                    } else {
                        store.setStr("bestAudioSource", bestSrc.first)
                        resultLabel.text = "Kết quả dò nguồn (cao hơn = rõ hơn):\n" +
                            results.joinToString("\n") {
                                "• ${AudioSources.label(it.first)}: " +
                                    if (it.second <= -999) "lỗi" else "${"%.0f".format(it.second)} dB"
                            } + "\n✅ Đã chọn nguồn tốt nhất: ${AudioSources.label(bestSrc.first)}"
                    }
                }
            }
        })
        c.addView(btn("🔁 Chuyển tất cả bản ghi cũ sang MP3") {
            val olds = store.records().filter {
                it.kind == "audio" && it.filePath.isNotEmpty() &&
                    !it.filePath.endsWith(".mp3", true) && File(it.filePath).exists()
            }
            if (olds.isEmpty()) { toast("Không còn bản ghi cũ nào cần chuyển"); return@btn }
            confirm("Chuyển ${olds.size} bản ghi cũ sang MP3?",
                "File cũ .m4a sẽ được chuyển thành MP3 thật; bản đã tải Drive sẽ chờ tải lại bản MP3.", "Chuyển") {
                toast("Đang chuyển ${olds.size} bản ghi…")
                io.execute {
                    var ok = 0
                    val br2 = store.mp3Bitrate()
                    for (r in olds) {
                        val src = File(r.filePath)
                        val out = File(src.parentFile, src.nameWithoutExtension + ".mp3")
                        if (Mp3Convert.convertToMp3(this, src, out, br2)) {
                            r.filePath = out.absolutePath; r.mp3Path = out.absolutePath
                            r.fileSize = out.length(); r.bitrateKbps = br2
                            if (r.uploadState == "uploaded") r.uploadState = "pending"
                            store.updateRecord(r); ok++
                        }
                    }
                    runOnUiThread { toast("Đã chuyển $ok/${olds.size} bản ghi sang MP3"); render() }
                }
            }
        })
        return c
    }

    private fun permissionStatus(): String {
        fun has(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
        val notifAccess = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
            ?.contains(packageName) == true
        fun mark(ok: Boolean) = if (ok) "✅" else "❌"
        return listOf(
            "${mark(has(Manifest.permission.RECORD_AUDIO))} Micro",
            "${mark(has(Manifest.permission.READ_PHONE_STATE))} Điện thoại",
            "${mark(has(Manifest.permission.READ_CALL_LOG))} Nhật ký cuộc gọi",
            "${mark(Build.VERSION.SDK_INT < 33 || has(Manifest.permission.POST_NOTIFICATIONS))} Thông báo",
            "${mark(notifAccess)} Đọc thông báo (cuộc gọi Zalo/Tammi/...)",
            "${mark(Settings.canDrawOverlays(this))} Nút nổi ghi hình"
        ).joinToString("\n")
    }

    private fun requestBasicPermissions() {
        val wanted = mutableListOf(Manifest.permission.RECORD_AUDIO,
            Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG,
            Manifest.permission.READ_CONTACTS)
        if (Build.VERSION.SDK_INT >= 33) wanted.add(Manifest.permission.POST_NOTIFICATIONS)
        expectReturn = true
        requestPermissions(wanted.toTypedArray(), 10)
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        expectReturn = false
        if (unlocked) render()
    }

    private fun changePinDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(10), dp(20), 0)
        }
        val old = input("PIN hiện tại", password = true)
        val new1 = input("PIN mới 4–8 số", password = true)
        val new2 = input("Nhập lại PIN mới", password = true)
        layout.addView(old); layout.addView(new1); layout.addView(new2)
        AlertDialog.Builder(this).setTitle("Đổi mã PIN").setView(layout)
            .setPositiveButton("Đổi") { _, _ ->
                val p = new1.text.toString().trim()
                when {
                    !store.checkPin(old.text.toString().trim()) -> toast("PIN hiện tại không đúng")
                    p.length !in 4..8 || !p.all { it.isDigit() } -> toast("PIN mới phải là 4–8 chữ số")
                    p != new2.text.toString().trim() -> toast("Hai lần nhập PIN mới chưa khớp")
                    else -> { store.setPin(p); toast("Đã đổi PIN") }
                }
            }.setNegativeButton("Huỷ", null).show()
    }

    // ---------- Ghi hình video ----------
    private fun startVideoFlow() {
        choose("Đang gọi video bằng ứng dụng nào?",
            listOf("Zalo", "Tammi", "Messenger", "Telegram", "Viber", "WhatsApp", "Khác")) { app ->
            val layout = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(10), dp(20), 0)
            }
            val contact = input("Tên khách hàng (không bắt buộc)")
            layout.addView(contact)
            AlertDialog.Builder(this).setTitle("Ghi hình cuộc gọi $app")
                .setMessage("Android sẽ hỏi đồng ý ghi màn hình. Sau khi đồng ý, quay lại cuộc gọi video; bấm nút ⏹ nổi hoặc thông báo để dừng.")
                .setView(layout)
                .setPositiveButton("Tiếp tục") { _, _ ->
                    store.setStr("pendingVideoApp", app)
                    store.setStr("pendingVideoContact", contact.text.toString().trim())
                    val mpm = getSystemService(MediaProjectionManager::class.java)
                    expectReturn = true
                    @Suppress("DEPRECATION")
                    startActivityForResult(mpm.createScreenCaptureIntent(), 20)
                }.setNegativeButton("Huỷ", null).show()
        }
    }

    @Deprecated("deprecated")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        expectReturn = false
        when (requestCode) {
            20 -> {
                if (resultCode == RESULT_OK && data != null) {
                    val i = Intent(this, ScreenRecordService::class.java)
                        .putExtra("resultCode", resultCode).putExtra("data", data)
                        .putExtra("app", store.getStr("pendingVideoApp", "Video"))
                        .putExtra("contact", store.getStr("pendingVideoContact"))
                    if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
                    toast("Đang ghi hình, quay lại cuộc gọi video nhé")
                } else toast("Chưa đồng ý ghi màn hình nên chưa ghi")
            }
            30 -> {
                val results = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                val text = results?.firstOrNull()
                if (!text.isNullOrEmpty()) {
                    val id = store.getStr("dictateRecordId")
                    val rec = store.records().firstOrNull { it.id == id }
                    if (rec != null) {
                        rec.note = (rec.note + " " + text).trim()
                        store.updateRecord(rec)
                        toast("Đã thêm ghi chú bằng giọng nói")
                    }
                }
                if (unlocked) render()
            }
        }
    }

    // ---------- Bản ghi ----------
    private fun recordsTab(content: LinearLayout) {
        val search = input("🔎 Tìm tên khách, số, thẻ, nội dung…", searchQuery)
        content.addView(search)
        val frow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        frow.addView(btn("Ứng dụng: $filterApp") {
            choose("Lọc theo ứng dụng", listOf("Tất cả") + Apps.names) { filterApp = it; render() }
        })
        frow.addView(btn("Nhân viên: $filterEmployee") {
            choose("Lọc theo nhân viên",
                listOf("Tất cả") + store.employees().map { it.name }) { filterEmployee = it; render() }
        })
        frow.addView(btn("Cảm xúc: $filterSentiment") {
            choose("Lọc theo cảm xúc cuộc gọi",
                listOf("Tất cả", "Tích cực", "Trung tính", "Tiêu cực", "Chưa rõ")) {
                filterSentiment = it; render()
            }
        })
        frow.addView(btn("Tìm", primary = true) { searchQuery = search.text.toString(); render() })
        content.addView(frow)

        val q = Fmt.noAccent(searchQuery.trim())
        val list = store.activeRecords().filter { r ->
            (filterApp == "Tất cả" || r.app == filterApp) &&
            (filterEmployee == "Tất cả" || r.employeeName == filterEmployee) &&
            (filterSentiment == "Tất cả" || Crm.sentimentOf(r) == filterSentiment) &&
            (q.isEmpty() || Fmt.noAccent("${r.contact} ${r.number} ${r.tag} ${r.note} ${r.transcript} ${r.summary} ${r.employeeName}").contains(q))
        }
        content.addView(tv("${list.size} bản ghi", 14f, muted, true))
        if (list.isEmpty()) content.addView(tv("Chưa có bản ghi nào khớp. Kiểm tra quyền và bật theo dõi ở Tổng quan.", 14f, muted))
        val trashed = store.trashedRecords()
        if (trashed.isNotEmpty()) {
            val tc = card()
            tc.addView(tv("🗑 Thùng rác (${trashed.size})", 15f, navy, true))
            for (tr in trashed.take(20)) {
                tc.addView(tv("${tr.contact.ifEmpty { tr.number }} · ${tr.app} · xoá ${Fmt.dateTime(tr.deletedAt)}", 13f, muted))
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(btn("Khôi phục") {
                    tr.deletedAt = 0; store.updateRecord(tr)
                    Audit.log(store, "Khôi phục bản ghi", "${tr.app} ${tr.contact}")
                    render()
                })
                row.addView(btn("Xoá hẳn", danger = true) {
                    val purge = {
                        if (tr.filePath.isNotEmpty()) File(tr.filePath).delete()
                        if (tr.mp3Path.isNotEmpty()) File(tr.mp3Path).delete()
                        store.deleteRecord(tr.id)
                        Audit.log(store, "Xoá hẳn bản ghi", "${tr.app} ${tr.contact} ${tr.number}")
                        render()
                    }
                    if (store.hasAdminPin() && !adminUnlocked) requireAdmin("xoá hẳn bản ghi") { purge() }
                    else purge()
                })
                tc.addView(row)
            }
            content.addView(tc)
        }
        for (r in list.take(200)) {
            val c = card()
            val icon = when (r.kind) { "video" -> "🎥"; "log" -> "📋"; else -> "🎙" }
            val who = r.contact.ifEmpty { r.number }.ifEmpty { "Không rõ liên hệ" }
            c.addView(tv("$icon ${if (r.important) "⭐ " else ""}$who · ${r.app}", 16f, navy, true))
            c.addView(tv("${Fmt.dateTime(r.startedAt)} · ${r.direction} · ${Fmt.duration(r.durationSec)} · ${r.employeeName}", 13f, muted))
            val state = when (r.uploadState) {
                "uploaded" -> "☁️ Đã tải Drive"; "uploading" -> "⏳ Đang tải Drive"
                "pending" -> "🕐 Chờ tải Drive"; "error" -> "⚠️ Lỗi tải Drive"
                else -> if (r.kind == "log") "Chỉ nhật ký" else ""
            }
            c.addView(tv("Cảm xúc: ${Crm.sentimentOf(r)}${Crm.matchCustomer(store, r)?.let { " · 🤝 ${it.name} (${it.status})" } ?: ""}", 13f, muted))
            c.addView(tv("$state${if (r.fileSize > 0) " · ${Fmt.size(r.fileSize)}" else ""}${if (r.localDeleted) " · đã xoá bản trên máy" else ""}${if (r.tag.isNotEmpty()) " · 🏷 ${r.tag}" else ""}", 13f, muted))
            if (r.summary.isNotEmpty()) c.addView(tv(r.summary.take(160), 13f, ink))
            c.setOnClickListener { recordDetail(r.id) }
            content.addView(c)
        }
    }

    private fun recordDetail(id: String) {
        val r = store.records().firstOrNull { it.id == id } ?: return
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(10), dp(20), dp(10))
        }
        val who = r.contact.ifEmpty { r.number }.ifEmpty { "Không rõ liên hệ" }
        layout.addView(tv("$who · ${r.app}", 18f, navy, true))
        val mp3Info = if (r.mp3Path.isNotEmpty() && File(r.mp3Path).exists())
            Mp3Convert.probeMp3(File(r.mp3Path))?.let { "MP3 thật · ${it.first} kbps · ${it.second / 1000.0} kHz" }
                ?: "File .mp3 (chưa đọc được header)"
            else ""
        layout.addView(tv("${Fmt.dateTime(r.startedAt)} · ${r.direction} · ${Fmt.duration(r.durationSec)}\nNhân viên: ${r.employeeName}\nLoại: ${r.kind} · ${Fmt.size(r.fileSize)}${if (mp3Info.isNotEmpty()) "\n$mp3Info" else ""}${if (r.audioInfo.isNotEmpty()) "\n${r.audioInfo}" else ""}\nDrive: ${r.uploadState}${if (r.uploadError.isNotEmpty()) " (${r.uploadError})" else ""}", 14f, muted))
        val contact = input("Tên khách hàng", r.contact)
        val number = input("Số điện thoại/tài khoản", r.number)
        val tag = input("Thẻ khách hàng (VD: khách VIP, bảo hành)", r.tag)
        val note = input("Ghi chú", r.note, multi = true)
        layout.addView(contact); layout.addView(number); layout.addView(tag); layout.addView(note)
        if (r.transcript.isNotEmpty() || r.summary.isNotEmpty() || r.aiReview.isNotEmpty()) {
            layout.addView(tv("🤖 Tóm tắt AI", 15f, navy, true))
            layout.addView(tv(r.summary.ifEmpty { "(chưa có)" }, 14f))
            layout.addView(tv("Văn bản cuộc gọi", 15f, navy, true))
            layout.addView(tv(r.transcript.take(4000), 14f))
            if (r.aiScore >= 0 || r.aiReview.isNotEmpty()) {
                layout.addView(tv("🏆 Điểm AI chấm cuộc gọi: ${if (r.aiScore >= 0) "${r.aiScore}/10" else "chưa có"}", 15f, navy, true))
                layout.addView(tv(r.aiReview.take(3000), 14f))
            }
        }
        val scroll = ScrollView(this).apply { addView(layout) }
        val dialog = AlertDialog.Builder(this).setView(scroll)
            .setPositiveButton("Lưu") { _, _ ->
                r.contact = contact.text.toString().trim()
                r.number = number.text.toString().trim()
                r.tag = tag.text.toString().trim()
                r.note = note.text.toString().trim()
                store.updateRecord(r); toast("Đã lưu"); render()
            }
            .setNegativeButton("Đóng", null).create()

        val actions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (r.filePath.isNotEmpty() && !r.localDeleted) {
            actions.addView(btn("▶ Nghe/xem lại", primary = true) { playRecord(r) })
            actions.addView(btn("🤖 Chuyển văn bản & tóm tắt AI") {
                toast("Đang xử lý AI, chờ một chút…")
                io.execute {
                    try {
                        val res = Ai.analyzeCall(store, r)
                        r.transcript = res.transcript; r.summary = res.summary
                        r.aiScore = res.score; r.aiReview = res.review
                        store.updateRecord(r)
                        runOnUiThread { toast("Đã có văn bản + tóm tắt"); dialog.dismiss(); render() }
                    } catch (e: Exception) {
                        runOnUiThread { toast("AI lỗi: ${e.message}") }
                    }
                }
            })
            actions.addView(btn("☁️ Tải Drive ngay") {
                toast("Đang tải lên Drive…")
                io.execute {
                    try {
                        Drive.ensureMp3(this, store, r)
                        r.driveFileId = Drive.upload(store, r)
                        r.uploadState = "uploaded"; r.uploadedAt = System.currentTimeMillis(); r.uploadError = ""
                        store.updateRecord(r)
                        runOnUiThread { toast("Đã tải lên Drive"); dialog.dismiss(); render() }
                    } catch (e: Exception) {
                        r.uploadState = "error"; r.uploadError = e.message ?: ""
                        store.updateRecord(r)
                        runOnUiThread { toast("Tải Drive lỗi: ${e.message}") }
                    }
                }
            })
            actions.addView(btn("Chia sẻ file MP3") { shareRecordFile(r) })
            if (!r.filePath.endsWith(".mp3", true) || r.kind == "video") {
                actions.addView(btn("🔁 Chuyển sang MP3") {
                    toast("Đang chuyển sang MP3…")
                    io.execute {
                        val src = File(r.filePath)
                        val out = File(src.parentFile, src.nameWithoutExtension + ".mp3")
                        val br = store.mp3Bitrate()
                        val ok = Mp3Convert.convertToMp3(this, src, out, br)
                        runOnUiThread {
                            if (ok) {
                                if (r.kind == "video") { r.mp3Path = out.absolutePath }
                                else {
                                    r.filePath = out.absolutePath; r.mp3Path = out.absolutePath
                                    r.fileSize = out.length()
                                    if (r.uploadState == "uploaded") r.uploadState = "pending"
                                }
                                r.bitrateKbps = br
                                store.updateRecord(r)
                                toast("Đã chuyển sang MP3: ${out.name}")
                                dialog.dismiss(); render()
                            } else toast("Chuyển MP3 lỗi, file cũ có thể đã hỏng/im lặng")
                        }
                    }
                })
            }
        }
        actions.addView(btn("🎙 Đọc ghi chú bằng giọng nói") {
            store.setStr("dictateRecordId", r.id)
            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "vi-VN")
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Đọc ghi chú cho cuộc gọi này")
            }
            expectReturn = true
            try { @Suppress("DEPRECATION") startActivityForResult(i, 30) }
            catch (_: Exception) { toast("Máy chưa có nhận dạng giọng nói") }
        })
        actions.addView(btn(if (r.important) "Bỏ đánh dấu quan trọng" else "⭐ Đánh dấu quan trọng") {
            r.important = !r.important; store.updateRecord(r); dialog.dismiss(); render()
        })
        actions.addView(btn("🗑 Xoá bản ghi", danger = true) {
            val doDelete = {
                r.deletedAt = System.currentTimeMillis()
                store.updateRecord(r)
                Audit.log(store, "Xoá bản ghi vào thùng rác", "${r.app} ${r.contact} ${r.number}")
                dialog.dismiss(); toast("Đã đưa vào thùng rác (khôi phục được trong mục Bản ghi)"); render()
            }
            confirm("Xoá bản ghi?", "Bản ghi vào thùng rác 30 ngày, khôi phục được. Xoá hẳn cần PIN quản trị nếu đã đặt.", "Xoá") {
                if (store.hasAdminPin() && !adminUnlocked) requireAdmin("xoá bản ghi") { doDelete() }
                else doDelete()
            }
        })
        layout.addView(actions)
        dialog.show()
    }

    private fun playRecord(r: CallRecord) {
        val file = File(r.filePath)
        if (!file.exists()) { toast("File không còn trên máy"); return }
        if (r.kind == "video") {
            val vv = VideoView(this).apply { setVideoPath(file.absolutePath) }
            val d = AlertDialog.Builder(this).setTitle("Xem lại video").setView(vv)
                .setPositiveButton("Đóng") { _, _ -> vv.stopPlayback() }.show()
            vv.setOnPreparedListener { it.start() }
            d.setOnDismissListener { vv.stopPlayback() }
        } else {
            try {
                player?.release()
                player = MediaPlayer().apply {
                    setDataSource(file.absolutePath); prepare(); start()
                }
                AlertDialog.Builder(this).setTitle("Đang nghe lại")
                    .setMessage("${r.contact.ifEmpty { r.number }} · ${Fmt.duration(r.durationSec)}")
                    .setPositiveButton("⏹ Dừng") { _, _ -> try { player?.stop() } catch (_: Exception) {} }
                    .setOnDismissListener {
                        try { player?.stop() } catch (_: Exception) {}
                        player?.release(); player = null
                    }
                    .show()
            } catch (e: Exception) { toast("Không phát được: ${e.message}") }
        }
    }

    private fun shareRecordFile(r: CallRecord) {
        val file = File(r.filePath)
        if (!file.exists()) { toast("File không còn trên máy"); return }
        io.execute {
            try {
                val uri = saveFileToDownloads(Fmt.driveFileName(r),
                    if (r.kind == "video") "video/mp4" else "audio/mpeg", file)
                runOnUiThread {
                    val i = Intent(Intent.ACTION_SEND).apply {
                        type = if (r.kind == "video") "video/mp4" else "audio/mpeg"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    expectReturn = true
                    startActivity(Intent.createChooser(i, "Chia sẻ bản ghi"))
                }
            } catch (e: Exception) {
                runOnUiThread { toast("Chia sẻ lỗi: ${e.message}") }
            }
        }
    }

    /** Ghi file lớn vào Downloads theo dòng chảy, không nạp cả file vào RAM. */
    private fun saveFileToDownloads(name: String, mime: String, file: File): Uri {
        val uri = newDownloadUri(name, mime)
        contentResolver.openOutputStream(uri)?.use { out ->
            file.inputStream().use { it.copyTo(out, 64 * 1024) }
        } ?: throw IllegalStateException("Không ghi được vào Downloads")
        return uri
    }
    private fun newDownloadUri(name: String, mime: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/QuangDevCallManager")
        }
        return contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Không tạo được file trong Downloads")
    }
    private fun saveToDownloads(name: String, mime: String, bytes: ByteArray): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/QuangDevCallManager")
        }
        val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Không tạo được file trong Downloads")
        contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
        return uri
    }

    // ---------- Nhân viên ----------
    private fun employeesTab(content: LinearLayout) {
        content.addView(btn("➕ Thêm nhân viên", primary = true) { employeeDialog(null) })
        val employees = store.employees()
        if (employees.isEmpty())
            content.addView(tv("Chưa có nhân viên. Thêm nhân viên rồi gán máy này cho đúng người.", 14f, muted))
        for (e in employees) {
            val c = card()
            val isDevice = store.deviceEmployeeId == e.id
            c.addView(tv("${if (isDevice) "📱 " else ""}${e.name}", 17f, navy, true))
            c.addView(tv("Mã: ${e.code} · Phòng ban: ${e.department} · SĐT: ${e.phone}", 14f, muted))
            val count = store.records().count { it.employeeId == e.id }
            c.addView(tv("$count cuộc gọi đã ghi", 13f, muted))
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            if (!isDevice) row.addView(btn("Gán máy này", primary = true) {
                store.deviceEmployeeId = e.id; toast("Máy này của ${e.name}"); render()
            })
            row.addView(btn("Sửa") { employeeDialog(e) })
            row.addView(btn("Xoá", danger = true) {
                confirm("Xoá nhân viên ${e.name}?", "Bản ghi cũ vẫn giữ tên nhân viên.", "Xoá") {
                    store.saveEmployees(store.employees().filter { it.id != e.id })
                    if (store.deviceEmployeeId == e.id) store.deviceEmployeeId = ""
                    render()
                }
            })
            c.addView(row)
            content.addView(c)
        }
    }

    private fun employeeDialog(existing: Employee?) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(10), dp(20), 0)
        }
        val code = input("Mã nhân viên (VD: NV01)", existing?.code ?: "")
        val name = input("Họ tên nhân viên", existing?.name ?: "")
        val dept = input("Phòng ban", existing?.department ?: "")
        val phone = input("Số điện thoại", existing?.phone ?: "")
        layout.addView(code); layout.addView(name); layout.addView(dept); layout.addView(phone)
        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Thêm nhân viên" else "Sửa nhân viên")
            .setView(layout)
            .setPositiveButton("Lưu") { _, _ ->
                if (name.text.toString().isBlank()) { toast("Nhập họ tên nhân viên"); return@setPositiveButton }
                val list = store.employees()
                if (existing == null) {
                    val e = Employee(UUID.randomUUID().toString(), code.text.toString().trim(),
                        name.text.toString().trim(), dept.text.toString().trim(), phone.text.toString().trim())
                    list.add(e)
                    if (store.deviceEmployeeId.isEmpty()) store.deviceEmployeeId = e.id
                } else {
                    val e = list.first { it.id == existing.id }
                    e.code = code.text.toString().trim(); e.name = name.text.toString().trim()
                    e.department = dept.text.toString().trim(); e.phone = phone.text.toString().trim()
                }
                store.saveEmployees(list); toast("Đã lưu nhân viên"); render()
            }.setNegativeButton("Huỷ", null).show()
    }

    // ---------- Máy chủ tập trung & sao lưu ----------
    private fun serverCard(): View {
        val c = card()
        c.addView(tv("🖥 Máy chủ quản lý tập trung", 17f, navy, true))
        c.addView(tv(if (ServerSync.isConnected(store))
            "Đã kết nối máy chủ · nhân viên: ${store.getStr("serverEmployeeName")} · " +
                "báo hoạt động gần nhất: ${store.getStr("serverLastHeartbeat").toLongOrNull()?.let { Fmt.dateTime(it) } ?: "chưa"}"
            else "Chưa kết nối. Chạy QuangDev Call Server trên laptop/VPS, tạo mã kết nối cho máy này trên web quản trị rồi nhập vào đây.",
            14f, muted))
        val url = input("Địa chỉ máy chủ (http://192.168.1.10:8765 hoặc https://…)",
            store.getStr("serverUrl"))
        val pair = input("Mã kết nối từng máy (XXXX-XXXX-XXXX)")
        c.addView(url); c.addView(pair)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(btn("Kiểm tra máy chủ") {
            store.setStr("serverUrl", url.text.toString().trim())
            io.execute {
                val msg = try { ServerSync.health(store) } catch (e: Exception) { "Lỗi: ${e.message}" }
                runOnUiThread { toast(msg) }
            }
        })
        row.addView(btn("Kết nối bằng mã", primary = true) {
            store.setStr("serverUrl", url.text.toString().trim())
            val code = pair.text.toString().trim()
            if (code.isEmpty()) { toast("Nhập mã kết nối do quản trị cấp"); return@btn }
            io.execute {
                val msg = try { ServerSync.enroll(this, store, code) }
                    catch (e: Exception) { "Kết nối lỗi: ${e.message}" }
                runOnUiThread { toast(msg); render() }
            }
        })
        c.addView(row)
        val pendingServer = store.activeRecords().count {
            it.serverUploadedAt == 0L && it.kind != "log" && it.filePath.isNotEmpty()
        }
        c.addView(tv("Bản ghi MP3 chưa lên máy chủ: $pendingServer", 14f, muted))
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(btn("⬆ Tải MP3 lên máy chủ", primary = true) {
            io.execute {
                val msg = try {
                    ServerSync.heartbeat(this, store)
                    val (ok, fail) = ServerSync.uploadPending(this, store)
                    "Máy chủ: tải $ok bản ghi, lỗi $fail"
                } catch (e: Exception) { "Máy chủ lỗi: ${e.message}" }
                runOnUiThread { toast(msg); render() }
            }
        })
        row2.addView(btn("Ngắt kết nối", danger = true) {
            confirm("Ngắt kết nối máy chủ?", "Token máy này bị xoá khỏi app; quản trị nên thu hồi máy trên web.", "Ngắt") {
                store.remove("serverTokenEnc"); store.remove("serverDeviceId")
                Audit.log(store, "Ngắt kết nối máy chủ")
                render()
            }
        })
        c.addView(row2)
        c.addView(switchRow("Mã hoá bản ghi trước khi tải máy chủ",
            "AES-GCM bằng khoá riêng của đội; máy chủ không nghe trực tiếp được",
            store.getBool("encryptBeforeUpload", false)) { v ->
            if (v && Crypto.decrypt(store.getStr("recordEncKeyEnc")).isEmpty()) {
                toast("Hãy tạo khoá mã hoá trước")
                render()
            } else store.setBool("encryptBeforeUpload", v)
        })
        c.addView(btn("🔑 Tạo khoá mã hoá bản ghi") {
            confirm("Tạo khoá mã hoá mới?",
                "Khoá hiện một lần để quản trị lưu giữ. Mất khoá là không giải mã được bản ghi đã tải. " +
                    "Mọi máy trong đội phải dùng cùng một khoá.", "Tạo khoá") {
                val key = ServerSync.generateEncryptionKey(store)
                AlertDialog.Builder(this).setTitle("Khoá mã hoá (lưu giữ cẩn thận)")
                    .setMessage(key)
                    .setPositiveButton("Đã lưu", null).show()
            }
        })
        c.addView(btn("💾 Sao lưu toàn bộ bản ghi MP3 (zip)") {
            io.execute {
                try {
                    val uri = newDownloadUri(
                        "sao-luu-call-manager-${Fmt.stamp(System.currentTimeMillis())}.zip",
                        "application/zip")
                    val outStream = contentResolver.openOutputStream(uri)
                        ?: throw IllegalStateException("Không ghi được vào Downloads")
                    java.util.zip.ZipOutputStream(outStream).use { zip ->
                        for (r in store.activeRecords()) {
                            val f = when {
                                r.mp3Path.isNotEmpty() && File(r.mp3Path).exists() -> File(r.mp3Path)
                                r.filePath.endsWith(".mp3", true) && File(r.filePath).exists() -> File(r.filePath)
                                else -> null
                            } ?: continue
                            zip.putNextEntry(java.util.zip.ZipEntry(
                                "${Fmt.safeName(r.employeeName)}/${Fmt.month(r.startedAt)}/${f.name}"))
                            f.inputStream().use { it.copyTo(zip) }
                            zip.closeEntry()
                        }
                        zip.putNextEntry(java.util.zip.ZipEntry("bao-cao.csv"))
                        zip.write(Report.csv(store.activeRecords()).toByteArray(Charsets.UTF_8))
                        zip.closeEntry()
                    }
                    runOnUiThread {
                        toast("Đã lưu zip sao lưu vào Downloads, chia sẻ sang thư mục mạng/Drive được")
                        val i = Intent(Intent.ACTION_SEND).apply {
                            type = "application/zip"; putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        expectReturn = true
                        startActivity(Intent.createChooser(i, "Sao lưu sang thư mục mạng/Drive"))
                    }
                } catch (e: Exception) {
                    runOnUiThread { toast("Sao lưu lỗi: ${e.message}") }
                }
            }
        })
        return c
    }

    // ---------- PIN quản trị / chống tắt ghi âm ----------
    private fun requireAdmin(action: String, onOk: () -> Unit) {
        if (!store.hasAdminPin() || adminUnlocked) { onOk(); return }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(10), dp(20), 0)
        }
        val pin = input("PIN quản trị", password = true)
        layout.addView(pin)
        AlertDialog.Builder(this).setTitle("🔒 Cần PIN quản trị")
            .setMessage("Thao tác \"$action\" bị khoá bởi PIN quản trị.")
            .setView(layout)
            .setPositiveButton("Mở khoá") { _, _ ->
                if (store.checkAdminPin(pin.text.toString().trim())) {
                    adminUnlocked = true
                    Audit.log(store, "Mở khoá quản trị", action)
                    onOk()
                } else {
                    Audit.log(store, "Nhập sai PIN quản trị", action)
                    toast("Sai PIN quản trị")
                }
            }.setNegativeButton("Huỷ", null).show()
    }

    private fun adminAlertsCard(): View {
        val c = card()
        c.addView(tv("🛡 Quản trị, cảnh báo & chống tắt ghi âm", 17f, navy, true))
        c.addView(tv(if (store.hasAdminPin())
            "Đã đặt PIN quản trị: tắt ghi âm/xoá bản ghi/đổi cài đặt nhạy cảm phải nhập PIN."
            else "Chưa đặt PIN quản trị. Đặt PIN riêng (khác PIN mở app) để nhân viên không tắt ghi âm/xoá bản ghi được.",
            14f, muted))
        val arow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        arow.addView(btn(if (store.hasAdminPin()) "Đổi PIN quản trị" else "Đặt PIN quản trị", primary = true) {
            val layout = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(10), dp(20), 0)
            }
            val p1 = input("PIN quản trị mới 4–8 số", password = true)
            val p2 = input("Nhập lại PIN quản trị", password = true)
            layout.addView(p1); layout.addView(p2)
            AlertDialog.Builder(this).setTitle("PIN quản trị").setView(layout)
                .setPositiveButton("Lưu") { _, _ ->
                    val p = p1.text.toString().trim()
                    when {
                        p.length !in 4..8 || !p.all { it.isDigit() } -> toast("PIN phải là 4–8 chữ số")
                        p != p2.text.toString().trim() -> toast("Hai lần nhập chưa khớp")
                        store.hasAdminPin() && !adminUnlocked ->
                            requireAdmin("đổi PIN quản trị") {
                                store.setAdminPin(p); Audit.log(store, "Đổi PIN quản trị"); toast("Đã đổi PIN quản trị")
                            }
                        else -> {
                            store.setAdminPin(p); adminUnlocked = true
                            Audit.log(store, "Đặt PIN quản trị"); toast("Đã đặt PIN quản trị"); render()
                        }
                    }
                }.setNegativeButton("Huỷ", null).show()
        })
        arow.addView(btn("📋 Nhật ký thao tác") {
            val entries = Audit.entries(store).take(100)
            val text = if (entries.isEmpty()) "Chưa có thao tác nào được ghi."
                else entries.joinToString("\n") { "${Fmt.dateTime(it.first)} · ${it.second} ${it.third}" }
            AlertDialog.Builder(this).setTitle("Nhật ký thao tác")
                .setMessage(text.take(12000))
                .setPositiveButton("Đóng", null).show()
        })
        c.addView(arow)

        c.addView(switchRow("Cảnh báo quản trị tự động",
            "Lâu không gọi, gọi nhỡ chưa gọi lại, sắp hết dung lượng, chưa tải Drive",
            store.getBool("alertsEnabled", false)) { store.setBool("alertsEnabled", it) })
        val idleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        idleRow.addView(tv("Cảnh báo nếu không gọi quá (giờ): ", 14f))
        val idleInput = input("4", store.getInt("alertIdleHours", 4).toString(), numeric = true)
        idleInput.layoutParams = LinearLayout.LayoutParams(dp(80), ViewGroup.LayoutParams.WRAP_CONTENT)
        idleRow.addView(idleInput)
        idleRow.addView(btn("Lưu") {
            store.setInt("alertIdleHours", idleInput.text.toString().toIntOrNull() ?: 4)
            toast("Đã lưu ngưỡng cảnh báo")
        })
        c.addView(idleRow)
        val tgToken = input("Telegram bot token (từ @BotFather)")
        val tgChat = input("Telegram chat ID nhận cảnh báo", store.getStr("telegramChatId"))
        c.addView(tgToken); c.addView(tgChat)
        c.addView(tv(if (Crypto.decrypt(store.getStr("telegramTokenEnc")).isNotEmpty())
            "Đã có bot token (lưu mã hoá)" else "Chưa có bot token", 13f, muted))
        val smtpUser = input("Email gửi cảnh báo (Gmail)", store.getStr("smtpUser"))
        val smtpPass = input("Mật khẩu ứng dụng Gmail (app password)")
        val alertTo = input("Email nhận cảnh báo", store.getStr("alertEmailTo"))
        c.addView(smtpUser); c.addView(smtpPass); c.addView(alertTo)
        val brow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        brow.addView(btn("Lưu cảnh báo", primary = true) {
            if (tgToken.text.toString().trim().isNotEmpty())
                store.setStr("telegramTokenEnc", Crypto.encrypt(tgToken.text.toString().trim()))
            store.setStr("telegramChatId", tgChat.text.toString().trim())
            store.setStr("smtpUser", smtpUser.text.toString().trim())
            if (smtpPass.text.toString().trim().isNotEmpty())
                store.setStr("smtpPassEnc", Crypto.encrypt(smtpPass.text.toString().trim()))
            store.setStr("alertEmailTo", alertTo.text.toString().trim())
            Audit.log(store, "Cập nhật cấu hình cảnh báo")
            toast("Đã lưu cấu hình cảnh báo (token/mật khẩu mã hoá)"); render()
        })
        brow.addView(btn("Gửi cảnh báo thử") {
            toast("Đang kiểm tra và gửi cảnh báo…")
            io.execute {
                val msg = try { Alerts.runCheck(this, force = true) }
                    catch (e: Exception) { "Cảnh báo lỗi: ${e.message}" }
                runOnUiThread { toast(msg) }
            }
        })
        c.addView(brow)

        c.addView(tv("🚫 Từ/cụm từ cấm khi gọi khách (AI kiểm tra)", 15f, navy, true))
        val forbidden = input("Cách nhau dấu phẩy",
            store.getStr("forbiddenWords",
                "cam kết 100%, đảm bảo chắc chắn, rẻ nhất thị trường, không cần hợp đồng"), multi = true)
        c.addView(forbidden)
        c.addView(btn("Lưu danh sách từ cấm") {
            store.setStr("forbiddenWords", forbidden.text.toString().trim())
            toast("Đã lưu danh sách từ cấm")
        })
        return c
    }

    // ---------- CRM khách hàng ----------
    private fun crmTab(content: LinearLayout) {
        val customers = Crm.customers(store)
        val tasks = Crm.tasks(store)
        val due = tasks.filter { !it.done && it.dueAt <= System.currentTimeMillis() + 86400000 }
        val head = card()
        head.addView(tv("🤝 CRM khách hàng", 17f, navy, true))
        head.addView(tv("${customers.size} khách · ${tasks.count { !it.done }} việc chưa xong · ${due.size} việc đến hạn trong 24 giờ", 14f, muted))
        val hrow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        hrow.addView(btn("➕ Thêm khách", primary = true) { customerDialog(null) })
        hrow.addView(btn("Đồng bộ danh bạ máy") {
            if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
                toast("Hãy cấp quyền Danh bạ trong Cấp quyền cơ bản"); return@btn
            }
            io.execute {
                try {
                    val (added, updated) = Crm.importContacts(this, store)
                    runOnUiThread { toast("Danh bạ: thêm $added khách, cập nhật $updated"); render() }
                } catch (e: Exception) {
                    runOnUiThread { toast("Đồng bộ danh bạ lỗi: ${e.message}") }
                }
            }
        })
        head.addView(hrow)
        content.addView(head)

        if (due.isNotEmpty()) {
            val tc = card()
            tc.addView(tv("⏰ Việc cần làm / hẹn gọi lại", 16f, navy, true))
            for (t in due.take(20)) {
                val overdue = t.dueAt < System.currentTimeMillis()
                tc.addView(tv("${if (overdue) "🔴 Quá hạn" else "🟡"} ${t.title} · ${t.customerName} · ${Fmt.dateTime(t.dueAt)}", 14f, ink))
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(btn("✅ Xong") {
                    val all = Crm.tasks(store)
                    all.firstOrNull { it.id == t.id }?.done = true
                    Crm.saveTasks(store, all); render()
                })
                row.addView(btn("📞 Gọi ngay") {
                    val cust = Crm.customers(store).firstOrNull { it.id == t.customerId }
                    val phone = cust?.phones?.firstOrNull()
                    if (phone.isNullOrEmpty()) toast("Khách chưa có số điện thoại")
                    else {
                        expectReturn = true
                        startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone")))
                    }
                })
                tc.addView(row)
            }
            content.addView(tc)
        }

        for (cust in customers.sortedBy { it.name.lowercase() }.take(200)) {
            val c = card()
            val calls = store.records().count { Crm.matchCustomer(store, it)?.id == cust.id }
            c.addView(tv("🤝 ${cust.name} · ${cust.status}", 16f, navy, true))
            c.addView(tv("SĐT: ${cust.phones.joinToString(", ").ifEmpty { "—" }}" +
                (if (cust.zalo.isNotEmpty()) "\nZalo: ${cust.zalo}" else "") +
                (if (cust.messenger.isNotEmpty()) "\nMessenger: ${cust.messenger}" else "") +
                (if (cust.telegram.isNotEmpty()) "\nTelegram: ${cust.telegram}" else "") +
                "\n$calls cuộc gọi đã gắn · phụ trách: ${cust.ownerEmployee.ifEmpty { "—" }}" +
                (if (cust.tags.isNotEmpty()) " · 🏷 ${cust.tags}" else "") +
                (if (cust.nextCallAt > 0) "\nHẹn gọi lại: ${Fmt.dateTime(cust.nextCallAt)}" else ""),
                13f, muted))
            if (cust.note.isNotEmpty()) c.addView(tv(cust.note.take(160), 13f, ink))
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(btn("Sửa / trạng thái") { customerDialog(cust) })
            row.addView(btn("⏰ Hẹn gọi lại") { scheduleCallDialog(cust) })
            row.addView(btn("📞 Gọi") {
                val phone = cust.phones.firstOrNull()
                if (phone.isNullOrEmpty()) toast("Khách chưa có số điện thoại")
                else {
                    expectReturn = true
                    startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone")))
                }
            })
            c.addView(row)
            content.addView(c)
        }

        val sc = card()
        sc.addView(tv("📜 Kịch bản cuộc gọi & checklist", 16f, navy, true))
        for (script in Crm.scripts(store)) {
            sc.addView(tv(script.name, 15f, ink, true))
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(btn("Xem / dùng checklist") { scriptDialog(script) })
            row.addView(btn("Sửa") { scriptEditDialog(script) })
            sc.addView(row)
        }
        sc.addView(btn("➕ Thêm kịch bản", primary = true) { scriptEditDialog(null) })
        content.addView(sc)
    }

    private fun customerDialog(existing: Customer?) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(10), dp(20), 0)
        }
        val name = input("Tên khách hàng", existing?.name ?: "")
        val phones = input("Số điện thoại (nhiều số cách nhau dấu phẩy)",
            existing?.phones?.joinToString(", ") ?: "")
        val zalo = input("Zalo (tên/số)", existing?.zalo ?: "")
        val messenger = input("Messenger", existing?.messenger ?: "")
        val telegram = input("Telegram", existing?.telegram ?: "")
        val tags = input("Thẻ (VD: VIP, bảo hành)", existing?.tags ?: "")
        val note = input("Ghi chú nhu cầu khách", existing?.note ?: "", multi = true)
        var status = existing?.status ?: "Mới"
        val statusBtn = btn("Trạng thái: $status") {
            choose("Trạng thái khách", Customer.STATUSES) { status = it; toast("Trạng thái: $it") }
        }
        listOf(name, phones, zalo, messenger, telegram, tags, note).forEach { layout.addView(it) }
        layout.addView(statusBtn)
        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Thêm khách hàng" else "Sửa khách hàng")
            .setView(ScrollView(this).apply { addView(layout) })
            .setPositiveButton("Lưu") { _, _ ->
                if (name.text.toString().isBlank()) { toast("Nhập tên khách"); return@setPositiveButton }
                val list = Crm.customers(store)
                val cust = existing?.let { e -> list.first { it.id == e.id } }
                    ?: Customer().also { list.add(it) }
                cust.name = name.text.toString().trim()
                cust.phones = phones.text.toString().split(",").map { it.trim() }
                    .filter { it.isNotEmpty() }.toMutableList()
                cust.zalo = zalo.text.toString().trim()
                cust.messenger = messenger.text.toString().trim()
                cust.telegram = telegram.text.toString().trim()
                cust.tags = tags.text.toString().trim()
                cust.note = note.text.toString().trim()
                cust.status = status
                if (cust.ownerEmployee.isEmpty())
                    cust.ownerEmployee = store.deviceEmployee()?.name ?: ""
                Crm.saveCustomers(store, list)
                toast("Đã lưu khách hàng"); render()
            }
            .setNegativeButton("Huỷ", null)
            .apply {
                if (existing != null) setNeutralButton("Xoá khách") { _, _ ->
                    Crm.saveCustomers(store, Crm.customers(store).filter { it.id != existing.id })
                    toast("Đã xoá khách"); render()
                }
            }
            .show()
    }

    private fun scheduleCallDialog(cust: Customer) {
        val options = listOf("Sau 1 giờ" to 3600000L, "Tối nay 19:00" to -1L,
            "Ngày mai 09:00" to -2L, "Sau 3 ngày" to 3L * 86400000, "Sau 1 tuần" to 7L * 86400000)
        choose("Hẹn gọi lại ${cust.name}", options.map { it.first }) { label ->
            val offset = options.first { it.first == label }.second
            val cal = java.util.Calendar.getInstance()
            val dueAt = when (offset) {
                -1L -> { cal.set(java.util.Calendar.HOUR_OF_DAY, 19); cal.set(java.util.Calendar.MINUTE, 0)
                    if (cal.timeInMillis <= System.currentTimeMillis()) cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
                    cal.timeInMillis }
                -2L -> { cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
                    cal.set(java.util.Calendar.HOUR_OF_DAY, 9); cal.set(java.util.Calendar.MINUTE, 0)
                    cal.timeInMillis }
                else -> System.currentTimeMillis() + offset
            }
            val task = CrmTask(customerId = cust.id, customerName = cust.name,
                title = "Gọi lại khách ${cust.name}", dueAt = dueAt,
                employeeName = store.deviceEmployee()?.name ?: "")
            val all = Crm.tasks(store); all.add(task); Crm.saveTasks(store, all)
            val customers = Crm.customers(store)
            customers.firstOrNull { it.id == cust.id }?.apply {
                nextCallAt = dueAt; if (status != "Đã chốt") status = "Hẹn gọi lại"
            }
            Crm.saveCustomers(store, customers)
            Crm.scheduleReminder(this, task)
            toast("Đã hẹn gọi lại ${Fmt.dateTime(dueAt)}, app sẽ nhắc")
            render()
        }
    }

    private fun scriptDialog(script: CallScript) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(10), dp(20), dp(10))
        }
        layout.addView(tv(script.body, 15f, ink))
        layout.addView(tv("Checklist (tick khi đã làm):", 15f, navy, true))
        val checks = mutableListOf<android.widget.CheckBox>()
        for (item in script.checklist) {
            val cb = android.widget.CheckBox(this).apply { text = item; textSize = 15f }
            checks.add(cb); layout.addView(cb)
        }
        AlertDialog.Builder(this).setTitle("📜 ${script.name}")
            .setView(ScrollView(this).apply { addView(layout) })
            .setPositiveButton("Lưu vào ghi chú bản ghi mới nhất") { _, _ ->
                val done = script.checklist.filterIndexed { i, _ -> checks[i].isChecked }
                val latest = store.records().firstOrNull()
                if (latest == null) toast("Chưa có bản ghi nào")
                else {
                    latest.note = (latest.note + "\n[Kịch bản ${script.name}] Đã làm: " +
                        done.joinToString("; ")).trim()
                    store.updateRecord(latest)
                    toast("Đã lưu checklist vào bản ghi mới nhất")
                }
            }
            .setNegativeButton("Đóng", null).show()
    }

    private fun scriptEditDialog(existing: CallScript?) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(10), dp(20), 0)
        }
        val name = input("Tên kịch bản", existing?.name ?: "")
        val body = input("Nội dung kịch bản", existing?.body ?: "", multi = true)
        val checklist = input("Checklist, mỗi dòng một mục",
            existing?.checklist?.joinToString("\n") ?: "", multi = true)
        layout.addView(name); layout.addView(body); layout.addView(checklist)
        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Thêm kịch bản" else "Sửa kịch bản")
            .setView(ScrollView(this).apply { addView(layout) })
            .setPositiveButton("Lưu") { _, _ ->
                if (name.text.toString().isBlank()) { toast("Nhập tên kịch bản"); return@setPositiveButton }
                val list = Crm.scripts(store)
                val script = existing?.let { e -> list.first { it.id == e.id } }
                    ?: CallScript().also { list.add(it) }
                script.name = name.text.toString().trim()
                script.body = body.text.toString().trim()
                script.checklist = checklist.text.toString().lines()
                    .map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
                Crm.saveScripts(store, list)
                toast("Đã lưu kịch bản"); render()
            }
            .setNegativeButton("Huỷ", null).show()
    }

    // ---------- Báo cáo ----------
    private fun reportTab(content: LinearLayout) {
        val periods = listOf("today" to "Hôm nay", "week" to "7 ngày", "month" to "30 ngày", "all" to "Tất cả")
        val prow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((key, label) in periods)
            prow.addView(btn(label, primary = period == key) { period = key; render() })
        content.addView(prow)

        val records = Report.filterPeriod(store.records(), period)
        val totalSec = records.sumOf { it.durationSec }
        val summary = card()
        summary.addView(tv("${records.size} cuộc gọi · tổng ${Fmt.duration(totalSec)}", 18f, navy, true))
        summary.addView(tv("Trung bình ${if (records.isEmpty()) "0:00" else Fmt.duration(totalSec / records.size)} / cuộc · ghi âm/video: ${records.count { it.kind != "log" }} · chỉ nhật ký: ${records.count { it.kind == "log" }}", 14f, muted))
        val erow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        erow.addView(btn("Xuất Excel", primary = true) { exportReport(records, xlsx = true) })
        erow.addView(btn("Xuất CSV") { exportReport(records, xlsx = false) })
        summary.addView(erow)
        content.addView(summary)

        val kpiCard = card()
        kpiCard.addView(tv("🏆 KPI & xếp hạng nhân viên", 16f, navy, true))
        val kpis = Kpi.byEmployee(records)
        if (kpis.isEmpty()) kpiCard.addView(tv("Chưa có dữ liệu", 14f, muted))
        kpis.forEachIndexed { i, k ->
            kpiCard.addView(tv("${i + 1}. ${k.name} · ${k.calls} cuộc · ${Fmt.duration(k.seconds)} · " +
                "trung bình ${Fmt.duration(k.avgSec)} · nghe máy ${k.answerRate}% · nhỡ ${k.missed} · điểm ${k.score}",
                14f, if (i == 0) navy else ink, i == 0))
        }
        val krow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        krow.addView(btn("Xuất KPI Excel/CSV", primary = true) {
            io.execute {
                try {
                    val uri = saveToDownloads(
                        "kpi-nhan-vien-${Fmt.stamp(System.currentTimeMillis())}.csv",
                        "text/csv", Kpi.kpiCsv(records).toByteArray(Charsets.UTF_8))
                    runOnUiThread {
                        toast("Đã lưu KPI vào Downloads/QuangDevCallManager")
                        val i = Intent(Intent.ACTION_SEND).apply {
                            type = "text/csv"; putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        expectReturn = true
                        startActivity(Intent.createChooser(i, "Chia sẻ KPI"))
                    }
                } catch (e: Exception) { runOnUiThread { toast("Xuất KPI lỗi: ${e.message}") } }
            }
        })
        krow.addView(btn("Xuất báo cáo PDF") { exportPdfReport(records) })
        kpiCard.addView(krow)
        content.addView(kpiCard)
        content.addView(barChartCard("⏰ Giờ vàng gọi khách (số cuộc theo giờ)", Kpi.goldenHours(records)))
        content.addView(barChartCard("14 ngày gần nhất (số cuộc gọi)", Report.byDay(store.records())))
        content.addView(barChartCard("Theo nhân viên", Report.byEmployee(records)))
        content.addView(barChartCard("Theo ứng dụng", Report.byApp(records)))
    }


    private fun exportPdfReport(records: List<CallRecord>) {
        io.execute {
            try {
                val doc = android.graphics.pdf.PdfDocument()
                val paint = android.graphics.Paint().apply { textSize = 13f; color = ink }
                val titlePaint = android.graphics.Paint().apply {
                    textSize = 19f; color = navy; typeface = Typeface.DEFAULT_BOLD
                }
                val lines = mutableListOf<String>()
                lines.add("Tong: ${records.size} cuoc goi - ${Fmt.duration(records.sumOf { it.durationSec })}")
                lines.add("")
                lines.add("KPI nhan vien:")
                for (k in Kpi.byEmployee(records))
                    lines.add("- ${k.name}: ${k.calls} cuoc, ${Fmt.duration(k.seconds)}, nghe ${k.answerRate}%, diem ${k.score}")
                lines.add("")
                lines.add("Gio vang:")
                for (r in Kpi.goldenHours(records).take(8))
                    lines.add("- ${r.label}: ${r.calls} cuoc, ${Fmt.duration(r.seconds)}")
                lines.add("")
                lines.add("Chi tiet cuoc goi gan nhat:")
                for (r in records.take(60))
                    lines.add("- ${Fmt.dateTime(r.startedAt)} ${r.employeeName} ${r.app} " +
                        "${r.contact.ifEmpty { r.number }} ${Fmt.duration(r.durationSec)}")
                var pageNo = 1
                var y = 60f
                var page = doc.startPage(
                    android.graphics.pdf.PdfDocument.PageInfo.Builder(595, 842, pageNo).create())
                page.canvas.drawText("Bao cao QuangDev Call Manager", 40f, 40f, titlePaint)
                for (line in lines) {
                    if (y > 800f) {
                        doc.finishPage(page); pageNo++; y = 50f
                        page = doc.startPage(
                            android.graphics.pdf.PdfDocument.PageInfo.Builder(595, 842, pageNo).create())
                    }
                    page.canvas.drawText(line.take(95), 40f, y, paint)
                    y += 19f
                }
                doc.finishPage(page)
                val bos = java.io.ByteArrayOutputStream()
                doc.writeTo(bos); doc.close()
                val uri = saveToDownloads(
                    "bao-cao-cuoc-goi-${Fmt.stamp(System.currentTimeMillis())}.pdf",
                    "application/pdf", bos.toByteArray())
                runOnUiThread {
                    toast("Đã lưu PDF vào Downloads/QuangDevCallManager")
                    val i = Intent(Intent.ACTION_SEND).apply {
                        type = "application/pdf"; putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    expectReturn = true
                    startActivity(Intent.createChooser(i, "Chia sẻ báo cáo PDF"))
                }
            } catch (e: Exception) {
                runOnUiThread { toast("Xuất PDF lỗi: ${e.message}") }
            }
        }
    }

    private fun barChartCard(title: String, rows: List<Report.Row>): View {
        val c = card()
        c.addView(tv(title, 16f, navy, true))
        if (rows.isEmpty() || rows.all { it.calls == 0 }) {
            c.addView(tv("Chưa có dữ liệu", 14f, muted)); return c
        }
        val max = rows.maxOf { it.calls }.coerceAtLeast(1)
        for (row in rows) {
            val line = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(3), 0, dp(3))
            }
            line.addView(tv(row.label, 13f).apply {
                layoutParams = LinearLayout.LayoutParams(dp(110), ViewGroup.LayoutParams.WRAP_CONTENT)
            })
            val barWrap = LinearLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(16), 1f)
                background = GradientDrawable().apply {
                    cornerRadius = dp(4).toFloat(); setColor(Color.rgb(226, 233, 244))
                }
            }
            barWrap.addView(View(this).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(4).toFloat(); setColor(navy2)
                }
                layoutParams = LinearLayout.LayoutParams(
                    (resources.displayMetrics.widthPixels * 0.45 * row.calls / max).toInt().coerceAtLeast(dp(4)),
                    ViewGroup.LayoutParams.MATCH_PARENT)
            })
            line.addView(barWrap)
            line.addView(tv(" ${row.calls} · ${Fmt.duration(row.seconds)}", 13f, muted))
            c.addView(line)
        }
        return c
    }

    private fun exportReport(records: List<CallRecord>, xlsx: Boolean) {
        io.execute {
            try {
                val name = "bao-cao-cuoc-goi-${Fmt.stamp(System.currentTimeMillis())}.${if (xlsx) "xlsx" else "csv"}"
                val bytes = if (xlsx) Report.xlsx(records)
                    else Report.csv(records).toByteArray(Charsets.UTF_8)
                val uri = saveToDownloads(name,
                    if (xlsx) "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" else "text/csv",
                    bytes)
                runOnUiThread {
                    toast("Đã lưu $name vào Downloads/QuangDevCallManager")
                    val i = Intent(Intent.ACTION_SEND).apply {
                        type = if (xlsx) "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" else "text/csv"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    expectReturn = true
                    startActivity(Intent.createChooser(i, "Chia sẻ báo cáo"))
                }
            } catch (e: Exception) {
                runOnUiThread { toast("Xuất báo cáo lỗi: ${e.message}") }
            }
        }
    }

    // ---------- Drive & AI ----------
    private fun driveTab(content: LinearLayout) {
        val drive = card()
        drive.addView(tv("☁️ Google Drive", 17f, navy, true))
        drive.addView(tv(if (store.getBool("driveConnected", false))
            "Đã kết nối. Thư mục: QuangDev Call Manager/<nhân viên>/<tháng>/"
            else "Chưa kết nối. Tạo OAuth Client ID loại Android theo hướng dẫn mục 8 rồi dán vào đây.", 14f, muted))
        drive.addView(tv("Package: $packageName\nSHA-1 bản cài này: ${signingSha1()}", 12f, muted))
        val clientId = input("OAuth Client ID (...apps.googleusercontent.com)", store.getStr("driveClientId"))
        drive.addView(clientId)
        val drow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        drow.addView(btn("Lưu Client ID") {
            store.setStr("driveClientId", clientId.text.toString().trim()); toast("Đã lưu Client ID")
        })
        drow.addView(btn("Đăng nhập Google", primary = true) {
            store.setStr("driveClientId", clientId.text.toString().trim())
            val i = Drive.authIntent(store)
            if (i == null) toast("Dán OAuth Client ID trước đã")
            else { expectReturn = true; startActivity(i) }
        })
        drive.addView(drow)
        drive.addView(switchRow("Tải cả video MP4 lên Drive",
            "Tắt (mặc định): chỉ tải MP3 tiếng, MP4 hình giữ trên điện thoại theo thời gian lưu",
            store.getBool("uploadVideoMp4", false)) { store.setBool("uploadVideoMp4", it) })
        drive.addView(switchRow("Tự tải lên khi có Wi-Fi", "Tải nền khi có mạng không giới hạn",
            store.getBool("autoUploadWifi", true)) { v ->
            store.setBool("autoUploadWifi", v); if (v) DriveUploadJob.schedule(this)
        })
        val retRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        retRow.addView(tv("Giữ bản trên máy sau khi tải (ngày, 0 = giữ mãi): ", 14f))
        val retInput = input("30", store.getInt("retentionDays", 30).toString(), numeric = true)
        retInput.layoutParams = LinearLayout.LayoutParams(dp(80), ViewGroup.LayoutParams.WRAP_CONTENT)
        retRow.addView(retInput)
        retRow.addView(btn("Lưu") {
            store.setInt("retentionDays", retInput.text.toString().toIntOrNull() ?: 30)
            val n = store.cleanupRetention()
            toast("Đã lưu; đã dọn $n file cũ quá hạn"); render()
        })
        drive.addView(retRow)
        val pending = store.records().count { it.uploadState in listOf("pending", "error") }
        drive.addView(tv("Đang chờ tải: $pending bản ghi · Wi-Fi hiện tại: ${if (Drive.isWifi(this)) "có" else "không"}", 14f, muted))
        val urow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        urow.addView(btn("Tải ngay tất cả", primary = true) {
            toast("Đang tải lên Drive…")
            io.execute {
                val (ok, fail) = try { Drive.uploadPending(this) } catch (e: Exception) { 0 to 1 }
                runOnUiThread { toast("Tải xong: $ok thành công, $fail lỗi"); render() }
            }
        })
        if (store.getBool("driveConnected", false))
            urow.addView(btn("Ngắt kết nối Drive", danger = true) {
                confirm("Ngắt kết nối Drive?", "Bản ghi chờ tải sẽ giữ trên máy.", "Ngắt") {
                    Drive.disconnect(store); render()
                }
            })
        drive.addView(urow)
        content.addView(drive)

        val ai = card()
        ai.addView(tv("🤖 AI chuyển văn bản & tóm tắt", 17f, navy, true))
        val mode = store.getStr("aiMode", "gemini")
        ai.addView(tv("Cách dùng AI hiện tại: ${if (mode == "proxy") "Máy chủ AI trung gian QuangDev" else "Key Gemini riêng"}", 14f, muted))
        val mrow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        mrow.addView(btn("Key Gemini riêng", primary = mode == "gemini") {
            store.setStr("aiMode", "gemini"); render()
        })
        mrow.addView(btn("Máy chủ AI QuangDev", primary = mode == "proxy") {
            store.setStr("aiMode", "proxy"); render()
        })
        ai.addView(mrow)
        if (mode == "gemini") {
            val hasKey = Crypto.decrypt(store.getStr("geminiKeyEnc")).isNotEmpty()
            ai.addView(tv(if (hasKey) "Đã có key (lưu mã hoá, không hiện lại)" else "Chưa có key. Tạo tại aistudio.google.com/apikey rồi dán vào đây, không gửi key qua chat.", 13f, muted))
            val key = input("Gemini API key")
            ai.addView(key)
            ai.addView(btn("Lưu key mã hoá", primary = true) {
                val k = key.text.toString().trim()
                if (k.isEmpty()) toast("Dán key trước đã")
                else { store.setStr("geminiKeyEnc", Crypto.encrypt(k)); toast("Đã lưu key mã hoá"); render() }
            })
        } else {
            val url = input("Địa chỉ máy chủ AI (https://…)", store.getStr("proxyUrl"))
            val code = input("Mã lớp/mã truy cập do quản trị cấp")
            ai.addView(url); ai.addView(code)
            ai.addView(tv(if (Crypto.decrypt(store.getStr("proxyCodeEnc")).isNotEmpty())
                "Đã có mã truy cập (lưu mã hoá)" else "Chưa có mã truy cập", 13f, muted))
            ai.addView(btn("Lưu máy chủ AI", primary = true) {
                store.setStr("proxyUrl", url.text.toString().trim())
                val c = code.text.toString().trim()
                if (c.isNotEmpty()) store.setStr("proxyCodeEnc", Crypto.encrypt(c))
                toast("Đã lưu cấu hình máy chủ AI"); render()
            })
        }
        val model = input("Model Gemini", store.getStr("geminiModel", "gemini-3.8-flash"))
        ai.addView(model)
        ai.addView(btn("Lưu model") {
            store.setStr("geminiModel", model.text.toString().trim().ifEmpty { "gemini-3.8-flash" })
            toast("Đã lưu model")
        })
        content.addView(ai)
        content.addView(serverCard())
        content.addView(adminAlertsCard())
    }

    private fun signingSha1(): String = try {
        val info = if (Build.VERSION.SDK_INT >= 28)
            packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        else @Suppress("DEPRECATION") packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
        val cert = if (Build.VERSION.SDK_INT >= 28)
            info.signingInfo.apkContentsSigners[0].toByteArray()
        else @Suppress("DEPRECATION") info.signatures[0].toByteArray()
        MessageDigest.getInstance("SHA-1").digest(cert)
            .joinToString(":") { "%02X".format(it) }
    } catch (_: Exception) { "(không đọc được)" }

    // ---------- Hướng dẫn ----------
    private fun guideTab(content: LinearLayout) {
        content.addView(tv("📖 Hướng dẫn sử dụng", 18f, navy, true))
        val search = input("🔎 Tìm trong hướng dẫn (gõ không dấu cũng được)")
        content.addView(search)
        val results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(results)
        fun show(query: String) {
            results.removeAllViews()
            val q = Fmt.noAccent(query.trim())
            for (section in Guide.sections) {
                if (q.isNotEmpty() && !Fmt.noAccent(section.title + " " + section.body).contains(q)) continue
                val c = card()
                c.addView(tv(section.title, 16f, navy, true))
                c.addView(tv(section.body, 14f))
                results.addView(c)
            }
            if (results.childCount == 0)
                results.addView(tv("Không tìm thấy mục nào khớp.", 14f, muted))
        }
        search.setOnEditorActionListener { _, _, _ -> show(search.text.toString()); true }
        content.addView(btn("Tìm", primary = true) { show(search.text.toString()) })
        show("")
    }
}
