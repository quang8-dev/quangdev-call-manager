package com.quangdev.callmanager

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ExecutorService

/**
 * Dịch vụ nền: theo dõi cuộc gọi điện thoại thường + lệnh ghi âm từ thông báo ứng dụng VoIP.
 * Ghi âm luôn có thông báo nổi + tiếng bip nhắc, không ghi lén.
 */
class RecorderService : Service() {
    private lateinit var store: Store
    private var recorder: Mp3Recorder? = null
    @Volatile private var levelDb: Double = -90.0
    @Volatile private var silentWarned = false
    private var current: CallRecord? = null
    private var startedMs = 0L
    private val handler = Handler(Looper.getMainLooper())
    private var beepRunnable: Runnable? = null
    private var telephony: TelephonyManager? = null
    private var callback: TelephonyCallback? = null
    @Suppress("DEPRECATION") private var legacyListener: PhoneStateListener? = null
    private var lastNumber = ""
    private var ringing = false
    private var recordingApp = ""
    private var tone: ToneGenerator? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        store = Store(this)
        try { ensureChannel(this) } catch (_: Exception) {}
        try {
            startForeground(NOTIF_ID, idleNotification().build(),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
        } catch (e: Throwable) {
            // Chưa có quyền micro (Android 14/realme UI): dừng êm thay vì crash cả app.
            try { CrashLog.write(this, "startForeground RecorderService", e) } catch (_: Exception) {}
            stopSelf(); return
        }
        registerTelephony()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startRecording(
                intent.getStringExtra("app") ?: "Điện thoại",
                intent.getStringExtra("contact") ?: "",
                intent.getStringExtra("number") ?: "",
                intent.getStringExtra("direction") ?: "Không rõ")
            ACTION_STOP -> {
                // Chỉ dừng khi lệnh đến từ đúng ứng dụng đang ghi (hoặc bấm tay trong app/thông báo).
                val from = intent.getStringExtra("app") ?: ""
                if (from.isEmpty() || from == recordingApp) stopRecording()
            }
            ACTION_SYNC_LOG -> io.execute { syncCallLog(this) }
        }
        return START_STICKY
    }

    private fun registerTelephony() {
        telephony = getSystemService(TelephonyManager::class.java)
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                val cb = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                    override fun onCallStateChanged(state: Int) = onPhoneState(state)
                }
                callback = cb
                telephony?.registerTelephonyCallback(mainExecutor, cb)
            } else {
                @Suppress("DEPRECATION")
                val l = object : PhoneStateListener() {
                    @Deprecated("deprecated")
                    override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                        if (!phoneNumber.isNullOrEmpty()) lastNumber = phoneNumber
                        onPhoneState(state)
                    }
                }
                legacyListener = l
                @Suppress("DEPRECATION")
                telephony?.listen(l, PhoneStateListener.LISTEN_CALL_STATE)
            }
        } catch (e: Throwable) { /* chưa cấp quyền điện thoại */ }
    }

    private fun onPhoneState(state: Int) {
        when (state) {
            TelephonyManager.CALL_STATE_RINGING -> ringing = true
            TelephonyManager.CALL_STATE_OFFHOOK -> {
                if (store.getBool("autoRecordPhone", true)) {
                    startRecording("Điện thoại", "", lastNumber, if (ringing) "Đến" else "Đi")
                }
            }
            TelephonyManager.CALL_STATE_IDLE -> {
                ringing = false
                if (current?.app == "Điện thoại") stopRecording()
                handler.postDelayed({ io.execute { syncCallLog(this) } }, 3000)
            }
        }
    }

    @Synchronized
    fun startRecording(app: String, contact: String, number: String, direction: String) {
        if (recorder != null) return
        val emp = store.deviceEmployee()
        val rec = CallRecord(employeeId = emp?.id ?: "", employeeName = emp?.name ?: "Chưa gán nhân viên",
            app = app, contact = contact, number = number, direction = direction, kind = "audio")
        val file = File(store.recordingsDir(), Fmt.driveFileName(rec))
        silentWarned = false; levelDb = -90.0
        val mr = Mp3Recorder(this, store, file) { _, db, silentLong ->
            levelDb = db
            if (silentLong && !silentWarned) {
                silentWarned = true
                updateNotification(baseNotification(
                    "⚠️ Đang ghi âm $app nhưng chưa nghe thấy tiếng",
                    "Hãy bật LOA NGOÀI và để điện thoại gần người nói. Kiểm tra micro trong app nếu vẫn im lặng."))
            }
        }
        if (!mr.start()) {
            notifyError("Không ghi âm được ($app): ${mr.error}")
            return
        }
        recorder = mr; recordingApp = app; current = rec.apply { filePath = file.absolutePath; mp3Path = file.absolutePath }
        startedMs = System.currentTimeMillis()
        beep()
        scheduleBeep()
        updateNotification(recordingNotification(app, contact.ifEmpty { number }))
    }

    private fun scheduleBeep() {
        val every = store.getInt("beepEverySec", 30)
        if (every <= 0) return
        val r = object : Runnable {
            override fun run() {
                if (recorder != null) { beep(); handler.postDelayed(this, every * 1000L) }
            }
        }
        beepRunnable = r
        handler.postDelayed(r, every * 1000L)
    }

    private fun beep() {
        if (!store.getBool("beepEnabled", true)) return
        try {
            val tg = tone ?: ToneGenerator(AudioManager.STREAM_VOICE_CALL, 60).also { tone = it }
            tg.startTone(ToneGenerator.TONE_PROP_BEEP, 180)
        } catch (_: Exception) {}
    }

    @Synchronized
    fun stopRecording() {
        val mr = recorder ?: return
        val rec = current
        recorder = null; current = null; recordingApp = ""
        beepRunnable?.let { handler.removeCallbacks(it) }
        val ok = mr.stop()
        if (rec != null) {
            rec.durationSec = ((System.currentTimeMillis() - startedMs) / 1000).coerceAtLeast(0)
            val f = File(rec.filePath)
            rec.fileSize = if (f.exists()) f.length() else 0
            rec.bitrateKbps = mr.stats.bitrateKbps
            rec.audioInfo = mr.stats.describe() +
                if (mr.stats.bluetoothRoute) " · tai nghe Bluetooth" else ""
            when {
                !ok || rec.fileSize < 1000 || rec.durationSec < 1 -> {
                    if (f.exists()) f.delete()
                    rec.filePath = ""; rec.mp3Path = ""; rec.fileSize = 0
                    rec.kind = "log"; rec.uploadState = "none"
                    rec.note = "Cuộc gọi quá ngắn hoặc máy không ghi được tiếng" +
                        (if (mr.error.isNotEmpty()) " (${mr.error})" else "") +
                        "; chỉ lưu nhật ký. Hãy kiểm tra micro trong app."
                }
                mr.stats.isSilent -> {
                    rec.note = "⚠️ Bản ghi gần như im lặng (${rec.audioInfo}). " +
                        "Lần sau hãy bật loa ngoài; nếu vẫn im, vào Kiểm tra micro chọn nguồn khác."
                }
            }
            // Nguồn ghi tốt trên máy này thì nhớ lại để lần sau ưu tiên.
            if (ok && !mr.stats.isSilent && mr.stats.sourceUsed.isNotEmpty())
                store.setStr("bestAudioSource", mr.stats.sourceUsed)
            store.addRecord(rec)
            if (rec.uploadState == "pending") DriveUploadJob.schedule(this)
        }
        updateNotification(idleNotification())
    }

    override fun onDestroy() {
        stopRecording()
        beepRunnable?.let { handler.removeCallbacks(it) }
        try { tone?.release() } catch (_: Exception) {}; tone = null
        try {
            if (Build.VERSION.SDK_INT >= 31) callback?.let { telephony?.unregisterTelephonyCallback(it) }
            @Suppress("DEPRECATION")
            legacyListener?.let { telephony?.listen(it, PhoneStateListener.LISTEN_NONE) }
        } catch (_: Exception) {}
        callback = null; legacyListener = null
        super.onDestroy()
    }

    private fun idleNotification(): Notification.Builder = baseNotification(
        "QuangDev Call Manager đang theo dõi cuộc gọi",
        "Ghi âm tự động: ${if (store.getBool("autoRecordPhone", true)) "BẬT" else "TẮT"} · bấm để mở app")

    private fun recordingNotification(app: String, who: String): Notification.Builder {
        val stopIntent = PendingIntent.getService(this, 2,
            Intent(this, RecorderService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return baseNotification("🔴 Đang ghi âm cuộc gọi $app",
            (if (who.isEmpty()) "Đang ghi âm, có tiếng bip nhắc" else "$who · đang ghi âm, có tiếng bip nhắc"))
            .addAction(android.R.drawable.ic_media_pause, "Dừng ghi", stopIntent)
    }

    private fun baseNotification(title: String, text: String): Notification.Builder {
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.sym_call_outgoing)
            .setContentTitle(title).setContentText(text)
            .setContentIntent(open).setOngoing(true)
    }

    private fun updateNotification(b: Notification.Builder) {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, b.build())
    }
    private fun notifyError(msg: String) {
        getSystemService(NotificationManager::class.java).notify(99,
            Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle("QuangDev Call Manager").setContentText(msg)
                .setStyle(Notification.BigTextStyle().bigText(msg)).build())
    }

    companion object {
        private val io: ExecutorService = Executors.newSingleThreadExecutor()
        const val CHANNEL = "callmanager"
        const val NOTIF_ID = 1001
        const val ACTION_START = "com.quangdev.callmanager.START_RECORD"
        const val ACTION_STOP = "com.quangdev.callmanager.STOP_RECORD"
        const val ACTION_SYNC_LOG = "com.quangdev.callmanager.SYNC_LOG"

        fun ensureChannel(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL,
                    "Theo dõi & ghi âm cuộc gọi", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Thông báo đang theo dõi/ghi âm cuộc gọi (luôn hiện, không ghi lén)"
                })
            }
        }
        fun start(ctx: Context) {
            if (ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED) return
            try {
                val i = Intent(ctx, RecorderService::class.java)
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            } catch (_: Throwable) {}
        }
        fun command(ctx: Context, action: String, app: String = "", contact: String = "",
                    number: String = "", direction: String = "") {
            val i = Intent(ctx, RecorderService::class.java).setAction(action)
                .putExtra("app", app).putExtra("contact", contact)
                .putExtra("number", number).putExtra("direction", direction)
            try {
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            } catch (_: Throwable) {}
        }

        /** Đồng bộ nhật ký cuộc gọi hệ thống (chỉ siêu dữ liệu) để báo cáo đủ cả cuộc không ghi được.
         *  Gộp theo lô một lần ghi; bổ sung số/tên/thời lượng cho bản ghi âm cùng thời điểm
         *  (Android 12+ không trả số qua callback trạng thái cuộc gọi). */
        fun syncCallLog(ctx: Context) {
            val store = Store(ctx)
            try {
                val uri = android.provider.CallLog.Calls.CONTENT_URI
                val cols = arrayOf(android.provider.CallLog.Calls.NUMBER,
                    android.provider.CallLog.Calls.CACHED_NAME, android.provider.CallLog.Calls.DATE,
                    android.provider.CallLog.Calls.DURATION, android.provider.CallLog.Calls.TYPE)
                val since = System.currentTimeMillis() - 90L * 86400000
                ctx.contentResolver.query(uri, cols, "${android.provider.CallLog.Calls.DATE} > ?",
                    arrayOf(since.toString()), "${android.provider.CallLog.Calls.DATE} DESC")?.use { c ->
                    val existing = store.records()
                    val known = existing.map { it.startedAt / 1000 to it.number }.toHashSet()
                    val phoneRecs = existing.filter { it.app == "Điện thoại" }
                    val emp = store.deviceEmployee()
                    val toAdd = mutableListOf<CallRecord>()
                    val toUpdate = mutableListOf<CallRecord>()
                    while (c.moveToNext() && toAdd.size < 500) {
                        val number = c.getString(0) ?: ""; val name = c.getString(1) ?: ""
                        val date = c.getLong(2); val dur = c.getLong(3); val type = c.getInt(4)
                        if ((date / 1000 to number) in known) continue
                        val match = phoneRecs.firstOrNull {
                            kotlin.math.abs(it.startedAt - date) < 180000 }
                        if (match != null) {
                            var dirty = false
                            if (match.number.isEmpty() && number.isNotEmpty()) { match.number = number; dirty = true }
                            if (match.contact.isEmpty() && name.isNotEmpty()) { match.contact = name; dirty = true }
                            if (match.durationSec == 0L && dur > 0) { match.durationSec = dur; dirty = true }
                            if (dirty && toUpdate.none { it.id == match.id }) toUpdate.add(match)
                            continue
                        }
                        toAdd.add(CallRecord(
                            employeeId = emp?.id ?: "", employeeName = emp?.name ?: "Chưa gán nhân viên",
                            app = "Điện thoại", contact = name, number = number,
                            direction = when (type) { 1 -> "Đến"; 2 -> "Đi"; 3 -> "Nhỡ"; else -> "Không rõ" },
                            startedAt = date, durationSec = dur, kind = "log", uploadState = "none"))
                    }
                    if (toAdd.isNotEmpty()) store.addRecords(toAdd)
                    if (toUpdate.isNotEmpty()) store.updateRecords(toUpdate)
                }
            } catch (e: Throwable) { /* chưa cấp quyền nhật ký */ }
        }
    }
}

/** Nhận diện cuộc gọi VoIP qua thông báo (Zalo/Messenger/Telegram/Viber/WhatsApp/Tammi). */
class CallNotificationListener : android.service.notification.NotificationListenerService() {
    private var activeKey = ""
    private var activePkg = ""
    private var lastStartMs = 0L
    override fun onNotificationPosted(sbn: android.service.notification.StatusBarNotification) {
        try {
            val app = Apps.nameFor(sbn.packageName) ?: return
            if (app == "Điện thoại") return
            val n = sbn.notification
            val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
            val text = n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
            val blob = Fmt.noAccent("$title $text")
            // Bỏ qua thông báo nhỡ/kết thúc/tin nhắn, chỉ nhận cuộc gọi đang diễn ra/đang đổ chuông.
            val ended = listOf("cuoc goi nho", "missed call", "da ket thuc", "call ended",
                "cuoc goi da bi tu choi", "declined").any { blob.contains(it) }
            if (ended) return
            val isCall = n.category == Notification.CATEGORY_CALL ||
                listOf("cuoc goi", "dang goi", "goi den", "goi video", "calling",
                    "incoming call", "ongoing call", "dang trong cuoc goi").any { blob.contains(it) }
            if (!isCall) return
            val store = Store(this)
            if (!store.getBool("autoRecordVoip", true)) return
            val now = System.currentTimeMillis()
            if (sbn.key == activeKey && now - lastStartMs < 10000) return // chống trùng
            activeKey = sbn.key; activePkg = sbn.packageName; lastStartMs = now
            // Tiêu đề thường là tên người gọi; nếu tiêu đề là tên app thì để trống.
            val contact = if (Fmt.noAccent(title) == Fmt.noAccent(app)) "" else title
            RecorderService.command(this, RecorderService.ACTION_START, app,
                contact = contact,
                direction = if (blob.contains("den") || blob.contains("incoming")) "Đến" else "Đi")
        } catch (_: Throwable) {}
    }
    override fun onNotificationRemoved(sbn: android.service.notification.StatusBarNotification) {
        try {
            // Chỉ dừng khi đúng thông báo cuộc gọi đã bắt đầu ghi bị gỡ,
            // tránh tin nhắn/thông báo khác của cùng app làm dừng ghi giữa chừng.
            if (sbn.key == activeKey && activeKey.isNotEmpty()) {
                val app = Apps.nameFor(activePkg) ?: ""
                activeKey = ""; activePkg = ""
                RecorderService.command(this, RecorderService.ACTION_STOP, app)
            }
        } catch (_: Throwable) {}
    }
}
class BootReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        try {
            val store = Store(ctx)
            if (store.getBool("monitorEnabled", true)) {
                RecorderService.start(ctx)
                // Android 14+ có thể chặn dịch vụ micro khởi động từ nền sau khi khởi động máy:
                // nhắc mở app một lần để bật theo dõi, tránh tưởng đang ghi mà thực ra không.
                try {
                    RecorderService.ensureChannel(ctx)
                    val open = PendingIntent.getActivity(ctx, 7,
                        Intent(ctx, MainActivity::class.java),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                    ctx.getSystemService(NotificationManager::class.java).notify(1003,
                        Notification.Builder(ctx, RecorderService.CHANNEL)
                            .setSmallIcon(android.R.drawable.sym_call_outgoing)
                            .setContentTitle("QuangDev Call Manager")
                            .setContentText("Bấm mở app một lần sau khi khởi động máy để bật theo dõi/ghi âm cuộc gọi")
                            .setContentIntent(open).setAutoCancel(true).build())
                } catch (_: Throwable) {}
            }
            try { DriveUploadJob.schedule(ctx) } catch (_: Throwable) {}
            try { store.cleanupRetention() } catch (_: Throwable) {}
        } catch (_: Throwable) {}
    }
}
