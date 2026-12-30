package com.example.ui.course

import android.Manifest
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.*
import com.example.lecture.TinyAsr
import com.example.lecture.LectureService

@android.annotation.SuppressLint("MissingPermission")
private suspend fun dictate(context: android.content.Context, active: () -> Boolean, started: () -> Unit): String {
    val result = StringBuilder()
    TinyAsr(context) { result.append(it) }.use { engine ->
        currentCoroutineContext().ensureActive()
        if (!active()) return ""
        val mono = AudioFormat.CHANNEL_IN_MONO
        val pcm = AudioFormat.ENCODING_PCM_16BIT
        val recorder = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000, mono, pcm,
            maxOf(16000, AudioRecord.getMinBufferSize(16000, mono, pcm)))
        try {
            recorder.startRecording()
            started()
            val samples = ShortArray(1600)
            var total = 0
            while (active() && total < 16000 * 20) {
                currentCoroutineContext().ensureActive()
                val n = recorder.read(samples, 0, samples.size)
                check(n > 0)
                total += n
                engine.feed(samples, n)
                if (result.isNotBlank()) break
            }
            engine.finish()
            return result.toString().trim()
        } finally { recorder.release() }
    }
}

@Composable
internal fun VoiceInput(report: (String) -> Unit, insert: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latest by rememberUpdatedState(insert)
    var status by remember { mutableStateOf("") }
    var listening by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { listening = false }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) status = "برای دیکته، اجازهٔ میکروفون لازم است."
        else {
            busy = true
            listening = true
            status = "آماده‌سازی صدا…"
            job = scope.launch {
                try {
                    val text = withContext(Dispatchers.IO) {
                        dictate(context, { listening }) { status = "صحبت کن… برای پایان توقف را بزن" }
                    }
                    if (text.isNotBlank()) latest(text)
                    status = if (text.isBlank()) "صدایی تشخیص داده نشد" else ""
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { status = "ضبط انجام نشد. دوباره تلاش کن." }
                catch (_: LinkageError) { status = "این دستگاه از دیکته پشتیبانی نمی‌کند." }
                finally { listening = false; busy = false }
            }
        }
    }
    IconButton(onClick = {
        when {
            listening -> listening = false
            busy -> job?.cancel()
            LectureService.state.value.busy -> status = "ابتدا پردازش کلاس را تمام کن."
            else -> permission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }) {
        if (busy) Icon(Icons.Default.Stop, "توقف") else Icon(Icons.Default.Mic, "دیکتهٔ فارسی آفلاین")
    }
    LaunchedEffect(status) { report(status) }
}
