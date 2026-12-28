package com.quangdev.callmanager

import android.app.Activity
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import java.io.File

/**
 * Ghi hình cuộc gọi video (hình + tiếng) qua MediaProjection.
 * Chỉ chạy khi người dùng bấm nút ghi và đồng ý hộp thoại Android mỗi phiên.
 */
class ScreenRecordService : Service() {
    private var projection: MediaProjection? = null
    private var recorder: MediaRecorder? = null
    private var display: VirtualDisplay? = null
    private var current: CallRecord? = null
    private var startedMs = 0L
    private var overlay: Button? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopAll(); return START_NOT_STICKY }
        val resultCode = intent?.getIntExtra("resultCode", Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33)
            intent?.getParcelableExtra("data", Intent::class.java) else intent?.getParcelableExtra("data")
        val app = intent?.getStringExtra("app") ?: "Video"
        val contact = intent?.getStringExtra("contact") ?: ""
        if (resultCode != Activity.RESULT_OK || data == null) { stopSelf(); return START_NOT_STICKY }

        RecorderService.ensureChannel(this)
        try {
            startForeground(NOTIF_ID, notification(app),
                if (Build.VERSION.SDK_INT >= 29)
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                else 0)
        } catch (e: Throwable) {
            try { CrashLog.write(this, "startForeground ScreenRecordService", e) } catch (_: Exception) {}
            stopSelf(); return START_NOT_STICKY
        }

        val store = Store(this)
        val emp = store.deviceEmployee()
        val rec = CallRecord(employeeId = emp?.id ?: "", employeeName = emp?.name ?: "Chưa gán nhân viên",
            app = app, contact = contact, direction = "Video", kind = "video")
        val file = File(store.recordingsDir(), Fmt.driveFileName(rec))
        rec.filePath = file.absolutePath

        val mpm = getSystemService(MediaProjectionManager::class.java)
        projection = mpm.getMediaProjection(resultCode, data)
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        // 720p là đủ xem lại cuộc gọi video, nhẹ pin/dung lượng hơn 1080p nhiều.
        val width = metrics.widthPixels.coerceAtMost(720).let { it - it % 2 }
        val height = (metrics.heightPixels * width / metrics.widthPixels).let { it - it % 2 }
        val density = metrics.densityDpi

        val mr = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
        try {
            mr.setAudioSource(MediaRecorder.AudioSource.MIC)
            mr.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setVideoSize(width, height)
            mr.setVideoFrameRate(24)
            mr.setVideoEncodingBitRate(1_800_000)
            mr.setAudioSamplingRate(44100)
            mr.setAudioEncodingBitRate(64_000)
            mr.setOutputFile(file.absolutePath)
            mr.prepare()
        } catch (e: Exception) {
            try { mr.release() } catch (_: Exception) {}
            stopSelf(); return START_NOT_STICKY
        }
        recorder = mr; current = rec; startedMs = System.currentTimeMillis()
        val proj = projection!!
        if (Build.VERSION.SDK_INT >= 34) {
            proj.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { Handler(Looper.getMainLooper()).post { stopAll() } }
            }, Handler(Looper.getMainLooper()))
        }
        display = proj.createVirtualDisplay("QuangDevCallManager", width, height, density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, mr.surface, null, null)
        try { mr.start() } catch (e: Exception) { stopAll(); return START_NOT_STICKY }
        showOverlay()
        return START_STICKY
    }

    private fun showOverlay() {
        if (!android.provider.Settings.canDrawOverlays(this)) return
        try {
            val btn = Button(this).apply {
                text = "⏹ Dừng ghi hình"
                setBackgroundColor(0xFFC62828.toInt()); setTextColor(0xFFFFFFFF.toInt())
                setOnClickListener { stopAll() }
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT)
            params.gravity = Gravity.TOP or Gravity.END; params.x = 16; params.y = 120
            (getSystemService(WINDOW_SERVICE) as WindowManager).addView(btn, params)
            overlay = btn
        } catch (_: Exception) {}
    }

    @Synchronized
    private fun stopAll() {
        overlay?.let { try { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) } catch (_: Exception) {} }
        overlay = null
        val mr = recorder; recorder = null
        var ok = true
        if (mr != null) {
            try { mr.stop() } catch (e: Exception) { ok = false }
            try { mr.release() } catch (_: Exception) {}
        }
        try { display?.release() } catch (_: Exception) {}; display = null
        try { projection?.stop() } catch (_: Exception) {}; projection = null
        val rec = current; current = null
        if (rec != null && startedMs > 0) {
            rec.durationSec = ((System.currentTimeMillis() - startedMs) / 1000).coerceAtLeast(0)
            val f = File(rec.filePath)
            rec.fileSize = if (f.exists()) f.length() else 0
            if (!ok || rec.fileSize < 5000) {
                if (f.exists()) f.delete()
                rec.filePath = ""; rec.fileSize = 0; rec.kind = "log"; rec.uploadState = "none"
                rec.note = "Ghi hình quá ngắn hoặc bị Android dừng; chỉ lưu nhật ký."
            }
            val store2 = Store(this)
            store2.addRecord(rec)
            if (rec.kind == "video" && rec.filePath.isNotEmpty()) {
                // Xuất thêm MP3 tiếng đi kèm từ video MP4 (sau khi đã lưu bản ghi,
                // tránh luồng chuyển đổi cập nhật trước khi bản ghi tồn tại).
                val mp3 = File(File(rec.filePath).parentFile,
                    File(rec.filePath).nameWithoutExtension + ".mp3")
                val bitrate = store2.mp3Bitrate()
                Thread {
                    if (Mp3Convert.convertToMp3(this, File(rec.filePath), mp3, bitrate)) {
                        rec.mp3Path = mp3.absolutePath
                        rec.bitrateKbps = bitrate
                        store2.updateRecord(rec)
                    }
                    if (rec.uploadState == "pending") DriveUploadJob.schedule(this)
                }.start()
            } else if (rec.uploadState == "pending") DriveUploadJob.schedule(this)
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() { if (recorder != null) stopAll(); super.onDestroy() }

    private fun notification(app: String): Notification {
        val stop = PendingIntent.getService(this, 3,
            Intent(this, ScreenRecordService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 4, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, RecorderService.CHANNEL)
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setContentTitle("🔴 Đang ghi hình cuộc gọi video $app")
            .setContentText("Đang ghi cả hình và tiếng · bấm Dừng khi kết thúc")
            .setContentIntent(open).setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "Dừng ghi hình", stop)
            .build()
    }

    companion object {
        const val NOTIF_ID = 1002
        const val ACTION_STOP = "com.quangdev.callmanager.STOP_SCREEN"
        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, ScreenRecordService::class.java).setAction(ACTION_STOP))
        }
    }
}
