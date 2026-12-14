package dev.wuling.essentials.aa

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Log
import android.view.Surface
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Hardware H.264 Annex-B decoder for Android Auto's video stream, rendering straight to a Surface.
 *
 * Adapted from alimorgaan/AA-Bridge (GPL-3.0).
 */
class AaVideoDecoder(private val width: Int, private val height: Int) {
    private var codec: MediaCodec? = null
    private var thread: HandlerThread? = null
    private var freeInputs = LinkedBlockingQueue<Int>()

    @Synchronized
    fun start(surface: Surface) {
        stop()
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height)
        val c = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val caps = runCatching { c.codecInfo.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC) }.getOrNull()
            if (caps?.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency) == true) {
                format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            }
        }
        val inputs = LinkedBlockingQueue<Int>()
        val t = HandlerThread("AaVideoDecoder", Process.THREAD_PRIORITY_URGENT_DISPLAY).also { it.start() }
        c.setCallback(
            object : MediaCodec.Callback() {
                override fun onInputBufferAvailable(codec: MediaCodec, index: Int) {
                    inputs.offer(index)
                }

                override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                    runCatching { codec.releaseOutputBuffer(index, true) }
                }

                override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
                    Log.w(TAG, "Video decoder error", e)
                }

                override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) = Unit
            },
            Handler(t.looper),
        )
        c.configure(format, surface, null, 0)
        c.start()
        codec = c
        thread = t
        freeInputs = inputs
    }

    @Synchronized
    fun feed(timestampUs: Long, nal: ByteArray) {
        val c = codec ?: return
        try {
            val index = freeInputs.poll(10, TimeUnit.MILLISECONDS) ?: return
            val buffer = c.getInputBuffer(index) ?: return
            buffer.clear()
            buffer.put(nal)
            c.queueInputBuffer(index, 0, nal.size, timestampUs, 0)
        } catch (e: Exception) {
            Log.w(TAG, "Video feed failed: ${e.message}")
        }
    }

    @Synchronized
    fun stop() {
        codec?.let {
            runCatching { it.stop() }
            runCatching { it.release() }
        }
        codec = null
        thread?.quitSafely()
        thread = null
        freeInputs.clear()
    }

    private companion object {
        const val TAG = "WulingAA"
    }
}
