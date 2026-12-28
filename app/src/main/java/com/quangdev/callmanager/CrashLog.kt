package com.quangdev.callmanager

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Ghi log lỗi vào thư mục riêng của app để chia sẻ khi app gặp sự cố. */
object CrashLog {
    fun file(ctx: Context): File = File(ctx.filesDir, "crash-log.txt")

    @Volatile private var installed = false
    fun install(ctx: Context) {
        if (installed) return; installed = true
        val appCtx = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try { write(appCtx, "Lỗi không bắt được (${thread.name})", error) } catch (_: Exception) {}
            previous?.uncaughtException(thread, error)
        }
    }

    fun write(ctx: Context, where: String, error: Throwable) {
        val sw = StringWriter(); error.printStackTrace(PrintWriter(sw))
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val text = buildString {
            append("QuangDev Call Manager v0.6\n")
            append("Thời gian: ").append(time).append('\n')
            append("Máy: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
            append(" · Android ").append(Build.VERSION.RELEASE)
            append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
            append("Vị trí: ").append(where).append("\n\n")
            append(sw.toString())
        }
        file(ctx).writeText(text.take(60000))
    }

    fun read(ctx: Context): String =
        try { if (file(ctx).exists()) file(ctx).readText() else "" } catch (_: Exception) { "" }

    fun clear(ctx: Context) { try { file(ctx).delete() } catch (_: Exception) {} }
}
