package dev.wuling.essentials.aa

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Captures 16 kHz / 16-bit / mono PCM microphone audio for Android Auto voice commands.
 *
 * Adapted from alimorgaan/AA-Bridge (GPL-3.0).
 */
class AaMicCapture(private val context: Context, private val onChunk: (ByteArray) -> Unit) {
    private val running = AtomicBoolean(false)
    private var thread: Thread? = null
    private var record: AudioRecord? = null

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun start() {
        if (!running.compareAndSet(false, true)) return
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "RECORD_AUDIO permission missing; skipping mic capture")
            running.set(false)
            return
        }
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (AaSettings.audioRoute(context) == AaSettings.AudioRoute.DEVICE_ONLY) {
            runCatching { audioManager?.stopBluetoothSco() }
            runCatching { audioManager?.isBluetoothScoOn = false }
        }
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) {
            Log.w(TAG, "AudioRecord getMinBufferSize failed: $minBuf")
            running.set(false)
            return
        }
        val rec = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuf.coerceAtLeast(CHUNK_BYTES * 4),
        )
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            Log.w(TAG, "AudioRecord initialization failed")
            rec.release()
            running.set(false)
            return
        }
        record = rec
        rec.startRecording()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                Log.d(TAG, "Mic started silenced=${rec.activeRecordingConfiguration?.isClientSilenced}")
            }
        }
        thread = Thread({
            val buf = ByteArray(CHUNK_BYTES)
            while (running.get()) {
                val n = rec.read(buf, 0, buf.size)
                if (n > 0) {
                    onChunk(if (n == buf.size) buf.copyOf() else buf.copyOf(n))
                }
            }
        }, "AaMicCapture").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        thread?.interrupt()
        thread = null
        runCatching { record?.stop() }
        runCatching { record?.release() }
        record = null
    }

    private companion object {
        const val TAG = "WulingAA"
        const val SAMPLE_RATE = 16_000
        const val CHUNK_BYTES = (SAMPLE_RATE / 50) * 2
    }
}
