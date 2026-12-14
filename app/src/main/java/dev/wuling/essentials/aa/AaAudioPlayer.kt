package dev.wuling.essentials.aa

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.util.Log
import java.nio.ByteBuffer

/**
 * Decodes Android Auto's AAC-LC media audio stream and routes playback explicitly to A2DP or speaker
 * so audio never vanishes into the USB accessory link.
 *
 * Adapted from alimorgaan/AA-Bridge (GPL-3.0).
 */
class AaAudioPlayer(
    private val context: Context,
    private val sampleRate: Int,
    private val channelCount: Int,
    private val preview: Boolean = false,
) {
    private var codec: MediaCodec? = null
    private var track: AudioTrack? = null
    private var trackStarted = false
    private val bufferInfo = MediaCodec.BufferInfo()
    private var lastCsd0: ByteArray? = null

    @Synchronized
    fun setCodecConfig(csd0: ByteArray) {
        if (codec != null && track != null && csd0.contentEquals(lastCsd0)) return
        lastCsd0 = csd0
        stop()
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channelCount).apply {
            setByteBuffer("csd-0", ByteBuffer.wrap(csd0))
        }
        val c = runCatching {
            MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(format, null, null, 0)
                start()
            }
        }.onFailure {
            Log.w(TAG, "AAC decoder init failed", it)
        }.getOrNull() ?: return

        val channelMask = if (channelCount >= 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
        val minBuf = AudioTrack.getMinBufferSize(sampleRate, channelMask, AudioFormat.ENCODING_PCM_16BIT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(channelMask)
                    .build(),
            )
            .setBufferSizeInBytes(minBuf.coerceAtLeast(4096) * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        val am = context.getSystemService(AudioManager::class.java)
        val outputs = am?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        if (preview) {
            val speaker = outputs?.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            if (speaker != null) runCatching { t.preferredDevice = speaker }
            Log.i(TAG, "AA audio (preview) -> built-in speaker")
        } else {
            val a2dp = if (AaSettings.audioRoute(context) == AaSettings.AudioRoute.BT_PREFERRED) {
                outputs?.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
            } else {
                null
            }
            if (a2dp != null) {
                runCatching { t.preferredDevice = a2dp }
                Log.i(TAG, "AA audio -> Bluetooth A2DP (${a2dp.productName})")
            } else {
                val speaker = outputs?.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                if (speaker != null) runCatching { t.preferredDevice = speaker }
                Log.i(TAG, "AA audio -> built-in speaker")
            }
        }
        runCatching {
            val vol = am?.getStreamVolume(AudioManager.STREAM_MUSIC)
            val max = am?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            Log.i(TAG, "AA audio: STREAM_MUSIC volume = $vol/$max")
        }

        codec = c
        track = t
        trackStarted = false
    }

    @Synchronized
    fun feed(aacFrame: ByteArray) {
        val c = codec ?: return
        val t = track ?: return
        try {
            val inIndex = c.dequeueInputBuffer(10_000)
            if (inIndex >= 0) {
                val buffer = c.getInputBuffer(inIndex) ?: return
                buffer.clear()
                buffer.put(aacFrame)
                c.queueInputBuffer(inIndex, 0, aacFrame.size, 0, 0)
            }
            var outIndex = c.dequeueOutputBuffer(bufferInfo, 0)
            while (outIndex >= 0) {
                val out = c.getOutputBuffer(outIndex)
                if (out != null && bufferInfo.size > 0) {
                    out.position(bufferInfo.offset)
                    out.limit(bufferInfo.offset + bufferInfo.size)
                    val pcm = ByteArray(bufferInfo.size)
                    out.get(pcm)
                    if (!trackStarted) {
                        t.play()
                        trackStarted = true
                    }
                    t.write(pcm, 0, pcm.size)
                }
                c.releaseOutputBuffer(outIndex, false)
                outIndex = c.dequeueOutputBuffer(bufferInfo, 0)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Audio feed failed: ${e.message}")
        }
    }

    @Synchronized
    fun stop() {
        codec?.let { runCatching { it.stop() }; runCatching { it.release() } }
        codec = null
        track?.let { runCatching { it.stop() }; runCatching { it.release() } }
        track = null
        trackStarted = false
    }

    private companion object {
        const val TAG = "WulingAA"
    }
}
