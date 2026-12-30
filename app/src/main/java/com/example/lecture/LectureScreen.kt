package com.example.lecture

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.os.Build
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.example.domain.calendar.PersianCalendarHelper as Dates
import com.example.domain.model.ScheduleClass
import com.example.domain.normalizer.PersianTextNormalizer
import kotlinx.coroutines.*
import java.util.Locale

private fun digits(s: String) = PersianTextNormalizer.toPersianDigits(s)
private fun clock(seconds: Long) = digits(String.format(Locale.US, "%02d:%02d:%02d",
    seconds / 3600, seconds / 60 % 60, seconds % 60))
private fun Context.notice(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

@Composable
internal fun LectureScreen(courses: List<ScheduleClass>) {
    val context = LocalContext.current
    val state by LectureService.state.collectAsState()
    var current by rememberSaveable { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var archive by remember { mutableStateOf(emptyList<Lecture>()) }
    LaunchedEffect(state.busy, state.id, revision) {
        if (!state.busy) {
            archive = withContext(Dispatchers.IO) { Lecture.list(context) }
            state.id?.let {
                current = it
                LectureService.state.compareAndSet(state, CaptureState())
            }
        }
    }
    val session = archive.find { it.folder.name == current }
    if (session != null) {
        BackHandler { current = null }
        LectureDetails(session, onBack = { current = null }, reload = { revision++ })
        return
    }

    var title by rememberSaveable { mutableStateOf("") }
    val names = remember(courses) { courses.map { it.courseName }.distinct() }
    var menu by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            LectureService.start(context, title)
            title = ""
        } else context.notice("برای ضبط کلاس به اجازهٔ میکروفون نیاز داریم.")
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            LectureService.start(context, title, uri)
            title = ""
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp, 16.dp, 18.dp, 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("جزوهٔ کلاس", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold)
                Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Text("TinyASR  ·  آفلاین", Modifier.padding(12.dp, 7.dp), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        item {
            Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (state.busy) {
                        Text(state.title, style = MaterialTheme.typography.titleLarge)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.GraphicEq, null)
                            Spacer(Modifier.width(6.dp))
                            Text(if (state.stopping) "تکمیل متن…" else state.message,
                                Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            Text(clock(state.seconds), style = MaterialTheme.typography.titleMedium)
                        }
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(state.preview.takeLast(250).ifBlank { "متن گفتار اینجا نمایش داده می‌شود." },
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button(onClick = { LectureService.finish(context) }, enabled = !state.stopping,
                            modifier = Modifier.fillMaxWidth().height(50.dp)) {
                            Icon(Icons.Default.Stop, null)
                            Text(if (state.recording) "توقف و ذخیره" else "توقف تبدیل")
                        }
                    } else {
                        Text("جلسهٔ جدید", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Box {
                            OutlinedTextField(title, { title = it.take(100) }, Modifier.fillMaxWidth(),
                                label = { Text("عنوان جلسه یا نام درس") }, singleLine = true,
                                shape = RoundedCornerShape(16.dp),
                                trailingIcon = if (names.isEmpty()) null else ({
                                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.ExpandMore, "درس‌های من") }
                                }))
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                names.forEach { name ->
                                    DropdownMenuItem(text = { Text(name) }, onClick = { title = name; menu = false })
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                permission.launch(buildList {
                                    add(Manifest.permission.RECORD_AUDIO)
                                    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
                                }.toTypedArray())
                            }, modifier = Modifier.weight(1f).heightIn(min = 50.dp), contentPadding = PaddingValues(8.dp)) {
                                Icon(Icons.Default.Mic, null)
                                Spacer(Modifier.width(5.dp))
                                Text("شروع ضبط")
                            }
                            OutlinedButton(onClick = { picker.launch(arrayOf("audio/*")) },
                                modifier = Modifier.weight(1f).heightIn(min = 50.dp), contentPadding = PaddingValues(8.dp)) {
                                Icon(Icons.Default.AudioFile, null)
                                Spacer(Modifier.width(5.dp))
                                Text("ورود صوت")
                            }
                        }
                        Text("با اجازهٔ حاضران ضبط کن. صدا و متن روی گوشی می‌مانند. هر ساعت ضبط حدود ۱۱۵ مگابایت فضا می‌خواهد.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (state.message.isNotBlank()) Text(state.message, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
        item { Text("جلسه‌های من  ·  " + digits(archive.size.toString()),
            Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
        if (archive.isEmpty()) item {
            Text("بعد از ضبط یا ورود فایل، از اینجا به صدا، متن و پرامپت خلاصه‌سازی دسترسی داری.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(archive, key = { it.folder.name }) { lecture ->
            Surface(onClick = { current = lecture.folder.name }, shape = RoundedCornerShape(21.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.GraphicEq, null, Modifier.size(28.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(lecture.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                        Text(Dates.formatFullDate(lecture.date) + "  ·  " +
                            if (lecture.state == "done") clock(lecture.duration) else "متن ناقص",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(Icons.Default.ChevronLeft, "نمایش جلسه")
                }
            }
        }
    }
}

@Composable
private fun LectureDetails(lecture: Lecture, onBack: () -> Unit, reload: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var edit by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf(false) }
    var title by remember(lecture.title) { mutableStateOf(lecture.title) }
    val text by produceState<String?>(null, lecture.folder) {
        value = withContext(Dispatchers.IO) { runCatching { lecture.text.readText().trim() }.getOrDefault("") }
    }
    val raw = text.orEmpty()
    val paragraphs = remember(raw) { raw.chunked(2800) }
    val prompt = remember(raw, lecture.title) { studyPrompt(lecture.title, raw) }
    val fileTitle = lecture.title.replace(Regex("[^\\p{L}\\p{N} _-]"), "_") + "-" + lecture.date
    val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(lecture.extension) ?: "audio/*"
    var exporting by rememberSaveable { mutableStateOf("audio") }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        if (uri != null) scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)!!.use { out ->
                        when (exporting) {
                            "audio" -> lecture.audio.inputStream().use { it.copyTo(out) }
                            "text" -> out.write(raw.toByteArray())
                            else -> out.write(prompt.toByteArray())
                        }
                    }
                }
            }
            context.notice(if (result.isSuccess) "فایل ذخیره شد" else "ذخیره انجام نشد")
        }
    }
    fun export(kind: String) {
        exporting = kind
        save.launch(when (kind) {
            "audio" -> "$fileTitle.${lecture.extension}"
            "text" -> "$fileTitle.txt"
            else -> "$fileTitle-AI.txt"
        })
    }
    fun copy(content: String, kind: String) {
        if (content.length > 200000) {
            context.notice("متن برای کلیپ‌بورد طولانی است. آن را به صورت فایل ذخیره کن.")
            export(kind)
            return
        }
        runCatching {
            val clip = ClipData.newPlainText(lecture.title, content)
            if (Build.VERSION.SDK_INT >= 33) {
                clip.description.extras = android.os.PersistableBundle().apply {
                    putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                }
            }
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        }.onSuccess { context.notice("کپی شد") }.onFailure { export(kind) }
    }
    if (edit) AlertDialog(onDismissRequest = { edit = false }, title = { Text("نام جلسه") },
        text = { OutlinedTextField(title, { title = it.take(100) }, singleLine = true) },
        confirmButton = { TextButton(enabled = title.isNotBlank(), onClick = {
            scope.launch {
                val ok = withContext(Dispatchers.IO) { runCatching { lecture.copy(title = title.trim()).save() }.isSuccess }
                if (ok) { edit = false; reload() } else context.notice("تغییر نام انجام نشد")
            }
        }) { Text("ذخیره") } })
    if (remove) AlertDialog(onDismissRequest = { remove = false }, title = { Text("حذف جلسه؟") },
        text = { Text("صدا و متن این جلسه از گوشی حذف می‌شوند.") },
        confirmButton = { TextButton(onClick = {
            scope.launch {
                val ok = withContext(Dispatchers.IO) { lecture.folder.deleteRecursively() }
                if (ok) { onBack(); reload() } else context.notice("حذف انجام نشد")
            }
        }) { Text("حذف", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { remove = false }) { Text("انصراف") } })
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "بازگشت") }
            Text(lecture.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleLarge)
            IconButton(onClick = { edit = true }) { Icon(Icons.Default.Edit, "تغییر عنوان") }
            IconButton(onClick = { remove = true }) { Icon(Icons.Default.DeleteOutline, "حذف جلسه") }
        }
        Column(Modifier.padding(horizontal = 18.dp)) {
            Text(Dates.formatFullDate(lecture.date), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            AudioPanel(lecture, save = { export("audio") }, share = {
                runCatching {
                    val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", lecture.audio)
                    val intent = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
                        .putExtra(Intent.EXTRA_SUBJECT, lecture.title)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    context.startActivity(Intent.createChooser(intent, "اشتراک صوت"))
                }.onFailure { context.notice("اشتراک‌گذاری ممکن نیست") }
            })
        }
        LazyColumn(contentPadding = PaddingValues(18.dp, 12.dp, 18.dp, 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                if (lecture.state != "done") Text("تبدیل کامل نشد. متن موجود را با فایل اصلی بررسی کن.",
                    color = MaterialTheme.colorScheme.error)
                if (raw.isNotEmpty()) {
                    Button(onClick = { copy(prompt, "prompt") }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                        Icon(Icons.Default.AutoAwesome, null)
                        Spacer(Modifier.width(8.dp))
                        Text("کپی متن با پرامپت خلاصه‌سازی")
                    }
                    Text("در گفت‌وگو با هوش مصنوعی جای‌گذاری کن تا نکته‌ها، تکلیف‌ها و سؤال‌های مرور را دریافت کنی.",
                        Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = { copy(raw, "text") }, Modifier.weight(1f),
                            contentPadding = PaddingValues(6.dp)) { Text("کپی متن") }
                        OutlinedButton(onClick = { export("text") }, Modifier.weight(1f),
                            contentPadding = PaddingValues(6.dp)) { Text("فایل متن") }
                        OutlinedButton(onClick = { export("prompt") }, Modifier.weight(1f),
                            contentPadding = PaddingValues(6.dp)) { Text("متن و پرامپت") }
                    }
                }
                Text("متن جلسه", Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleMedium)
                if (raw.isBlank()) Text(if (text == null) "در حال خواندن…" else "گفتار فارسی تشخیص داده نشد.")
            }
            items(paragraphs) { part ->
                SelectionContainer { Text(part, style = MaterialTheme.typography.bodyLarge) }
            }
        }
    }
}

@Composable
private fun AudioPanel(lecture: Lecture, save: () -> Unit, share: () -> Unit) {
    val player = remember(lecture.folder) { MediaPlayer() }
    var duration by remember { mutableIntStateOf(0) }
    var position by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    DisposableEffect(player) {
        player.setOnPreparedListener { duration = it.duration.coerceAtLeast(1) }
        player.setOnCompletionListener { playing = false; position = 0; it.seekTo(0) }
        player.setOnErrorListener { _, _, _ -> failed = true; playing = false; true }
        runCatching { player.setDataSource(lecture.audio.path); player.prepareAsync() }.onFailure { failed = true }
        onDispose { player.release() }
    }
    LaunchedEffect(playing) {
        while (playing) {
            position = player.currentPosition
            delay(400)
        }
    }
    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilledIconButton(enabled = duration > 0 && !failed && !LectureService.state.value.recording,
                    onClick = {
                        if (playing) player.pause() else player.start()
                        playing = !playing
                    }) { Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, "پخش یا مکث") }
                Spacer(Modifier.width(10.dp))
                Text(if (failed) "پخش ممکن نیست" else clock(position / 1000L) + " / " + clock(duration / 1000L),
                    Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                IconButton(onClick = save) { Icon(Icons.Default.FileDownload, "ذخیرهٔ صوت") }
                IconButton(onClick = share) { Icon(Icons.Default.Share, "اشتراک صوت") }
            }
            Slider(value = position.toFloat(), onValueChange = {
                position = it.toInt()
                player.seekTo(position)
            }, enabled = duration > 0 && !failed, valueRange = 0f..duration.coerceAtLeast(1).toFloat())
        }
    }
}
