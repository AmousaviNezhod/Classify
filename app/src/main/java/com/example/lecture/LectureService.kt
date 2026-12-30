package com.example.lecture

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.webkit.MimeTypeMap
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

internal data class CaptureState(
    val title: String = "", val recording: Boolean = false, val seconds: Long = 0,
    val preview: String = "", val message: String = "", val id: String? = null,
    val stopping: Boolean = false
) {
    val busy get() = title.isNotEmpty()
}

class LectureService : Service() {
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val stop = AtomicBoolean()

    override fun onBind(intent: Intent?) = null
    override fun onDestroy() {
        stop.set(true)
        worker.cancel()
        if (state.value.busy) state.value = CaptureState(message = "پردازش جلسه متوقف شد.")
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent, flags: Int, startId: Int): Int {
        if (intent.action == STOP) {
            stop.set(true)
            state.update { it.copy(stopping = true) }
            if (!state.value.busy) stopSelf()
            return START_NOT_STICKY
        }
        if (state.value.busy) return START_NOT_STICKY
        val title = intent.getStringExtra("title").orEmpty().trim().ifBlank {
            "جلسهٔ " + com.example.domain.calendar.PersianCalendarHelper.formatShortDate(System.currentTimeMillis())
        }
        val uri = intent.data
        val recording = uri == null
        stop.set(false)
        state.value = CaptureState(title, recording, message = "آماده‌سازی مدل فارسی…")
        try {
            foreground(recording, title)
        } catch (_: Exception) {
            state.value = CaptureState(message = "شروع نشد. مجوز و وضعیت میکروفون را بررسی کن.")
            stopSelf()
            return START_NOT_STICKY
        }
        worker.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    val wake = getSystemService(PowerManager::class.java)
                        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Classify:Lecture")
                    wake.acquire(6 * 3600000L)
                    try { process(title, uri) } finally { if (wake.isHeld) wake.release() }
                }
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                android.util.Log.e("ClassifyLecture", "Transcription failed", e)
                CaptureState(message = "پردازش متوقف شد. فایل، فضای ذخیره‌سازی و مجوزها را بررسی کن.")
            } finally {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            state.value = result
        }
        return START_NOT_STICKY
    }

    private fun foreground(recording: Boolean, title: String) {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "ضبط و تبدیل کلاس", NotificationManager.IMPORTANCE_LOW))
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 71, Intent(this, MainActivity::class.java)
            .setAction(OPEN).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP), flags)
        val end = PendingIntent.getService(this, 72, Intent(this, LectureService::class.java).setAction(STOP), flags)
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_lecture).setContentTitle(title)
            .setContentText(if (recording) "در حال ضبط و تبدیل گفتار روی گوشی" else "در حال تبدیل فایل به متن")
            .setContentIntent(open).setOngoing(true).setUsesChronometer(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "توقف", end).build()
        if (Build.VERSION.SDK_INT >= 29) {
            val type = when {
                recording && Build.VERSION.SDK_INT >= 30 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                !recording && Build.VERSION.SDK_INT >= 35 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
                else -> ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            }
            startForeground(781, notification, type)
        } else startForeground(781, notification)
    }

    private suspend fun process(title: String, uri: Uri?): CaptureState {
        val ext = if (uri == null) "wav" else
            MimeTypeMap.getSingleton().getExtensionFromMimeType(contentResolver.getType(uri)) ?: "audio"
        val folder = File(Lecture.root(this), UUID.randomUUID().toString())
        val lecture = Lecture(folder, title, System.currentTimeMillis(), ext).save()
        var samples = 0L
        var copied = uri == null
        try {
            if (uri != null) {
                state.update { it.copy(message = "ذخیرهٔ فایل اصلی…") }
                contentResolver.openInputStream(uri)!!.use { input ->
                    lecture.audio.outputStream().use { output ->
                        val block = ByteArray(65536)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            if (stop.get()) return CaptureState(message = "ورود فایل لغو شد.")
                            val n = input.read(block)
                            if (n < 0) break
                            output.write(block, 0, n)
                        }
                    }
                }
                copied = true
            }
            lecture.text.bufferedWriter().use { writer ->
                TinyAsr(this) { text -> writer.write(text); writer.flush() }.use { asr ->
                    state.update { it.copy(message = if (uri == null) "در حال ضبط" else "تبدیل صوت به متن") }
                    fun feed(block: ShortArray, size: Int) {
                        val tail = asr.feed(block, size)
                        samples += size
                        state.update { it.copy(preview = tail, seconds = if (uri == null) it.seconds else samples / 16000) }
                    }
                    if (uri == null) recordLecture(lecture.audio, stop, ::feed) { seconds ->
                        state.update { it.copy(seconds = seconds) }
                    } else decodeLecture(lecture.audio, stop, ::feed)
                    asr.finish()
                }
            }
            if (samples == 0L && uri == null) return CaptureState(message = "صدایی ضبط نشد.")
            val partial = uri != null && stop.get()
            lecture.copy(duration = samples / 16000, state = if (partial) "partial" else "done").save()
            return CaptureState(id = folder.name)
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            if (copied && lecture.audio.length() > 44) {
                lecture.copy(duration = if (uri == null) lecture.audio.length() / 32000 else samples / 16000,
                    state = "failed").save()
                android.util.Log.e("ClassifyLecture", "Incomplete session", e)
                return CaptureState(id = folder.name)
            }
            throw e
        } finally {
            if (!copied || lecture.audio.length() <= 44) folder.deleteRecursively()
        }
    }

    companion object {
        const val OPEN = "com.example.lecture.OPEN"
        private const val STOP = "com.example.lecture.STOP"
        private const val CHANNEL = "lecture_capture"
        internal val state = MutableStateFlow(CaptureState())

        fun start(context: Context, title: String, uri: Uri? = null) {
            val intent = Intent(context, LectureService::class.java).putExtra("title", title).setData(uri)
            if (uri != null) intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            runCatching { ContextCompat.startForegroundService(context, intent) }.onFailure {
                state.value = CaptureState(message = "امکان شروع پردازش وجود ندارد.")
            }
        }

        fun finish(context: Context) {
            context.startService(Intent(context, LectureService::class.java).setAction(STOP))
        }
    }
}
