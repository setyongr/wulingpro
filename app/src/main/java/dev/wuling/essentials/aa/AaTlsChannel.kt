package dev.wuling.essentials.aa

import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLEngineResult

/**
 * TLS-encrypted AAP frame transport over SSLEngine.
 * Frame header and size stay plaintext; only the payload is TLS-wrapped.
 *
 * Adapted from alimorgaan/AA-Bridge (GPL-3.0).
 */
class AaTlsChannel(
    private val engine: SSLEngine,
    private val input: DataInputStream,
    private val output: OutputStream,
) {
    data class Message(
        val channelId: Int,
        val messageType: Int,
        val payload: ByteArray,
        val frames: Int,
    )

    private var pending = ByteArray(0)
    private val appOut = ByteBuffer.allocate(engine.session.applicationBufferSize.coerceAtLeast(64 * 1024))
    private val netOut = ByteBuffer.allocate(engine.session.packetBufferSize)

    fun sendControlEncrypted(messageId: Int, body: ByteArray) =
        sendEncrypted(AaFraming.CHANNEL_CONTROL, AaFraming.MESSAGE_SPECIFIC, messageId, body)

    fun sendChannelControl(channelId: Int, messageId: Int, body: ByteArray) =
        sendEncrypted(channelId, AaFraming.MESSAGE_CONTROL, messageId, body)

    fun sendChannelSpecific(channelId: Int, messageId: Int, body: ByteArray) =
        sendEncrypted(channelId, AaFraming.MESSAGE_SPECIFIC, messageId, body)

    @Synchronized
    private fun sendEncrypted(channelId: Int, messageType: Int, messageId: Int, body: ByteArray) {
        val plain = ByteArray(2 + body.size)
        AaFraming.putU16(plain, 0, messageId)
        body.copyInto(plain, 2)
        val cipher = wrap(plain)
        val frame = AaFraming.frame(channelId, AaFraming.FRAME_BULK, AaFraming.ENCRYPTION_ENCRYPTED, messageType, cipher)
        if (messageId != AaFraming.MSG_AV_MEDIA_ACK &&
            !(channelId == AaServiceDiscovery.CHANNEL_MEDIA_SOURCE_MICROPHONE && messageId == AaFraming.MSG_MEDIA_DATA) &&
            !(channelId == AaServiceDiscovery.CHANNEL_INPUT_SOURCE && messageId == AaFraming.MSG_INPUT_REPORT)
        ) {
            Log.d(TAG, "TX ${AaFraming.messageName(channelId, messageId)} on ${AaFraming.channelName(channelId)}")
        }
        output.write(frame)
        output.flush()
    }

    fun sendControlPlain(messageId: Int, body: ByteArray) {
        val frame = AaFraming.controlMessage(messageId, body)
        Log.d(TAG, "TX ${AaFraming.controlMessageName(messageId)} plain (${frame.size}B)")
        output.write(frame)
        output.flush()
    }

    fun receiveMessage(): Message {
        var channelId = -1
        var messageType = AaFraming.MESSAGE_SPECIFIC
        var frames = 0
        val acc = ByteArrayOutputStream()

        while (true) {
            val frame = readFrame()
            frames++
            if (channelId < 0) {
                channelId = frame.channelId
                messageType = frame.messageType
            }
            val plain = if (frame.encryption == AaFraming.ENCRYPTION_ENCRYPTED) {
                unwrap(frame.payload)
            } else {
                frame.payload
            }
            acc.write(plain)
            if (frame.isLast) break
            if (frames > 512) error("AAP message did not terminate after $frames frames")
        }

        return Message(channelId, messageType, acc.toByteArray(), frames)
    }

    @Synchronized
    private fun wrap(plain: ByteArray): ByteArray {
        netOut.clear()
        val result = engine.wrap(ByteBuffer.wrap(plain), netOut)
        check(result.status != SSLEngineResult.Status.BUFFER_OVERFLOW) { "SSLEngine wrap overflow" }
        netOut.flip()
        val record = ByteArray(netOut.remaining())
        netOut.get(record)
        return record
    }

    @Synchronized
    private fun unwrap(record: ByteArray): ByteArray {
        pending += record
        val out = ByteArrayOutputStream()
        while (pending.isNotEmpty()) {
            val buf = ByteBuffer.wrap(pending)
            appOut.clear()
            val result = engine.unwrap(buf, appOut)
            val consumed = buf.position()
            if (consumed > 0) pending = pending.copyOfRange(consumed, pending.size)
            appOut.flip()
            if (appOut.remaining() > 0) {
                val chunk = ByteArray(appOut.remaining())
                appOut.get(chunk)
                out.write(chunk)
            }
            when (result.status) {
                SSLEngineResult.Status.OK -> {
                    if (consumed == 0) break
                    if (result.bytesProduced() == 0 && pending.isEmpty()) break
                }
                SSLEngineResult.Status.BUFFER_UNDERFLOW,
                SSLEngineResult.Status.CLOSED,
                -> break
                SSLEngineResult.Status.BUFFER_OVERFLOW ->
                    throw IllegalStateException("SSLEngine unwrap overflow")
            }
        }
        return out.toByteArray()
    }

    private fun readFrame(): AaFraming.Frame {
        val header = ByteArray(2)
        input.readFully(header)
        val channelId = header[0].toInt() and 0xFF
        val flags = header[1].toInt() and 0xFF
        val frameType = flags and 0x03
        val messageType = flags and 0x04
        val encryption = flags and 0x08

        val sizeField = if (frameType == AaFraming.FRAME_FIRST) 6 else 2
        val sizeBytes = ByteArray(sizeField)
        input.readFully(sizeBytes)
        val frameSize = AaFraming.u16(sizeBytes, 0)
        val totalSize = if (sizeField == 6) AaFraming.u32(sizeBytes, 2) else frameSize

        val payload = ByteArray(frameSize)
        if (frameSize > 0) input.readFully(payload)
        return AaFraming.Frame(channelId, frameType, messageType, encryption, frameSize, totalSize, payload)
    }

    private companion object {
        const val TAG = "WulingAA"
    }
}
