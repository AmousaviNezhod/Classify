package com.example.lecture

import android.content.Context
import org.json.JSONArray
import java.io.Closeable
import java.io.File
import java.util.zip.GZIPInputStream

/** One session, owned by a single worker. Only final words go to disk. */
internal class TinyAsr(context: Context, append: (String) -> Unit) : Closeable {
    private external fun open(model: String, vad: String): Long
    private external fun events(handle: Long, audio: FloatArray, size: Int): ByteArray
    private external fun release(handle: Long)

    private val samples = FloatArray(4096)
    private var handle: Long
    private val transcript = StreamText(append)

    init {
        System.loadLibrary("classify_asr")
        handle = open(unpack(context, "fa"), unpack(context, "vad"))
        check(handle != 0L)
    }

    fun feed(pcm: ShortArray, size: Int): String {
        require(size in 0..minOf(samples.size, pcm.size))
        for (i in 0 until size) samples[i] = pcm[i] / 32768f
        return transcript.apply(events(handle, samples, size).decodeToString())
    }

    fun finish() = feed(ShortArray(0), 0)

    override fun close() {
        release(handle)
        handle = 0
    }

    companion object {
        @Synchronized private fun unpack(context: Context, name: String): String {
            val file = File(context.noBackupFilesDir, "tiny-c2e03f2-$name")
            if (!file.exists()) {
                val temp = File(file.path + ".tmp")
                try {
                    context.assets.open("tinyasr/$name.bin").use { asset ->
                        GZIPInputStream(asset.buffered()).use { input ->
                            temp.outputStream().use { input.copyTo(it, 65536) }
                        }
                    }
                    check(temp.renameTo(file))
                } finally { temp.delete() }
            }
            return file.path
        }
    }
}

internal class StreamText(private val append: (String) -> Unit) {
    private var tail = ""
    private var partial = ""
    private var lastEnd = -1.0

    fun apply(json: String): String {
        if (json == "[]") return tail + partial
        val events = JSONArray(json)
        for (i in 0 until events.length()) {
            val event = events.getJSONObject(i)
            when (event.getString("type")) {
                "commit" -> {
                    val text = words(event.getJSONArray("words"), true)
                    if (text.isNotEmpty()) append(text)
                    tail = (tail + text).takeLast(420)
                    partial = ""
                }
                "partial" -> partial = words(event.getJSONArray("open"), false) +
                    words(event.getJSONArray("tail"), false)
            }
        }
        return tail + partial
    }

    private fun words(items: JSONArray, final: Boolean) = buildString {
        for (i in 0 until items.length()) {
            val word = items.getJSONObject(i)
            val gap = word.optDouble("start", 0.0) - lastEnd
            if (!word.optBoolean("join") && (lastEnd >= 0 || !final))
                append(if (final && gap >= 2.0) "\n\n" else " ")
            append(word.getString("text"))
            if (final) lastEnd = word.optDouble("end", 0.0)
        }
    }
}
