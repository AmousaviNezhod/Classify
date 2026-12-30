package com.example.lecture

import android.media.*
import kotlinx.coroutines.*
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

// Use the WAV file itself as a queue. Slow devices can fall behind without dropping
// microphone frames or keeping an entire lecture in memory.
private fun RandomAccessFile.header(bytes: Long) {
    val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
    h.put("RIFF".toByteArray()).putInt((36 + bytes).toInt()).put("WAVEfmt ".toByteArray())
    h.putInt(16).putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
    h.put("data".toByteArray()).putInt(bytes.toInt())
    seek(0)
    write(h.array())
    seek(44 + bytes)
}

@android.annotation.SuppressLint("MissingPermission")
internal suspend fun recordLecture(
    file: File, stop: AtomicBoolean, transcribe: suspend (ShortArray, Int) -> Unit,
    progress: (Long) -> Unit
) = coroutineScope {
    val bytes = AtomicLong()
    val done = AtomicBoolean()
    RandomAccessFile(file, "rw").use { it.header(0) }
    val capture = launch(Dispatchers.IO) {
        val format = AudioFormat.ENCODING_PCM_16BIT
        val mono = AudioFormat.CHANNEL_IN_MONO
        val mic = AudioRecord(MediaRecorder.AudioSource.MIC, 16000, mono, format,
            maxOf(64000, AudioRecord.getMinBufferSize(16000, mono, format)))
        try {
            RandomAccessFile(file, "rw").use { output ->
                output.header(0)
                val block = ByteArray(6400)
                var checkpoint = 0L
                mic.startRecording()
                check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                try {
                    while (isActive && !stop.get()) {
                        val n = mic.read(block, 0, block.size)
                        check(n > 0)
                        output.write(block, 0, n)
                        val size = bytes.addAndGet(n.toLong())
                        progress(size / 32000)
                        if (size - checkpoint >= 160000) {
                            output.header(size)
                            checkpoint = size
                            check(file.usableSpace > 8_000_000 && size < 4_000_000_000L)
                        }
                    }
                } finally { output.header(bytes.get()) }
            }
        } finally {
            mic.release()
            done.set(true)
        }
    }
    RandomAccessFile(file, "r").use { input ->
        input.seek(44)
        val raw = ByteBuffer.allocate(6400).order(ByteOrder.LITTLE_ENDIAN)
        val pcm = ShortArray(3200)
        var read = 0L
        while (!done.get() || read < bytes.get()) {
            ensureActive()
            val n = minOf(bytes.get() - read, 6400L).toInt()
            if (n == 0) { delay(45); continue }
            input.readFully(raw.array(), 0, n)
            raw.asShortBuffer().get(pcm, 0, n / 2)
            transcribe(pcm, n / 2)
            read += n
        }
    }
    capture.join()
}

/** Decode the first audio track without modifying the original attachment. */
internal suspend fun decodeLecture(file: File, stop: AtomicBoolean, consume: (ShortArray, Int) -> Unit) {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(file.path)
        val track = (0 until extractor.trackCount).first {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        }
        extractor.selectTrack(track)
        val format = extractor.getTrackFormat(track)
        val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        try {
            decoder.configure(format, null, null, 0)
            decoder.start()
            val info = MediaCodec.BufferInfo()
            var end = false
            var phase = 0L
            val samples = ShortArray(3200)
            var count = 0
            while (!stop.get()) {
                currentCoroutineContext().ensureActive()
                val slot = if (end) -1 else decoder.dequeueInputBuffer(10000)
                if (slot >= 0) {
                    val buffer = decoder.getInputBuffer(slot)!!
                    val size = extractor.readSampleData(buffer, 0)
                    end = size < 0
                    decoder.queueInputBuffer(slot, 0, size.coerceAtLeast(0),
                        extractor.sampleTime.coerceAtLeast(0), if (end) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                    if (!end) extractor.advance()
                }
                val out = decoder.dequeueOutputBuffer(info, 10000)
                if (out < 0) continue
                try {
                    val fmt = decoder.outputFormat
                    val channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    val rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    require(rate in 4000..384000 && channels in 1..32)
                    val encoding = if (fmt.containsKey(MediaFormat.KEY_PCM_ENCODING))
                        fmt.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                    val floating = encoding == AudioFormat.ENCODING_PCM_FLOAT
                    require(floating || encoding == AudioFormat.ENCODING_PCM_16BIT)
                    val data = decoder.getOutputBuffer(out)!!.order(ByteOrder.LITTLE_ENDIAN)
                    data.position(info.offset)
                    data.limit(info.offset + info.size)
                    val frameSize = channels * if (floating) 4 else 2
                    while (data.remaining() >= frameSize) {
                        var sum = 0
                        repeat(channels) {
                            sum += if (floating) (data.float.coerceIn(-1f, 1f) * 32767).toInt() else data.short.toInt()
                        }
                        phase += 16000
                        while (phase >= rate) {
                            phase -= rate
                            samples[count++] = (sum / channels).toShort()
                            if (count == samples.size) {
                                consume(samples, count)
                                count = 0
                            }
                        }
                    }
                } finally { decoder.releaseOutputBuffer(out, false) }
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
            }
            if (count > 0) consume(samples, count)
        } finally { decoder.release() }
    } finally { extractor.release() }
}
