package com.quangdev.callmanager

import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import de.sciss.jump3r.lowlevel.LameEncoder
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Động cơ ghi âm v0.2: AudioRecord (PCM 16-bit mono) -> mã hoá MP3 thật bằng
 * jump3r/LAME nhúng trong app. Thay cho MediaRecorder AAC/.m4a của v0.1 vốn
 * trên realme cho file không nghe được (nguồn VOICE_COMMUNICATION bị máy trả
 * về im lặng khi ứng dụng gọi đang giữ micro).
 *
 * - Tự chọn nguồn: VOICE_COMMUNICATION -> MIC -> VOICE_RECOGNITION, ưu tiên
 *   nguồn đã kiểm tra micro tốt trên chính máy này (lưu trong cài đặt).
 * - Tần số 44.1k -> 16k -> 48k tuỳ máy; mono; bitrate 64/128 kbps.
 * - Khử vọng/giảm ồn/tăng âm tự động của máy khi hỗ trợ + tăng âm mềm.
 * - Đo mức tín hiệu thật (RMS/đỉnh) để hiện VU meter và cảnh báo im lặng.
 */
object AudioSources {
    val AUTO = "auto"
    val options = listOf(
        "auto" to "Tự động (khuyên dùng)",
        "voice_communication" to "VOICE_COMMUNICATION (cuộc gọi)",
        "mic" to "MIC (micro thường)",
        "voice_recognition" to "VOICE_RECOGNITION (nhận dạng giọng nói)"
    )
    fun label(key: String) = options.firstOrNull { it.first == key }?.second ?: key
    fun constant(key: String): Int = when (key) {
        "mic" -> MediaRecorder.AudioSource.MIC
        "voice_recognition" -> MediaRecorder.AudioSource.VOICE_RECOGNITION
        else -> MediaRecorder.AudioSource.VOICE_COMMUNICATION
    }
    /** Thứ tự thử nguồn: nguồn người dùng chọn / nguồn tốt đã biết trước, rồi các nguồn còn lại. */
    fun order(pref: String, bestKnown: String): List<String> {
        val all = listOf("voice_communication", "mic", "voice_recognition")
        val first = when {
            pref != AUTO && pref in all -> pref
            bestKnown in all -> bestKnown
            else -> "voice_communication"
        }
        return listOf(first) + all.filter { it != first }
    }
}

data class AudioStats(
    var sourceUsed: String = "",
    var sampleRate: Int = 0,
    var bitrateKbps: Int = 0,
    var framesWritten: Long = 0,
    var samplesRead: Long = 0,
    var peak: Int = 0,          // đỉnh tuyệt đối 0..32767 (trước tăng âm)
    var rmsDb: Double = -90.0,  // RMS toàn bản ghi, dBFS
    var silentRatio: Double = 0.0,
    var bluetoothRoute: Boolean = false
) {
    val isSilent: Boolean get() = peak < 120 || rmsDb < -55.0
    fun describe(): String =
        "Nguồn ${AudioSources.label(sourceUsed)} · ${sampleRate / 1000.0} kHz · MP3 $bitrateKbps kbps · " +
            "đỉnh ${"%.0f".format(20 * log10(max(peak, 1) / 32767.0))} dB · RMS ${"%.0f".format(rmsDb)} dB"
}

class Mp3Recorder(
    private val ctx: Context,
    private val store: Store,
    private val outFile: File,
    /** Gọi khoảng 4 lần/giây với mức 0..1 và RMS dB của đoạn vừa ghi. */
    private val onLevel: ((Float, Double, Boolean) -> Unit)? = null
) {
    @Volatile private var running = false
    private var thread: Thread? = null
    val stats = AudioStats()
    @Volatile var error: String = ""
        private set

    fun start(): Boolean {
        val bitrate = store.mp3Bitrate()
        val prefSource = store.getStr("audioSource", AudioSources.AUTO)
        val best = store.getStr("bestAudioSource")
        val sampleRates = listOf(16000, 44100, 48000, 22050)
        var record: AudioRecord? = null
        var usedSource = ""
        var usedRate = 0
        outer@ for (srcKey in AudioSources.order(prefSource, best)) {
            for (rate in sampleRates) {
                val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT)
                if (minBuf <= 0) continue
                val ar = try {
                    @Suppress("MissingPermission")
                    AudioRecord(AudioSources.constant(srcKey), rate, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, max(minBuf * 2, rate / 2))
                } catch (e: Throwable) { null }
                if (ar != null && ar.state == AudioRecord.STATE_INITIALIZED) {
                    record = ar; usedSource = srcKey; usedRate = rate; break@outer
                }
                try { ar?.release() } catch (_: Throwable) {}
            }
        }
        val ar = record ?: run {
            error = "Máy không mở được micro với mọi nguồn âm thanh. Kiểm tra quyền Micro."
            return false
        }
        stats.sourceUsed = usedSource
        stats.sampleRate = usedRate
        stats.bitrateKbps = bitrate
        stats.bluetoothRoute = isBluetoothRoute(ctx)
        attachEffects(ar)
        running = true
        thread = Thread({ captureLoop(ar, usedRate, bitrate) }, "mp3-recorder").apply {
            isDaemon = true; start()
        }
        return true
    }

    private val effects = mutableListOf<android.media.audiofx.AudioEffect>()
    private fun attachEffects(ar: AudioRecord) {
        try {
            if (AcousticEchoCanceler.isAvailable())
                AcousticEchoCanceler.create(ar.audioSessionId)?.also { it.enabled = true; effects.add(it) }
        } catch (_: Throwable) {}
        try {
            if (NoiseSuppressor.isAvailable())
                NoiseSuppressor.create(ar.audioSessionId)?.also { it.enabled = true; effects.add(it) }
        } catch (_: Throwable) {}
        try {
            if (AutomaticGainControl.isAvailable())
                AutomaticGainControl.create(ar.audioSessionId)?.also { it.enabled = true; effects.add(it) }
        } catch (_: Throwable) {}
    }
    private fun releaseEffects() {
        effects.forEach { try { it.release() } catch (_: Throwable) {} }
        effects.clear()
    }

    private fun captureLoop(ar: AudioRecord, rate: Int, bitrate: Int) {
        var encoder: LameEncoder? = null
        var out: FileOutputStream? = null
        var sumSquares = 0.0
        var silentSamples = 0L
        var gain = 1.0
        var silentSinceMs = System.currentTimeMillis()
        var warnedSilent = false
        try {
            encoder = LameEncoder(rate, 1, bitrate)
            out = FileOutputStream(outFile)
            ar.startRecording()
            if (ar.recordingState != AudioRecord.RECORDSTATE_RECORDING)
                throw IllegalStateException("Micro không vào trạng thái ghi")
            val pcm = ShortArray(rate / 10) // 100 ms mỗi vòng
            val mp3Buf = ByteArray(65536)
            var lastLevelMs = 0L
            while (running) {
                val n = ar.read(pcm, 0, pcm.size)
                if (n <= 0) {
                    if (n == AudioRecord.ERROR_INVALID_OPERATION || n == AudioRecord.ERROR_BAD_VALUE) {
                        error = "Đọc micro lỗi ($n)"; break
                    }
                    Thread.sleep(20); continue
                }
                // Đo tín hiệu gốc + tăng âm mềm hướng đỉnh ~-9 dB, giới hạn x8, chống vỡ tiếng.
                var blockPeak = 0
                var blockSum = 0.0
                for (i in 0 until n) {
                    val v = abs(pcm[i].toInt())
                    if (v > blockPeak) blockPeak = v
                    blockSum += pcm[i].toDouble() * pcm[i]
                }
                if (blockPeak > stats.peak) stats.peak = blockPeak
                sumSquares += blockSum
                stats.samplesRead += n
                val blockRms = sqrt(blockSum / n)
                if (blockRms < 40) silentSamples += n
                val targetGain = if (blockPeak > 200)
                    min(6.0, 9000.0 / blockPeak) else gain
                gain += (targetGain - gain) * 0.08
                if (gain > 1.05 || gain < 0.95) {
                    for (i in 0 until n) {
                        val v = (pcm[i] * gain).toInt()
                        pcm[i] = v.coerceIn(-32767, 32767).toShort()
                    }
                }
                val written = encoder.encodeBuffer(pcm, 0, n, mp3Buf)
                if (written > 0) { out.write(mp3Buf, 0, written); stats.framesWritten += written }
                val now = System.currentTimeMillis()
                if (blockRms >= 60) { silentSinceMs = now; warnedSilent = false }
                val silentLong = now - silentSinceMs > 5000
                if (now - lastLevelMs >= 250) {
                    lastLevelMs = now
                    val level = min(1f, (blockPeak / 32767f) * 1.6f)
                    val db = if (blockRms > 0) 20 * log10(blockRms / 32767.0) else -90.0
                    try { onLevel?.invoke(level, db, silentLong) } catch (_: Throwable) {}
                    if (silentLong && !warnedSilent) warnedSilent = true
                }
            }
            val tail = encoder.encodeFinish(mp3Buf)
            if (tail > 0) { out.write(mp3Buf, 0, tail); stats.framesWritten += tail }
        } catch (e: Throwable) {
            error = e.message ?: e.javaClass.simpleName
            try { CrashLog.write(ctx, "Ghi âm MP3", e) } catch (_: Throwable) {}
        } finally {
            try { ar.stop() } catch (_: Throwable) {}
            releaseEffects()
            try { ar.release() } catch (_: Throwable) {}
            try { encoder?.close() } catch (_: Throwable) {}
            try { out?.flush(); out?.close() } catch (_: Throwable) {}
            if (stats.samplesRead > 0) {
                stats.rmsDb = 20 * log10(sqrt(sumSquares / stats.samplesRead) / 32767.0)
                stats.silentRatio = silentSamples.toDouble() / stats.samplesRead
            }
        }
    }

    /** Dừng ghi, chờ mã hoá xong. Trả true nếu file MP3 có dữ liệu thật. */
    fun stop(): Boolean {
        running = false
        try { thread?.join(5000) } catch (_: Throwable) {}
        return outFile.exists() && outFile.length() > 1000 && stats.framesWritten > 0
    }

    companion object {
        fun isBluetoothRoute(ctx: Context): Boolean {
            return try {
                val am = ctx.getSystemService(AudioManager::class.java)
                if (Build.VERSION.SDK_INT >= 31) {
                    am.availableCommunicationDevices.any {
                        it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                            it.type == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET
                    }
                } else {
                    @Suppress("DEPRECATION") am.isBluetoothScoOn || am.isBluetoothA2dpOn
                }
            } catch (_: Throwable) { false }
        }

        /** Kiểm tra nhanh một nguồn: ghi ~0,8 giây, trả RMS dB (cao hơn = nghe rõ hơn), -999 nếu lỗi. */
        fun probeSource(ctx: Context, sourceKey: String, rate: Int = 16000): Double {
            var ar: AudioRecord? = null
            return try {
                val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT)
                if (minBuf <= 0) return -999.0
                @Suppress("MissingPermission")
                ar = AudioRecord(AudioSources.constant(sourceKey), rate, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, max(minBuf * 2, rate / 2))
                if (ar.state != AudioRecord.STATE_INITIALIZED) return -999.0
                ar.startRecording()
                val buf = ShortArray(rate / 5)
                var sum = 0.0; var count = 0L
                repeat(4) {
                    val n = ar.read(buf, 0, buf.size)
                    if (n > 0) {
                        for (i in 0 until n) sum += buf[i].toDouble() * buf[i]
                        count += n
                    }
                }
                if (count == 0L) -999.0 else 20 * log10(sqrt(sum / count) / 32767.0)
            } catch (_: Throwable) { -999.0 }
            finally {
                try { ar?.stop() } catch (_: Throwable) {}
                try { ar?.release() } catch (_: Throwable) {}
            }
        }
    }
}

/** Chuyển file âm thanh cũ (m4a/aac/mp4) sang MP3 thật bằng giải mã MediaCodec + LAME. */
object Mp3Convert {
    fun convertToMp3(ctx: Context, input: File, output: File, bitrateKbps: Int): Boolean {
        val extractor = android.media.MediaExtractor()
        var codec: android.media.MediaCodec? = null
        var encoder: LameEncoder? = null
        var out: FileOutputStream? = null
        try {
            extractor.setDataSource(input.absolutePath)
            var track = -1
            var format: android.media.MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                if ((f.getString(android.media.MediaFormat.KEY_MIME) ?: "").startsWith("audio/")) {
                    track = i; format = f; break
                }
            }
            if (track < 0 || format == null) return false
            extractor.selectTrack(track)
            val mime = format.getString(android.media.MediaFormat.KEY_MIME)!!
            val sampleRate = format.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE)
            val channels = format.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT)
            codec = android.media.MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()
            encoder = LameEncoder(sampleRate, 1, bitrateKbps)
            out = FileOutputStream(output)
            val mp3Buf = ByteArray(65536)
            val info = android.media.MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var idleRounds = 0
            while (!outputDone) {
                if (++idleRounds > 3000) throw IllegalStateException("Giải mã âm thanh bị treo")
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10000)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx)!!
                        val size = extractor.readSampleData(buf, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0,
                                android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10000)
                if (outIdx >= 0) {
                    idleRounds = 0
                    val buf = codec.getOutputBuffer(outIdx)!!
                    if (info.size > 0) {
                        buf.position(info.offset); buf.limit(info.offset + info.size)
                        val shorts = ShortArray(info.size / 2)
                        buf.asShortBuffer().get(shorts)
                        val mono = if (channels >= 2) {
                            ShortArray(shorts.size / channels) { i ->
                                var sum = 0
                                for (ch in 0 until channels) sum += shorts[i * channels + ch].toInt()
                                (sum / channels).toShort()
                            }
                        } else shorts
                        var off = 0
                        while (off < mono.size) {
                            val n = min(8192, mono.size - off)
                            val w = encoder.encodeBuffer(mono, off, n, mp3Buf)
                            if (w > 0) out.write(mp3Buf, 0, w)
                            off += n
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if (info.flags and android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0)
                        outputDone = true
                }
            }
            val tail = encoder.encodeFinish(mp3Buf)
            if (tail > 0) out.write(mp3Buf, 0, tail)
            out.flush()
            return output.exists() && output.length() > 1000
        } catch (e: Throwable) {
            try { CrashLog.write(ctx, "Chuyển MP3 ${input.name}", e) } catch (_: Throwable) {}
            try { out?.close() } catch (_: Throwable) {}; out = null
            try { if (output.exists()) output.delete() } catch (_: Throwable) {}
            return false
        } finally {
            try { codec?.stop() } catch (_: Throwable) {}
            try { codec?.release() } catch (_: Throwable) {}
            try { encoder?.close() } catch (_: Throwable) {}
            try { out?.close() } catch (_: Throwable) {}
            try { extractor.release() } catch (_: Throwable) {}
        }
    }

    /** Đọc header MP3 đầu tiên: trả (bitrateKbps, sampleRate) hoặc null nếu không phải MP3. */
    fun probeMp3(file: File): Pair<Int, Int>? {
        return try {
            val head = ByteArray(4096)
            val read = file.inputStream().use { it.read(head) }
            if (read < 4) return null
            var i = 0
            if (read > 10 && head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() &&
                head[2] == '3'.code.toByte()) {
                val size = ((head[6].toInt() and 0x7f) shl 21) or ((head[7].toInt() and 0x7f) shl 14) or
                    ((head[8].toInt() and 0x7f) shl 7) or (head[9].toInt() and 0x7f)
                i = 10 + size
            }
            val bitratesV1 = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
            val bitratesV2 = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)
            val rates = mapOf(3 to intArrayOf(44100, 48000, 32000),
                2 to intArrayOf(22050, 24000, 16000), 0 to intArrayOf(11025, 12000, 8000))
            while (i + 4 <= read) {
                val b0 = head[i].toInt() and 0xff
                val b1 = head[i + 1].toInt() and 0xff
                val b2 = head[i + 2].toInt() and 0xff
                if (b0 == 0xff && (b1 and 0xe0) == 0xe0) {
                    val version = (b1 shr 3) and 0x3
                    val layer = (b1 shr 1) and 0x3
                    val brIdx = (b2 shr 4) and 0xf
                    val srIdx = (b2 shr 2) and 0x3
                    if (version != 1 && layer == 1 && brIdx in 1..14 && srIdx < 3) {
                        val br = if (version == 3) bitratesV1[brIdx] else bitratesV2[brIdx]
                        return br to rates[version]!![srIdx]
                    }
                }
                i++
            }
            null
        } catch (_: Throwable) { null }
    }
}
