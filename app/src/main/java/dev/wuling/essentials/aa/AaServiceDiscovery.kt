package dev.wuling.essentials.aa

import android.content.Context

/**
 * Builds Android Auto's ServiceDiscoveryResponse and negotiates video/audio/touch capabilities.
 *
 * Adapted from alimorgaan/AA-Bridge (GPL-3.0); field numbers match opencardev/aasdk aap_protobuf.
 */
object AaServiceDiscovery {
    enum class AaResolution(
        val protocolValue: Int,
        val width: Int,
        val height: Int,
        val h264BpAllowed: Boolean,
    ) {
        R800X480(1, 800, 480, true),
        R1280X720(2, 1280, 720, true),
        R1920X1080(3, 1920, 1080, true),
        R2560X1440(4, 2560, 1440, false),
        R3840X2160(5, 3840, 2160, false),
        R720X1280(6, 720, 1280, true),
        R1080X1920(7, 1080, 1920, true),
        R1440X2560(8, 1440, 2560, false),
        R2160X3840(9, 2160, 3840, false),
    }

    const val FPS_60 = 1
    const val FPS_30 = 2

    const val CODEC_AUDIO_PCM = 1
    const val CODEC_AUDIO_AAC_LC = 2
    const val CODEC_VIDEO_H264_BP = 3

    const val AUDIO_STREAM_SYSTEM = 2
    const val AUDIO_STREAM_MEDIA = 3

    const val DRIVER_POSITION_LEFT = 0

    const val SENSOR_LOCATION = 1
    const val SENSOR_PARKING_BRAKE = 7
    const val SENSOR_GEAR = 8
    const val SENSOR_NIGHT_MODE = 10
    const val SENSOR_DRIVING_STATUS_DATA = 13

    const val CHANNEL_SENSOR = 1
    const val CHANNEL_MEDIA_SINK_VIDEO = 3
    const val CHANNEL_MEDIA_SINK_MEDIA_AUDIO = 4
    const val CHANNEL_INPUT_SOURCE = 8
    const val CHANNEL_MEDIA_SOURCE_MICROPHONE = 9
    const val CHANNEL_MEDIA_PLAYBACK_STATUS = 13
    const val CHANNEL_PHONE_STATUS = 14
    const val CHANNEL_MEDIA_BROWSER = 15
    const val CHANNEL_VENDOR_EXTENSION = 16
    const val CHANNEL_GENERIC_NOTIFICATION = 17
    const val CHANNEL_WIFI_PROJECTION = 18

    const val DEFAULT_CAR_WIDTH = 960
    const val DEFAULT_CAR_HEIGHT = 1280

    private const val ASPECT_EPSILON = 0.01f

    data class Config(
        val resolution: AaResolution = AaResolution.R1920X1080,
        val frameRate: Int = FPS_30,
        val density: Int = 160,
        val touchWidth: Int = 1920,
        val touchHeight: Int = 720,
        val widthMargin: Int = 0,
        val heightMargin: Int = 0,
        val displayName: String = "Wuling Essentials",
        val driverPosition: Int = DRIVER_POSITION_LEFT,
        val phoneMediaAudio: Boolean = true,
    )

    fun choosePreviewResolution(screenWidth: Int, screenHeight: Int, downscale720p: Boolean): AaResolution {
        val portrait = screenHeight >= screenWidth
        val defaultRes = if (downscale720p) {
            if (portrait) AaResolution.R720X1280 else AaResolution.R1280X720
        } else {
            if (portrait) AaResolution.R1080X1920 else AaResolution.R1920X1080
        }
        if (downscale720p) return defaultRes
        val candidates = AaResolution.values().filter { it.h264BpAllowed && (it.height > it.width) == portrait }
        return candidates.minByOrNull {
            kotlin.math.abs(it.width * it.height - screenWidth * screenHeight)
        } ?: defaultRes
    }

    fun previewDensity(resolution: AaResolution, screenWidth: Int, screenHeight: Int, densityDpi: Int): Int {
        if (screenWidth <= 0 || screenHeight <= 0 || densityDpi <= 0) return 160
        val scale = minOf(
            screenWidth.toFloat() / resolution.width,
            screenHeight.toFloat() / resolution.height,
        ).coerceAtLeast(1f)
        return (densityDpi / scale).toInt().coerceIn(120, 420)
    }

    fun buildCarSimConfig(
        orientation: AaSettings.CarOrientation,
        downscale720p: Boolean,
        fitMode: AaSettings.FitMode,
        safeInsets: AaSettings.SafeInsets,
        configuredDpi: Int,
        frameRateFps: Int,
        phoneMediaAudio: Boolean,
        carWidth: Int = DEFAULT_CAR_WIDTH,
        carHeight: Int = DEFAULT_CAR_HEIGHT,
    ): Config {
        val simW = if (carWidth > 0) carWidth else DEFAULT_CAR_WIDTH
        val simH = if (carHeight > 0) carHeight else DEFAULT_CAR_HEIGHT
        val portrait = when (orientation) {
            AaSettings.CarOrientation.PORTRAIT -> true
            AaSettings.CarOrientation.LANDSCAPE -> false
            AaSettings.CarOrientation.AUTO -> simH > simW
        }
        val resolution = if (downscale720p) {
            if (portrait) AaResolution.R720X1280 else AaResolution.R1280X720
        } else {
            if (portrait) AaResolution.R1080X1920 else AaResolution.R1920X1080
        }
        val frameRate = if (frameRateFps >= 60) FPS_60 else FPS_30
        val (widthMargin, heightMargin) = if (fitMode == AaSettings.FitMode.AUTO_CROP) {
            val (topInset, bottomInset) = AaSettings.computeSafeInsetsPx(safeInsets, simW, simH)
            val usableHeight = (simH - topInset - bottomInset).coerceAtLeast(1)
            autoMargin(resolution, simW, usableHeight)
        } else {
            0 to 0
        }
        val touchWidth = (resolution.width - widthMargin).coerceAtLeast(1)
        val touchHeight = (resolution.height - heightMargin).coerceAtLeast(1)
        val rawDensity = if (configuredDpi > 0) configuredDpi else AaSettings.computeAutoDpi(resolution.width, resolution.height)
        val density = AaSettings.clampDpiForViewport(rawDensity, touchWidth, touchHeight)
        return Config(
            resolution = resolution,
            frameRate = frameRate,
            density = density,
            touchWidth = touchWidth,
            touchHeight = touchHeight,
            widthMargin = widthMargin,
            heightMargin = heightMargin,
            phoneMediaAudio = phoneMediaAudio,
        )
    }

    fun configFromSettings(context: Context, preview: Boolean = false, previewCarSim: Boolean = false): Config {
        if (preview && previewCarSim) {
            return buildCarSimConfig(
                orientation = AaSettings.orientation(context),
                downscale720p = AaSettings.downscale720p(context),
                fitMode = AaSettings.fitMode(context),
                safeInsets = AaSettings.safeInsets(context),
                configuredDpi = AaSettings.configuredDpi(context),
                frameRateFps = AaSettings.frameRate(context),
                phoneMediaAudio = AaSettings.audioRoute(context) == AaSettings.AudioRoute.PHONE_DIRECT,
                carWidth = AaSettings.carWidth,
                carHeight = AaSettings.carHeight,
            )
        }
        val metrics = context.resources.displayMetrics
        val downscale720p = AaSettings.downscale720p(context)
        val portrait = if (preview) {
            metrics.heightPixels >= metrics.widthPixels
        } else {
            when (AaSettings.orientation(context)) {
                AaSettings.CarOrientation.PORTRAIT -> true
                AaSettings.CarOrientation.LANDSCAPE -> false
                AaSettings.CarOrientation.AUTO -> AaSettings.carIsPortrait ?: false
            }
        }
        val defaultRes = if (downscale720p) {
            if (portrait) AaResolution.R720X1280 else AaResolution.R1280X720
        } else {
            if (portrait) AaResolution.R1080X1920 else AaResolution.R1920X1080
        }
        val resolution = if (preview) {
            choosePreviewResolution(metrics.widthPixels, metrics.heightPixels, downscale720p)
        } else {
            defaultRes
        }
        val frameRate = if (AaSettings.frameRate(context) >= 60) FPS_60 else FPS_30
        val (widthMargin, heightMargin) = if (!preview && AaSettings.fitMode(context) == AaSettings.FitMode.AUTO_CROP) {
            val (topInset, bottomInset) = AaSettings.safeInsetsPx(context, AaSettings.carWidth, AaSettings.carHeight)
            val usableHeight = (AaSettings.carHeight - topInset - bottomInset).coerceAtLeast(1)
            autoMargin(resolution, AaSettings.carWidth, usableHeight)
        } else {
            0 to 0
        }
        val touchWidth = (resolution.width - widthMargin).coerceAtLeast(1)
        val touchHeight = (resolution.height - heightMargin).coerceAtLeast(1)
        val density = if (preview) {
            if (AaSettings.configuredDpi(context) == 0) {
                previewDensity(resolution, metrics.widthPixels, metrics.heightPixels, metrics.densityDpi)
            } else {
                AaSettings.effectiveDpi(context, resolution.width, resolution.height)
            }
        } else {
            val rawDensity = AaSettings.effectiveDpi(context, resolution.width, resolution.height)
            AaSettings.clampDpiForViewport(rawDensity, touchWidth, touchHeight)
        }
        return Config(
            resolution = resolution,
            frameRate = frameRate,
            density = density,
            touchWidth = touchWidth,
            touchHeight = touchHeight,
            widthMargin = widthMargin,
            heightMargin = heightMargin,
            phoneMediaAudio = AaSettings.audioRoute(context) == AaSettings.AudioRoute.PHONE_DIRECT,
        )
    }

    fun autoMargin(resolution: AaResolution, carWidth: Int, carHeight: Int): Pair<Int, Int> {
        if (carWidth <= 0 || carHeight <= 0) return 0 to 0
        val carAspect = carWidth.toFloat() / carHeight
        val resAspect = resolution.width.toFloat() / resolution.height
        val (rawWidth, rawHeight) = when {
            resAspect > carAspect + ASPECT_EPSILON -> {
                val desiredWidth = (resolution.height * carAspect).toInt()
                (resolution.width - desiredWidth).coerceAtLeast(0) to 0
            }
            resAspect < carAspect - ASPECT_EPSILON -> {
                val desiredHeight = (resolution.width / carAspect).toInt()
                0 to (resolution.height - desiredHeight).coerceAtLeast(0)
            }
            else -> 0 to 0
        }
        val maxWidth = (resolution.width - 64).coerceAtLeast(0)
        val maxHeight = (resolution.height - 64).coerceAtLeast(0)
        val clampedW = rawWidth.coerceIn(0, maxWidth) and 1.inv()
        val clampedH = rawHeight.coerceIn(0, maxHeight) and 1.inv()
        return clampedW to clampedH
    }

    fun build(config: Config = Config()): ByteArray {
        val videoConfig = AaProtobuf.Writer()
            .int(1, config.resolution.protocolValue)
            .int(2, config.frameRate)
            .int(3, config.widthMargin)
            .int(4, config.heightMargin)
            .int(5, config.density)
            .int(10, CODEC_VIDEO_H264_BP)
            .build()

        val mediaSink = AaProtobuf.Writer()
            .int(1, CODEC_VIDEO_H264_BP)
            .bool(5, true)
            .message(4, videoConfig)
            .build()

        val touchscreen = AaProtobuf.Writer()
            .int(1, config.touchWidth)
            .int(2, config.touchHeight)
            .build()

        val inputSource = AaProtobuf.Writer()
            .message(2, touchscreen)
            .build()

        val audioConfig = AaProtobuf.Writer()
            .int(1, if (config.phoneMediaAudio) 16_000 else 48_000)
            .int(2, 16)
            .int(3, if (config.phoneMediaAudio) 1 else 2)
            .build()

        val audioSink = AaProtobuf.Writer()
            .int(1, if (config.phoneMediaAudio) CODEC_AUDIO_PCM else CODEC_AUDIO_AAC_LC)
            .int(2, if (config.phoneMediaAudio) AUDIO_STREAM_SYSTEM else AUDIO_STREAM_MEDIA)
            .message(3, audioConfig)
            .build()

        val audioService = AaProtobuf.Writer()
            .int(1, CHANNEL_MEDIA_SINK_MEDIA_AUDIO)
            .message(3, audioSink)
            .build()

        val videoService = AaProtobuf.Writer()
            .int(1, CHANNEL_MEDIA_SINK_VIDEO)
            .message(3, mediaSink)
            .build()

        val inputService = AaProtobuf.Writer()
            .int(1, CHANNEL_INPUT_SOURCE)
            .message(4, inputSource)
            .build()

        val ping = AaProtobuf.Writer()
            .int(1, 3000)
            .int(2, 1000)
            .int(3, 200)
            .int(4, 5)
            .build()
        val connectionConfig = AaProtobuf.Writer()
            .message(1, ping)
            .build()

        val headUnitInfo = AaProtobuf.Writer()
            .string(1, "Wuling Essentials")
            .string(2, "QingLink")
            .string(3, "2026")
            .string(4, "wuling-essentials")
            .string(5, "Wuling Essentials")
            .string(6, "QingLink")
            .string(7, "1")
            .string(8, "0.5.0")
            .build()

        val sensorService = AaProtobuf.Writer()
            .int(1, CHANNEL_SENSOR)
            .message(
                2,
                AaProtobuf.Writer()
                    .message(1, AaProtobuf.Writer().int(1, SENSOR_DRIVING_STATUS_DATA).build())
                    .message(1, AaProtobuf.Writer().int(1, SENSOR_PARKING_BRAKE).build())
                    .message(1, AaProtobuf.Writer().int(1, SENSOR_GEAR).build())
                    .message(1, AaProtobuf.Writer().int(1, SENSOR_NIGHT_MODE).build())
                    .build(),
            )
            .build()

        val micAudioConfig = AaProtobuf.Writer()
            .int(1, 16_000)
            .int(2, 16)
            .int(3, 1)
            .build()
        val micService = AaProtobuf.Writer()
            .int(1, CODEC_AUDIO_PCM)
            .message(2, micAudioConfig)
            .build()
        val microphoneService = AaProtobuf.Writer()
            .int(1, CHANNEL_MEDIA_SOURCE_MICROPHONE)
            .message(5, micService)
            .build()

        val emptyServiceExtra = listOf(
            CHANNEL_MEDIA_PLAYBACK_STATUS to 9,
            CHANNEL_PHONE_STATUS to 10,
            CHANNEL_MEDIA_BROWSER to 11,
            CHANNEL_GENERIC_NOTIFICATION to 13,
            CHANNEL_WIFI_PROJECTION to 14,
        ).map { (channel, field) ->
            AaProtobuf.Writer()
                .int(1, channel)
                .message(field, ByteArray(0))
                .build()
        }

        val vendorExtension = AaProtobuf.Writer()
            .string(1, config.displayName)
            .build()
        val vendorService = AaProtobuf.Writer()
            .int(1, CHANNEL_VENDOR_EXTENSION)
            .message(12, vendorExtension)
            .build()

        val builder = AaProtobuf.Writer()
            .message(1, videoService)
            .message(1, audioService)
            .message(1, inputService)
            .message(1, sensorService)
            .message(1, microphoneService)
        emptyServiceExtra.forEach { builder.message(1, it) }
        return builder
            .message(1, vendorService)
            .int(6, config.driverPosition)
            .string(14, config.displayName)
            .bool(15, false)
            .message(16, connectionConfig)
            .message(17, headUnitInfo)
            .build()
    }

    fun describe(config: Config = Config()): String =
        "video=${config.resolution.width}x${config.resolution.height}" +
            "@${if (config.frameRate == FPS_60) 60 else 30}fps density=${config.density} " +
            "margin=${config.widthMargin}x${config.heightMargin} touch=${config.touchWidth}x${config.touchHeight} " +
            "audio=${if (config.phoneMediaAudio) "phone" else "aa-media"}"
}
