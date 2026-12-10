package com.garrietta.crescent.dictation

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Records 16 kHz mono speech into memory (WAV) for cloud transcription.
 * Reports a smoothed input level for the meter and can stop itself after a
 * pause in speech.
 */
class AudioCapture(
    private val onLevel: (Float) -> Unit,
    private val onSilence: () -> Unit,
    private val onLimit: () -> Unit,
) {
    private var record: AudioRecord? = null
    private var thread: Thread? = null
    @Volatile private var running = false
    private val pcm = ByteArrayOutputStream()
    private val main = Handler(Looper.getMainLooper())
    var autoStopAfterSilence = false

    val isRunning: Boolean get() = running

    @SuppressLint("MissingPermission") // checked by the caller
    fun start(): Boolean {
        if (running) return true
        val minBuf = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) return false
        val rec = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, max(minBuf * 2, RATE))
        } catch (e: Exception) {
            return false
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return false
        }
        synchronized(pcm) { pcm.reset() }
        record = rec
        try {
            rec.startRecording()
        } catch (e: Exception) {
            rec.release()
            record = null
            return false
        }
        running = true
        val t = Thread({ loop(rec) }, "crescent-audio")
        thread = t
        t.start()
        return true
    }

    private fun loop(rec: AudioRecord) {
        val buf = ShortArray(1024)
        val bytes = ByteBuffer.allocate(buf.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        var smooth = 0f
        var noise = 0.008f
        var heardSpeech = false
        var lastVoice = SystemClock.elapsedRealtime()
        val started = SystemClock.elapsedRealtime()
        var lastPost = 0L
        while (running) {
            val n = rec.read(buf, 0, buf.size)
            if (n <= 0) continue
            bytes.clear()
            var sum = 0.0
            // the meter gets two readings per buffer (~30 a second), so the wave shows each syllable
            var sumA = 0.0
            val halfN = n / 2
            for (i in 0 until n) {
                bytes.putShort(buf[i])
                val v = buf[i] / 32768.0
                sum += v * v
                if (i < halfN) sumA += v * v
            }
            synchronized(pcm) { pcm.write(bytes.array(), 0, n * 2) }
            val rms = sqrt(sum / n).toFloat()
            // adaptive noise floor so the meter and silence detection work in any room
            noise = if (rms < noise) 0.9f * noise + 0.1f * rms else 0.999f * noise + 0.001f * rms
            val speaking = rms > max(0.02f, noise * 3f)
            val now = SystemClock.elapsedRealtime()
            if (speaking) {
                heardSpeech = true
                lastVoice = now
            }
            val rmsA = if (halfN > 0) sqrt(sumA / halfN).toFloat() else rms
            val rmsB = if (n - halfN > 0) sqrt((sum - sumA) / (n - halfN)).toFloat() else rms
            // lightly smoothed: the wave does its own smoothing and wants the detail
            val la = 0.3f * smooth + 0.7f * min(1f, rmsA * 9f)
            smooth = 0.3f * la + 0.7f * min(1f, rmsB * 9f)
            val lb = smooth
            if (now - lastPost > 20) {
                lastPost = now
                // half a buffer apart, as they were heard, so the wave scrolls evenly
                main.post { onLevel(la) }
                main.postDelayed({ onLevel(lb) }, (halfN * 1000L / RATE).coerceAtLeast(1L))
            }
            if (autoStopAfterSilence && heardSpeech && now - lastVoice > 1800) {
                main.post { onSilence() }
                break
            }
            if (now - started > MAX_MS) {
                main.post { onLimit() }
                break
            }
        }
    }

    /** Stops and returns the recording as a WAV file (null if nothing was recorded). */
    fun stop(): ByteArray? {
        if (record == null) return null
        running = false
        try { thread?.join(800) } catch (_: InterruptedException) {}
        thread = null
        try { record?.stop() } catch (_: Exception) {}
        record?.release()
        record = null
        val data = synchronized(pcm) { pcm.toByteArray() }
        if (data.size < RATE / 2) return null // under ~0.25 s
        return wav(data)
    }

    fun cancel() {
        stop()
        synchronized(pcm) { pcm.reset() }
    }

    companion object {
        const val RATE = 16000
        const val MAX_MS = 5 * 60 * 1000L

        fun wav(pcm: ByteArray): ByteArray {
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray())
            header.putInt(36 + pcm.size)
            header.put("WAVE".toByteArray())
            header.put("fmt ".toByteArray())
            header.putInt(16)
            header.putShort(1.toShort()) // PCM
            header.putShort(1.toShort()) // mono
            header.putInt(RATE)
            header.putInt(RATE * 2)
            header.putShort(2.toShort())
            header.putShort(16.toShort())
            header.put("data".toByteArray())
            header.putInt(pcm.size)
            val out = ByteArray(44 + pcm.size)
            System.arraycopy(header.array(), 0, out, 0, 44)
            System.arraycopy(pcm, 0, out, 44, pcm.size)
            return out
        }
    }
}
