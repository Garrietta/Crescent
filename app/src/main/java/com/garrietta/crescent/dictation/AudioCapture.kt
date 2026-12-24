package com.garrietta.crescent.dictation

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import java.io.BufferedOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Records 16 kHz mono speech straight into a WAV file in the app's cache, so five minutes of
 * talking take no memory and a recording survives a call that fails. Reports how loud it is, and
 * can stop by itself after a pause. Callbacks come on the main thread, which never waits for it.
 */
class AudioCapture(
    private val file: File,
    private val onLevel: (Float) -> Unit,
    private val onSilence: () -> Unit,
    private val onLimit: () -> Unit,
) {
    @Volatile private var running = false
    @Volatile private var discard = false
    private var thread: Thread? = null
    private var done: ((File?) -> Unit)? = null
    private val main = Handler(Looper.getMainLooper())
    var autoStopAfterSilence = false

    @SuppressLint("MissingPermission") // checked by the caller
    fun start(): Boolean {
        val least = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (least <= 0) return false
        val rec = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(least * 2, RATE))
        } catch (_: Exception) {
            return false
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return false
        }
        try {
            rec.startRecording()
        } catch (_: Exception) {
            rec.release()
            return false
        }
        running = true
        thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val bytes = try { loop(rec) } catch (_: Exception) { 0L }
            try { rec.stop() } catch (_: Exception) {}
            rec.release()
            val good = !discard && bytes >= SHORTEST && try { finishHeader(bytes); true } catch (_: Exception) { false }
            if (!good) file.delete()
            main.post { answer(if (good) file else null) }
        }, "voice").also { it.start() }
        return true
    }

    /** Ends the recording; [then] gets the file once it is closed, or null if there was next to nothing in it. */
    fun stop(then: (File?) -> Unit) {
        done = then
        running = false
        // it had already stopped by itself, at the pause or the time limit
        if (thread?.isAlive != true) main.post { answer(if (file.length() > HEADER) file else null) }
    }

    private fun answer(f: File?) {
        val d = done ?: return
        done = null
        d(f)
    }

    fun cancel() {
        discard = true
        done = null
        running = false
    }

    private fun loop(rec: AudioRecord): Long {
        val buf = ShortArray(1024)
        val bytes = ByteBuffer.allocate(buf.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        var written = 0L
        var smooth = 0f
        var noise = 0.008f
        var spoke = false
        var lastVoice = SystemClock.elapsedRealtime()
        val started = lastVoice
        var lastPost = 0L
        var told = false
        BufferedOutputStream(file.outputStream(), 32 * 1024).use { out ->
            out.write(ByteArray(HEADER))
            while (running) {
                val n = rec.read(buf, 0, buf.size)
                if (n < 0) break
                if (n == 0) continue
                bytes.clear()
                var sum = 0.0
                // two readings per buffer, about 30 a second, so the water shows each syllable
                var first = 0.0
                val half = n / 2
                for (i in 0 until n) {
                    bytes.putShort(buf[i])
                    val v = buf[i] / 32768.0
                    sum += v * v
                    if (i < half) first += v * v
                }
                if (!told) {
                    out.write(bytes.array(), 0, n * 2)
                    written += n * 2
                }
                val rms = sqrt(sum / n).toFloat()
                // a noise floor that follows the room, for the level and for hearing a pause
                noise = if (rms < noise) 0.9f * noise + 0.1f * rms else 0.999f * noise + 0.001f * rms
                val now = SystemClock.elapsedRealtime()
                if (rms > max(0.02f, noise * 3f)) {
                    spoke = true
                    lastVoice = now
                }
                val a = if (half > 0) sqrt(first / half).toFloat() else rms
                val b = if (n > half) sqrt((sum - first) / (n - half)).toFloat() else rms
                val la = 0.3f * smooth + 0.7f * min(1f, a * 9f)
                smooth = 0.3f * la + 0.7f * min(1f, b * 9f)
                val lb = smooth
                if (now - lastPost > 20) {
                    lastPost = now
                    main.post { onLevel(la) }
                    main.postDelayed({ onLevel(lb) }, (half * 1000L / RATE).coerceAtLeast(1L))
                }
                if (told) continue
                if (autoStopAfterSilence && spoke && now - lastVoice > PAUSE_MS) {
                    told = true
                    main.post { onSilence() }
                } else if (now - started > MAX_MS) {
                    told = true
                    main.post { onLimit() }
                }
            }
        }
        return written
    }

    private fun finishHeader(bytes: Long) = RandomAccessFile(file, "rw").use { it.write(header(bytes.toInt())) }

    companion object {
        const val RATE = 16000
        const val HEADER = 44
        const val MAX_MS = 5 * 60 * 1000L
        private const val PAUSE_MS = 1800L
        /** Under a quarter of a second is a slip of the thumb. */
        private const val SHORTEST = RATE / 2L

        /** The 44 bytes in front of [pcm] bytes of 16-bit mono sound. */
        fun header(pcm: Int): ByteArray = ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + pcm)
            put("WAVEfmt ".toByteArray())
            putInt(16)
            putShort(1) // PCM
            putShort(1) // mono
            putInt(RATE)
            putInt(RATE * 2)
            putShort(2)
            putShort(16)
            put("data".toByteArray())
            putInt(pcm)
        }.array()
    }
}
