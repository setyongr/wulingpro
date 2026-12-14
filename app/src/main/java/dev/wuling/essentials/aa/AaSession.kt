package dev.wuling.essentials.aa

import android.content.Context
import android.os.Process
import android.util.Log
import java.io.DataInputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLEngineResult
import javax.net.ssl.SSLException

/**
 * Local Android Auto Head Unit receiver session connecting over TLS/AAP to Google's
 * Android Auto Head Unit Server on 127.0.0.1:5277.
 *
 * Adapted from alimorgaan/AA-Bridge (GPL-3.0).
 */
class AaSession(
    private val context: Context,
    private val config: Config = Config(),
) {
    data class Config(
        val host: String = "127.0.0.1",
        val port: Int = AndroidAutoServer.PORT,
        val connectTimeoutMs: Int = 5_000,
        val readTimeoutMs: Int = 15_000,
        val maxMessages: Int = 2_000,
        val maxAttempts: Int = 8,
        val retryDelayMs: Long = 2_000,
        val preview: Boolean = false,
        val previewCarSim: Boolean = false,
    )

    companion object {
        private const val TAG = "WulingAA"
        private const val SHUTDOWN_ACK_TIMEOUT_MS = 1_000L

        internal val DRIVING_UNRESTRICTED: ByteArray =
            AaProtobuf.Writer().message(13, AaProtobuf.Writer().int(1, 0).build()).build()
        internal val PARKING_BRAKE_ENGAGED: ByteArray =
            AaProtobuf.Writer().message(7, AaProtobuf.Writer().bool(1, true).build()).build()
        internal val GEAR_PARK: ByteArray =
            AaProtobuf.Writer().message(8, AaProtobuf.Writer().int(1, 101).build()).build()

        @Volatile
        var active: AaSession? = null
            private set
    }

    private val running = AtomicBoolean(false)

    @Volatile var onEstablished: (() -> Unit)? = null
    @Volatile var onGaveUp: (() -> Unit)? = null
    @Volatile var onEnded: ((String) -> Unit)? = null
    @Volatile var onStatus: ((String) -> Unit)? = null
    @Volatile var onAttemptFailed: ((attempt: Int, maxAttempts: Int, error: String) -> Unit)? = null

    private var socket: Socket? = null
    private var worker: Thread? = null

    @Volatile var videoSink: ((timestampUs: Long, nal: ByteArray) -> Unit)? = null
    @Volatile private var cachedCodecConfig: ByteArray? = null
    @Volatile private var cachedKeyframe: ByteArray? = null

    @Volatile var lastVideoFrameAt: Long = 0L
        private set
    @Volatile var lastMessageAt: Long = 0L
        private set
    @Volatile var isConnectionActive: Boolean = false
        private set
    @Volatile var hasReceivedVideo: Boolean = false
        private set
    @Volatile var videoFrames: Long = 0L
        private set
    @Volatile var lastError: String? = null
        private set

    @Volatile private var videoThisConnection = false
    @Volatile private var everEstablished = false
    @Volatile private var activeChannel: AaTlsChannel? = null
    @Volatile private var draining = false
    @Volatile private var endedByPeer = false
    private var phoneMediaAudio = false
    private val shutdownAcked = CountDownLatch(1)

    @Volatile private var micCapture: AaMicCapture? = null
    @Volatile private var audioPlayer: AaAudioPlayer? = null
    private val avAckSession = ConcurrentHashMap<Int, Int>()

    private val touchExecutor = Executors.newSingleThreadExecutor { r -> urgentThread(r, "AaSession-touch") }
    private val mediaExecutor = Executors.newSingleThreadExecutor { r -> urgentThread(r, "AaSession-media") }
    private val audioExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "AaSession-audio").apply { isDaemon = true } }

    fun attachVideoSink(sink: (timestampUs: Long, nal: ByteArray) -> Unit) {
        videoSink = sink
        cachedCodecConfig?.let { sink(0L, it) }
        cachedKeyframe?.let { sink(0L, it) }
    }

    private fun containsIdr(nal: ByteArray): Boolean {
        var i = 0
        while (i < nal.size - 4) {
            if (nal[i] == 0.toByte() && nal[i + 1] == 0.toByte() &&
                (nal[i + 2] == 1.toByte() || (nal[i + 2] == 0.toByte() && i + 3 < nal.size && nal[i + 3] == 1.toByte()))
            ) {
                val headerAt = if (nal[i + 2] == 1.toByte()) i + 3 else i + 4
                if (headerAt < nal.size && (nal[headerAt].toInt() and 0x1F) == 5) return true
                i = headerAt
            } else {
                i++
            }
        }
        return false
    }

    private fun sendAvAck(channel: AaTlsChannel, channelId: Int) {
        val session = avAckSession[channelId] ?: 0
        val ack = AaProtobuf.Writer().int(1, session).int(2, 1).build()
        runCatching { channel.sendChannelSpecific(channelId, AaFraming.MSG_AV_MEDIA_ACK, ack) }
            .onFailure { Log.w(TAG, "AV_MEDIA_ACK failed on ch$channelId: ${it.message}") }
    }

    fun sendTouch(pointers: List<Triple<Int, Int, Int>>, actionIndex: Int, action: Int) {
        val channel = activeChannel ?: return
        if (pointers.isEmpty()) return
        runCatching {
            touchExecutor.execute {
                val touchEventWriter = AaProtobuf.Writer()
                for ((x, y, pointerId) in pointers) {
                    val pointer = AaProtobuf.Writer().int(1, x).int(2, y).int(3, pointerId).build()
                    touchEventWriter.message(1, pointer)
                }
                val touchEvent = touchEventWriter
                    .int(2, actionIndex)
                    .int(3, action)
                    .build()
                val report = AaProtobuf.Writer()
                    .varint(1, System.nanoTime() / 1000)
                    .message(3, touchEvent)
                    .build()
                runCatching {
                    channel.sendChannelSpecific(AaServiceDiscovery.CHANNEL_INPUT_SOURCE, AaFraming.MSG_INPUT_REPORT, report)
                }.onFailure { Log.w(TAG, "sendTouch failed: ${it.message}") }
            }
        }
    }

    fun ping() {
        val channel = activeChannel ?: return
        runCatching { touchExecutor.execute { sendPing(channel) } }
    }

    private fun sendPing(channel: AaTlsChannel) {
        val ping = AaProtobuf.Writer().varint(1, System.currentTimeMillis() * 1000).int(2, 0).build()
        runCatching { channel.sendControlEncrypted(AaFraming.MSG_PING_REQUEST, ping) }
    }

    fun start() {
        if (!running.compareAndSet(false, true)) return
        Log.i(TAG, "Starting AA session ${config.host}:${config.port} (preview=${config.preview})")
        lastVideoFrameAt = System.currentTimeMillis()
        lastError = null
        worker = urgentThread({ run() }, "AaSession")
        active = this
        worker!!.start()
    }

    fun stop() {
        val ch = activeChannel
        draining = ch != null
        if (!running.compareAndSet(true, false)) {
            draining = false
            return
        }
        Log.i(TAG, "Stopping AA session")
        if (active === this) active = null
        Thread({
            if (ch != null) {
                val sent = runCatching {
                    val reason = AaProtobuf.Writer().int(1, 1).build()
                    ch.sendControlEncrypted(AaFraming.MSG_SHUTDOWN_REQUEST, reason)
                }.isSuccess
                if (sent) {
                    shutdownAcked.await(SHUTDOWN_ACK_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                }
                draining = false
            }
            runCatching { socket?.close() }
            socket = null
            worker?.interrupt()
            worker = null
            touchExecutor.shutdownNow()
            mediaExecutor.shutdownNow()
            audioExecutor.shutdownNow()
        }, "AaSession-stop").apply { isDaemon = true }.start()
    }

    private fun run() {
        var attempt = 0
        try {
            while (running.get() && (everEstablished || attempt < config.maxAttempts)) {
                attempt++
                Log.d(TAG, if (everEstablished) "Reconnecting AA session" else "AA attempt $attempt/${config.maxAttempts}")
                runCatching {
                    onStatus?.invoke(
                        if (everEstablished) {
                            "Reconnecting to Android Auto…"
                        } else {
                            "Connecting to Android Auto (attempt $attempt/${config.maxAttempts})…"
                        },
                    )
                }
                val ok = attemptOnce(attempt)
                if (!running.get()) return
                if (!ok) {
                    runCatching {
                        onAttemptFailed?.invoke(
                            attempt,
                            config.maxAttempts,
                            lastError ?: "No response from Android Auto",
                        )
                    }
                }
                if (everEstablished) attempt = 0
                try {
                    Thread.sleep(config.retryDelayMs)
                } catch (_: InterruptedException) {
                    return
                }
            }
            if (running.get()) {
                Log.w(TAG, "AA session gave up after $attempt attempt(s)")
                runCatching { onGaveUp?.invoke() }
            }
        } finally {
            running.set(false)
            runCatching { socket?.close() }
            socket = null
            if (active === this) active = null
            if (endedByPeer) {
                runCatching { onEnded?.invoke("closed_by_aa") }
            }
        }
    }

    private fun attemptOnce(attempt: Int): Boolean {
        return try {
            val identity = AaIdentity.load(context)
            val s = Socket().apply {
                tcpNoDelay = true
                connect(InetSocketAddress(config.host, config.port), config.connectTimeoutMs)
                soTimeout = config.readTimeoutMs
            }
            socket = s
            val input = DataInputStream(s.getInputStream())
            val output = s.getOutputStream()

            val request = AaFraming.versionRequest()
            output.write(request)
            output.flush()
            runCatching { onStatus?.invoke("Waiting for Android Auto handshake (attempt $attempt/${config.maxAttempts})…") }

            val response = readFrame(input)
            val versionId = AaFraming.controlMessageId(response.payload)
            if (versionId != AaFraming.MSG_VERSION_RESPONSE) {
                lastError = "Unexpected AA reply: $versionId"
                Log.w(TAG, lastError!!)
                return false
            }
            val major = AaFraming.u16(response.payload, 2)
            val minor = AaFraming.u16(response.payload, 4)
            val status = if (response.payload.size >= 8) AaFraming.u16(response.payload, 6) else -1
            Log.i(TAG, "AA version response $major.$minor status=$status")
            runCatching { onStatus?.invoke("Connected (AA $major.$minor) — starting TLS…") }

            val engine = identity.sslContextLeafOnly.createSSLEngine(config.host, config.port).apply {
                useClientMode = true
                enabledProtocols = arrayOf("TLSv1.2")
                beginHandshake()
            }
            handshake(engine, input, output)
            if (!running.get()) return true
            Log.i(TAG, "AA TLS established (${engine.session.protocol} ${engine.session.cipherSuite})")
            runCatching { onStatus?.invoke("TLS established — negotiating channels…") }

            val channel = AaTlsChannel(engine, input, output)
            activeChannel = channel

            val authResponse = AaProtobuf.Writer().int(1, 0).build()
            channel.sendControlPlain(AaFraming.MSG_AUTH_COMPLETE, authResponse)

            lastVideoFrameAt = System.currentTimeMillis()
            lastMessageAt = lastVideoFrameAt
            videoThisConnection = false
            isConnectionActive = true

            var index = 0
            var lastPingSentAt = System.currentTimeMillis()
            var nightSensorStarted = false
            var nightSent: Boolean? = null

            fun sendNightIfChanged() {
                val night = NightMode.current(context) ?: return
                if (night == nightSent) return
                nightSent = night
                val batch = AaProtobuf.Writer().message(10, AaProtobuf.Writer().bool(1, night).build()).build()
                runCatching { channel.sendChannelSpecific(AaServiceDiscovery.CHANNEL_SENSOR, AaFraming.MSG_SENSOR_EVENT, batch) }
            }

            while ((running.get() || draining) && (everEstablished || index < config.maxMessages)) {
                index++
                if (System.currentTimeMillis() - lastPingSentAt > 5_000) {
                    lastPingSentAt = System.currentTimeMillis()
                    sendPing(channel)
                    if (nightSensorStarted) sendNightIfChanged()
                }
                val message = channel.receiveMessage()
                lastMessageAt = System.currentTimeMillis()

                if (message.channelId != AaFraming.CHANNEL_CONTROL) {
                    val chId = AaFraming.controlMessageId(message.payload)
                    val chBody = if (message.payload.size >= 2) message.payload.copyOfRange(2, message.payload.size) else ByteArray(0)
                    when {
                        chId == AaFraming.MSG_CHANNEL_OPEN_REQUEST -> {
                            val responseMsg = AaProtobuf.Writer().int(1, 0).build()
                            channel.sendChannelControl(message.channelId, AaFraming.MSG_CHANNEL_OPEN_RESPONSE, responseMsg)
                        }
                        chId == AaFraming.MSG_MEDIA_SETUP -> {
                            val maxUnacked = when (message.channelId) {
                                AaServiceDiscovery.CHANNEL_MEDIA_SINK_VIDEO -> 10
                                AaServiceDiscovery.CHANNEL_MEDIA_SOURCE_MICROPHONE -> 1
                                else -> 16
                            }
                            val setupCfg = AaProtobuf.Writer()
                                .int(1, 2)
                                .int(2, maxUnacked)
                                .int(3, 0)
                                .build()
                            val responseId = if (message.channelId == AaServiceDiscovery.CHANNEL_MEDIA_SOURCE_MICROPHONE) {
                                AaFraming.MSG_MEDIA_SETUP
                            } else {
                                AaFraming.MSG_MEDIA_CONFIG
                            }
                            channel.sendChannelSpecific(message.channelId, responseId, setupCfg)
                            if (message.channelId == AaServiceDiscovery.CHANNEL_MEDIA_SINK_VIDEO) {
                                val focus = AaProtobuf.Writer().int(1, 1).bool(2, false).build()
                                channel.sendChannelSpecific(message.channelId, AaFraming.MSG_MEDIA_VIDEO_FOCUS_NOTIFICATION, focus)
                            }
                        }
                        chId == AaFraming.MSG_MEDIA_START &&
                            (message.channelId == AaServiceDiscovery.CHANNEL_MEDIA_SINK_VIDEO ||
                                message.channelId == AaServiceDiscovery.CHANNEL_MEDIA_SINK_MEDIA_AUDIO) -> {
                            val mediaSession = AaProtobuf.parse(chBody).firstOrNull { it.number == 1 }?.varint?.toInt() ?: 0
                            avAckSession[message.channelId] = mediaSession
                            Log.d(TAG, "MEDIA_START on ${AaFraming.channelName(message.channelId)} session=$mediaSession")
                        }
                        chId == AaFraming.MSG_MEDIA_DATA && message.channelId == AaServiceDiscovery.CHANNEL_MEDIA_SINK_VIDEO -> {
                            if (chBody.size > 8) {
                                var ts = 0L
                                for (i in 0 until 8) ts = (ts shl 8) or (chBody[i].toLong() and 0xFF)
                                val frame = chBody.copyOfRange(8, chBody.size)
                                if (containsIdr(frame)) cachedKeyframe = frame
                                lastVideoFrameAt = System.currentTimeMillis()
                                everEstablished = true
                                hasReceivedVideo = true
                                videoThisConnection = true
                                videoFrames++
                                mediaExecutor.execute { videoSink?.invoke(ts, frame) }
                            }
                            sendAvAck(channel, message.channelId)
                        }
                        chId == AaFraming.MSG_MEDIA_CODEC_CONFIG && message.channelId == AaServiceDiscovery.CHANNEL_MEDIA_SINK_VIDEO -> {
                            Log.d(TAG, "RX video codec config (${chBody.size}B)")
                            everEstablished = true
                            if (chBody.isNotEmpty()) {
                                cachedCodecConfig = chBody
                                mediaExecutor.execute { videoSink?.invoke(0L, chBody) }
                            }
                            sendAvAck(channel, message.channelId)
                        }
                        message.channelId == AaServiceDiscovery.CHANNEL_MEDIA_SINK_MEDIA_AUDIO &&
                            (chId == AaFraming.MSG_MEDIA_CODEC_CONFIG || chId == AaFraming.MSG_MEDIA_DATA) -> {
                            if (phoneMediaAudio) {
                                // Phone plays music/navigation directly; ack system audio buffer.
                            } else if (chId == AaFraming.MSG_MEDIA_CODEC_CONFIG) {
                                if (chBody.isNotEmpty()) {
                                    val player = audioPlayer
                                        ?: AaAudioPlayer(context, 48_000, 2, config.preview).also { audioPlayer = it }
                                    audioExecutor.execute { player.setCodecConfig(chBody) }
                                }
                            } else if (chBody.size > 8) {
                                val aac = chBody.copyOfRange(8, chBody.size)
                                audioExecutor.execute { audioPlayer?.feed(aac) }
                            }
                            sendAvAck(channel, message.channelId)
                        }
                        chId == AaFraming.MSG_MEDIA_VIDEO_FOCUS_REQUEST -> {
                            val fields = AaProtobuf.parse(chBody)
                            val mode = fields.firstOrNull { it.number == 2 }?.varint
                            val reason = fields.firstOrNull { it.number == 3 }?.varint
                            if (mode == 2L && reason != 1L && videoThisConnection) {
                                Log.i(TAG, "AA requested NATIVE video focus -- closing session")
                                endedByPeer = true
                                stop()
                            } else {
                                val focus = AaProtobuf.Writer().int(1, 1).bool(2, false).build()
                                channel.sendChannelSpecific(message.channelId, AaFraming.MSG_MEDIA_VIDEO_FOCUS_NOTIFICATION, focus)
                            }
                        }
                        chId == AaFraming.MSG_MEDIA_MICROPHONE_REQUEST &&
                            message.channelId == AaServiceDiscovery.CHANNEL_MEDIA_SOURCE_MICROPHONE -> {
                            val open = AaProtobuf.parse(chBody).firstOrNull { it.number == 1 }?.varint == 1L
                            val micResp = AaProtobuf.Writer().int(1, 0).int(2, 0).build()
                            channel.sendChannelSpecific(message.channelId, AaFraming.MSG_MEDIA_MICROPHONE_REQUEST, micResp)
                            if (open) {
                                micCapture?.stop()
                                micCapture = AaMicCapture(context) { pcm ->
                                    val payload = ByteArray(8 + pcm.size)
                                    var ts = System.nanoTime() / 1000
                                    for (i in 7 downTo 0) {
                                        payload[i] = (ts and 0xFF).toByte()
                                        ts = ts shr 8
                                    }
                                    pcm.copyInto(payload, 8)
                                    runCatching {
                                        channel.sendChannelSpecific(message.channelId, AaFraming.MSG_MEDIA_DATA, payload)
                                    }
                                }.also { it.start() }
                            } else {
                                micCapture?.stop()
                                micCapture = null
                            }
                        }
                        chId == AaFraming.MSG_INPUT_BINDING_REQUEST &&
                            message.channelId == AaServiceDiscovery.CHANNEL_INPUT_SOURCE -> {
                            channel.sendChannelSpecific(
                                message.channelId,
                                AaFraming.MSG_INPUT_BINDING_RESPONSE,
                                AaProtobuf.Writer().int(1, 0).build(),
                            )
                        }
                        chId == AaFraming.MSG_SENSOR_REQUEST &&
                            message.channelId == AaServiceDiscovery.CHANNEL_SENSOR -> {
                            val sensorType = AaProtobuf.parse(chBody).firstOrNull { it.number == 1 }?.varint?.toInt()
                            Log.d(TAG, "RX SENSOR_REQUEST type=$sensorType")
                            channel.sendChannelSpecific(
                                message.channelId,
                                AaFraming.MSG_SENSOR_RESPONSE,
                                AaProtobuf.Writer().int(1, 0).build(),
                            )
                            when (sensorType) {
                                AaServiceDiscovery.SENSOR_NIGHT_MODE -> {
                                    nightSensorStarted = true
                                    sendNightIfChanged()
                                }
                                AaServiceDiscovery.SENSOR_DRIVING_STATUS_DATA -> {
                                    Log.i(TAG, "TX SENSOR_EVENT driving=unrestricted")
                                    channel.sendChannelSpecific(message.channelId, AaFraming.MSG_SENSOR_EVENT, DRIVING_UNRESTRICTED)
                                }
                                AaServiceDiscovery.SENSOR_PARKING_BRAKE -> {
                                    Log.i(TAG, "TX SENSOR_EVENT parking_brake=true")
                                    channel.sendChannelSpecific(message.channelId, AaFraming.MSG_SENSOR_EVENT, PARKING_BRAKE_ENGAGED)
                                }
                                AaServiceDiscovery.SENSOR_GEAR -> {
                                    Log.i(TAG, "TX SENSOR_EVENT gear=park")
                                    channel.sendChannelSpecific(message.channelId, AaFraming.MSG_SENSOR_EVENT, GEAR_PARK)
                                }
                            }
                        }
                    }
                    continue
                }

                val id = AaFraming.controlMessageId(message.payload)
                val body = if (message.payload.size >= 2) message.payload.copyOfRange(2, message.payload.size) else ByteArray(0)
                when (id) {
                    AaFraming.MSG_SERVICE_DISCOVERY_REQUEST -> {
                        runCatching { onEstablished?.invoke() }
                        val discoveryConfig = AaServiceDiscovery.configFromSettings(
                            context,
                            preview = config.preview,
                            previewCarSim = config.previewCarSim,
                        )
                        phoneMediaAudio = discoveryConfig.phoneMediaAudio
                        val respBytes = AaServiceDiscovery.build(discoveryConfig)
                        Log.i(TAG, "Service discovery: ${AaServiceDiscovery.describe(discoveryConfig)}")
                        runCatching {
                            onStatus?.invoke("Negotiating ${discoveryConfig.resolution.width}×${discoveryConfig.resolution.height} video…")
                        }
                        channel.sendControlEncrypted(AaFraming.MSG_SERVICE_DISCOVERY_RESPONSE, respBytes)
                    }
                    AaFraming.MSG_PING_REQUEST -> channel.sendControlEncrypted(AaFraming.MSG_PING_RESPONSE, body)
                    AaFraming.MSG_SHUTDOWN_REQUEST -> {
                        Log.i(TAG, "AA sent SHUTDOWN_REQUEST -- exiting session")
                        channel.sendControlEncrypted(AaFraming.MSG_SHUTDOWN_RESPONSE, ByteArray(0))
                        endedByPeer = true
                        running.set(false)
                    }
                    AaFraming.MSG_SHUTDOWN_RESPONSE -> {
                        draining = false
                        shutdownAcked.countDown()
                    }
                    AaFraming.MSG_AUDIO_FOCUS_REQUEST -> {
                        val requestType = AaProtobuf.parse(body).firstOrNull { it.number == 1 }?.varint
                        val focusState = if (requestType == 4L) 3 else 1
                        channel.sendControlEncrypted(
                            AaFraming.MSG_AUDIO_FOCUS_NOTIFICATION,
                            AaProtobuf.Writer().int(1, focusState).build(),
                        )
                    }
                    AaFraming.MSG_NAV_FOCUS_REQUEST -> {
                        channel.sendControlEncrypted(
                            AaFraming.MSG_NAV_FOCUS_NOTIFICATION,
                            AaProtobuf.Writer().int(1, 2).build(),
                        )
                    }
                }
            }
            true
        } catch (e: Exception) {
            lastError = "${e.javaClass.simpleName}: ${e.message}"
            if (running.get()) Log.w(TAG, "AA session attempt failed: $lastError")
            false
        } finally {
            isConnectionActive = false
            activeChannel = null
            cachedCodecConfig = null
            cachedKeyframe = null
            micCapture?.stop()
            micCapture = null
            audioPlayer?.stop()
            audioPlayer = null
            runCatching { socket?.close() }
            socket = null
        }
    }

    private fun handshake(engine: SSLEngine, input: DataInputStream, output: OutputStream) {
        val app = ByteBuffer.allocate(engine.session.applicationBufferSize)
        val netOut = ByteBuffer.allocate(engine.session.packetBufferSize)
        val empty = ByteBuffer.allocate(0)
        var pending = ByteArray(0)

        fun send(record: ByteArray) {
            if (record.isEmpty()) return
            output.write(AaFraming.controlMessage(AaFraming.MSG_ENCAPSULATED_SSL, record))
            output.flush()
        }

        fun nextRecord(): ByteArray {
            while (true) {
                val frame = readFrame(input)
                val id = AaFraming.controlMessageId(frame.payload)
                if (id == AaFraming.MSG_ENCAPSULATED_SSL) {
                    return frame.payload.copyOfRange(2, frame.payload.size)
                }
            }
        }

        var rounds = 0
        while (running.get() && rounds++ < 120) {
            when (engine.handshakeStatus) {
                SSLEngineResult.HandshakeStatus.NEED_TASK -> engine.delegatedTask?.run()
                SSLEngineResult.HandshakeStatus.NEED_WRAP -> {
                    netOut.clear()
                    engine.wrap(empty, netOut)
                    netOut.flip()
                    val record = ByteArray(netOut.remaining())
                    netOut.get(record)
                    send(record)
                }
                SSLEngineResult.HandshakeStatus.NEED_UNWRAP -> {
                    var progressed = false
                    while (true) {
                        if (pending.isEmpty()) pending = nextRecord()
                        val buf = ByteBuffer.wrap(pending)
                        app.clear()
                        val result = engine.unwrap(buf, app)
                        val consumed = buf.position()
                        if (consumed > 0) {
                            pending = pending.copyOfRange(consumed, pending.size)
                            progressed = true
                        }
                        if (result.status == SSLEngineResult.Status.BUFFER_UNDERFLOW) {
                            pending += nextRecord()
                            continue
                        }
                        if (result.status == SSLEngineResult.Status.CLOSED) {
                            throw SSLException("TLS engine closed during handshake")
                        }
                        if (engine.handshakeStatus != SSLEngineResult.HandshakeStatus.NEED_UNWRAP) break
                        if (consumed == 0 && pending.isNotEmpty()) break
                    }
                    if (!progressed && pending.isEmpty()) {
                        throw SSLException("TLS handshake stalled")
                    }
                }
                SSLEngineResult.HandshakeStatus.FINISHED,
                SSLEngineResult.HandshakeStatus.NOT_HANDSHAKING,
                null,
                -> return
            }
        }
        throw SSLException("TLS handshake exceeded $rounds rounds")
    }

    private fun readFrame(input: DataInputStream): AaFraming.Frame {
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

    private fun urgentThread(r: Runnable, name: String) = Thread({
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
        r.run()
    }, name).apply { isDaemon = true }
}
