package dev.wuling.essentials.aa

import dev.wuling.essentials.aa.AaServiceDiscovery.AaResolution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AaServiceDiscoveryTest {
    @Test
    fun `portrait 960x1280 car crops height off 720x1280 resolution`() {
        val (widthMargin, heightMargin) = AaServiceDiscovery.autoMargin(
            AaResolution.R720X1280,
            carWidth = 960,
            carHeight = 1280,
        )
        assertEquals(0, widthMargin)
        assertEquals(320, heightMargin)
    }

    @Test
    fun `wide 1920x720 car crops height off 1920x1080 resolution`() {
        val (widthMargin, heightMargin) = AaServiceDiscovery.autoMargin(
            AaResolution.R1920X1080,
            carWidth = 1920,
            carHeight = 720,
        )
        assertEquals(0, widthMargin)
        assertEquals(360, heightMargin)
    }

    @Test
    fun `exact 1280x720 aspect match needs no crop`() {
        val (widthMargin, heightMargin) = AaServiceDiscovery.autoMargin(
            AaResolution.R1280X720,
            carWidth = 1280,
            carHeight = 720,
        )
        assertEquals(0, widthMargin)
        assertEquals(0, heightMargin)
    }

    @Test
    fun `build produces expected service channels and parses cleanly`() {
        val payload = AaServiceDiscovery.build(AaServiceDiscovery.Config())
        assertTrue(payload.isNotEmpty())
        val topFields = AaProtobuf.parse(payload)
        val channelIds = topFields.filter { it.number == 1 }.mapNotNull { field ->
            AaProtobuf.parse(field.bytes!!).firstOrNull { it.number == 1 }?.varint?.toInt()
        }
        assertTrue(AaServiceDiscovery.CHANNEL_MEDIA_SINK_VIDEO in channelIds)
        assertTrue(AaServiceDiscovery.CHANNEL_MEDIA_SINK_MEDIA_AUDIO in channelIds)
        assertTrue(AaServiceDiscovery.CHANNEL_INPUT_SOURCE in channelIds)
        assertTrue(AaServiceDiscovery.CHANNEL_SENSOR in channelIds)
        assertTrue(AaServiceDiscovery.CHANNEL_MEDIA_SOURCE_MICROPHONE in channelIds)
    }

    @Test
    fun `portrait QHD phone caps preview resolution to 1080x1920 for H264 BP`() {
        val chosen = AaServiceDiscovery.choosePreviewResolution(1440, 3120, downscale720p = false)
        assertEquals(AaResolution.R1080X1920, chosen)
        assertTrue(chosen.h264BpAllowed)
    }

    @Test
    fun `landscape QHD phone caps preview resolution to 1920x1080`() {
        val chosen = AaServiceDiscovery.choosePreviewResolution(3120, 1440, downscale720p = false)
        assertEquals(AaResolution.R1920X1080, chosen)
    }

    @Test
    fun `720p downscale selects 720x1280 in portrait`() {
        val chosen = AaServiceDiscovery.choosePreviewResolution(1440, 3120, downscale720p = true)
        assertEquals(AaResolution.R720X1280, chosen)
    }

    @Test
    fun `preview density scales QHD dpi cleanly within 120 to 420`() {
        val dpi = AaServiceDiscovery.previewDensity(AaResolution.R1080X1920, 1440, 3120, 600)
        assertEquals(420, dpi)
    }

    @Test
    fun `sensor service omits unbacked location and advertises driving status and vehicle state sensors`() {
        val topFields = AaProtobuf.parse(AaServiceDiscovery.build())
        val sensorService = topFields
            .filter { it.number == 1 }
            .map { AaProtobuf.parse(it.bytes!!) }
            .first { svc -> svc.first { it.number == 1 }.varint == AaServiceDiscovery.CHANNEL_SENSOR.toLong() }
        val sensorSource = AaProtobuf.parse(sensorService.first { it.number == 2 }.bytes!!)
        val advertisedTypes = sensorSource
            .filter { it.number == 1 }
            .map { AaProtobuf.parse(it.bytes!!).first { f -> f.number == 1 }.varint.toInt() }

        assertEquals(
            listOf(
                AaServiceDiscovery.SENSOR_DRIVING_STATUS_DATA,
                AaServiceDiscovery.SENSOR_PARKING_BRAKE,
                AaServiceDiscovery.SENSOR_GEAR,
                AaServiceDiscovery.SENSOR_NIGHT_MODE,
            ),
            advertisedTypes,
        )
        assertFalse(AaServiceDiscovery.SENSOR_LOCATION in advertisedTypes)
    }

    @Test
    fun `audio sink switches between phone-direct system PCM and AA media AAC`() {
        fun parseAudio(phoneMediaAudio: Boolean): Pair<List<AaProtobuf.Field>, List<AaProtobuf.Field>> {
            val topFields = AaProtobuf.parse(
                AaServiceDiscovery.build(AaServiceDiscovery.Config(phoneMediaAudio = phoneMediaAudio)),
            )
            val audioService = topFields
                .filter { it.number == 1 }
                .map { AaProtobuf.parse(it.bytes!!) }
                .first { svc -> svc.first { it.number == 1 }.varint == AaServiceDiscovery.CHANNEL_MEDIA_SINK_MEDIA_AUDIO.toLong() }
            val audioSink = AaProtobuf.parse(audioService.first { it.number == 3 }.bytes!!)
            val audioCfg = AaProtobuf.parse(audioSink.first { it.number == 3 }.bytes!!)
            return audioSink to audioCfg
        }

        val (directSink, directCfg) = parseAudio(true)
        assertEquals(AaServiceDiscovery.CODEC_AUDIO_PCM.toLong(), directSink.first { it.number == 1 }.varint)
        assertEquals(AaServiceDiscovery.AUDIO_STREAM_SYSTEM.toLong(), directSink.first { it.number == 2 }.varint)
        assertEquals(16_000L, directCfg.first { it.number == 1 }.varint)
        assertEquals(16L, directCfg.first { it.number == 2 }.varint)
        assertEquals(1L, directCfg.first { it.number == 3 }.varint)

        val (aacSink, aacCfg) = parseAudio(false)
        assertEquals(AaServiceDiscovery.CODEC_AUDIO_AAC_LC.toLong(), aacSink.first { it.number == 1 }.varint)
        assertEquals(AaServiceDiscovery.AUDIO_STREAM_MEDIA.toLong(), aacSink.first { it.number == 2 }.varint)
        assertEquals(48_000L, aacCfg.first { it.number == 1 }.varint)
        assertEquals(16L, aacCfg.first { it.number == 2 }.varint)
        assertEquals(2L, aacCfg.first { it.number == 3 }.varint)
    }

    @Test
    fun `car sim config matches Almaz RS safe geometry and honors manual DPI and 720p downscale`() {
        val defaultSim = AaServiceDiscovery.buildCarSimConfig(
            orientation = AaSettings.CarOrientation.AUTO,
            downscale720p = false,
            fitMode = AaSettings.FitMode.AUTO_CROP,
            safeInsets = AaSettings.SafeInsets.AUTO,
            configuredDpi = 0,
            frameRateFps = 30,
            phoneMediaAudio = true,
        )
        assertEquals(AaResolution.R1080X1920, defaultSim.resolution)
        assertEquals(180, defaultSim.density)
        assertEquals(0, defaultSim.widthMargin)
        assertEquals(722, defaultSim.heightMargin)
        assertEquals(1080, defaultSim.touchWidth)
        assertEquals(1198, defaultSim.touchHeight)
        assertTrue(defaultSim.phoneMediaAudio)

        val custom720 = AaServiceDiscovery.buildCarSimConfig(
            orientation = AaSettings.CarOrientation.AUTO,
            downscale720p = true,
            fitMode = AaSettings.FitMode.AUTO_CROP,
            safeInsets = AaSettings.SafeInsets.AUTO,
            configuredDpi = 0,
            frameRateFps = 30,
            phoneMediaAudio = true,
        )
        assertEquals(AaResolution.R720X1280, custom720.resolution)
        assertEquals(140, custom720.density)

        val manual = AaServiceDiscovery.buildCarSimConfig(
            orientation = AaSettings.CarOrientation.AUTO,
            downscale720p = false,
            fitMode = AaSettings.FitMode.FIT,
            safeInsets = AaSettings.SafeInsets.NONE,
            configuredDpi = 160,
            frameRateFps = 60,
            phoneMediaAudio = false,
        )
        assertEquals(160, manual.density)
        assertEquals(0, manual.heightMargin)
        assertEquals(AaServiceDiscovery.FPS_60, manual.frameRate)
        assertFalse(manual.phoneMediaAudio)
    }

    @Test
    fun `portrait car config clamps oversized DPI for keyboard while preserving safe portrait and landscape DPI`() {
        fun simWith(
            dpi: Int,
            downscale720p: Boolean = false,
            orientation: AaSettings.CarOrientation = AaSettings.CarOrientation.AUTO,
            fitMode: AaSettings.FitMode = AaSettings.FitMode.AUTO_CROP,
        ) = AaServiceDiscovery.buildCarSimConfig(
            orientation = orientation,
            downscale720p = downscale720p,
            fitMode = fitMode,
            safeInsets = AaSettings.SafeInsets.AUTO,
            configuredDpi = dpi,
            frameRateFps = 30,
            phoneMediaAudio = true,
        )

        val clamped240 = simWith(dpi = 240)
        assertEquals(237, clamped240.density)
        assertTrue(clamped240.touchHeight * 160 / clamped240.density >= 800)

        val clamped280 = simWith(dpi = 280)
        assertEquals(237, clamped280.density)
        assertTrue(clamped280.touchHeight * 160 / clamped280.density >= 800)

        assertEquals(220, simWith(dpi = 220).density)
        assertEquals(230, simWith(dpi = 230).density)

        val clamped720 = simWith(dpi = 220, downscale720p = true)
        assertEquals(158, clamped720.density)
        assertTrue(clamped720.touchHeight * 160 / clamped720.density >= 800)

        val landscape = simWith(
            dpi = 240,
            orientation = AaSettings.CarOrientation.LANDSCAPE,
            fitMode = AaSettings.FitMode.FIT,
        )
        assertEquals(240, landscape.density)
    }
}
