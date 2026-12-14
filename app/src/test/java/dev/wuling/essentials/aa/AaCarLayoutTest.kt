package dev.wuling.essentials.aa

import dev.wuling.essentials.aa.AaServiceDiscovery.AaResolution
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AaCarLayoutTest {
    @Test
    fun `auto safe insets apply top 6 percent and bottom 11 percent only on portrait HU`() {
        assertEquals(76 to 140, AaSettings.computeSafeInsetsPx(AaSettings.SafeInsets.AUTO, 960, 1280))
        assertEquals(0 to 0, AaSettings.computeSafeInsetsPx(AaSettings.SafeInsets.AUTO, 1920, 720))
    }

    @Test
    fun `portrait 960x1280 safe viewport computes even height margin within limit`() {
        val (top, bottom) = AaSettings.computeSafeInsetsPx(AaSettings.SafeInsets.AUTO, 960, 1280)
        val (wMargin, hMargin) = AaServiceDiscovery.autoMargin(AaResolution.R1080X1920, 960, 1280 - top - bottom)
        assertEquals(0, wMargin)
        assertEquals(722, hMargin)
        assertEquals(0, hMargin % 2)
        assertTrue(hMargin <= AaResolution.R1080X1920.height - 64)
    }

    @Test
    fun `viewport layout and car touch mapping align top center and bottom cleanly`() {
        val layout = AaCarPresentation.computeLayout(
            displayWidth = 960,
            displayHeight = 1280,
            topInsetPx = 76,
            bottomInsetPx = 140,
            videoWidth = 1080,
            videoHeight = 1920,
            widthMargin = 0,
            heightMargin = 722,
            fillMode = false,
        )
        assertEquals(76, layout.areaTop)
        assertEquals(1064, layout.areaHeight)

        val contentW = 1080
        val contentH = 1920 - 722
        val (topX, topY) = AaCarPresentation.mapPointToAa(480f, 76f, layout, contentW, contentH)
        assertTrue("topX=$topX", topX in 535..545)
        assertEquals(0, topY)

        val (midX, midY) = AaCarPresentation.mapPointToAa(480f, 608f, layout, contentW, contentH)
        assertTrue("midX=$midX", midX in 535..545)
        assertTrue("midY=$midY", midY in 595..605)

        val (botX, botY) = AaCarPresentation.mapPointToAa(480f, 1140f, layout, contentW, contentH)
        assertTrue("botX=$botX", botX in 535..545)
        assertEquals(contentH - 1, botY)
    }

    @Test
    fun `auto DPI targets comfortable portrait and landscape layout densities`() {
        assertEquals(180, AaSettings.computeAutoDpi(1080, 1920))
        assertEquals(180, AaSettings.computeAutoDpi(1920, 1080))
        assertEquals(140, AaSettings.computeAutoDpi(720, 1280))
    }

    @Test
    fun `portrait keyboard-safe DPI cap preserves at least 800dp logical height`() {
        val cap1080 = AaSettings.maxPortraitKeyboardSafeDpi(1080, 1198)
        assertEquals(237, cap1080)
        assertTrue(1198 * 160 / cap1080!! >= 800)

        val cap720 = AaSettings.maxPortraitKeyboardSafeDpi(720, 798)
        assertEquals(158, cap720)
        assertTrue(798 * 160 / cap720!! >= 800)

        assertEquals(null, AaSettings.maxPortraitKeyboardSafeDpi(1920, 1080))
    }

    @Test
    fun `initial sensor events encode unrestricted driving status, parking brake, and gear park`() {
        assertArrayEquals(byteArrayOf(0x6A, 0x02, 0x08, 0x00), AaSession.DRIVING_UNRESTRICTED)
        assertArrayEquals(byteArrayOf(0x3A, 0x02, 0x08, 0x01), AaSession.PARKING_BRAKE_ENGAGED)
        assertArrayEquals(byteArrayOf(0x42, 0x02, 0x08, 0x65), AaSession.GEAR_PARK)
    }

    @Test
    fun `status button hit test accepts center and slop and rejects outside or invalid bounds`() {
        assertTrue(AaStatusPresentation.hitTestButton(480f, 700f, 360, 660, 600, 740, slopPx = 24))
        assertTrue(AaStatusPresentation.hitTestButton(340f, 640f, 360, 660, 600, 740, slopPx = 24))
        assertFalse(AaStatusPresentation.hitTestButton(300f, 640f, 360, 660, 600, 740, slopPx = 24))
        assertFalse(AaStatusPresentation.hitTestButton(480f, 700f, 360, 660, 360, 660, slopPx = 24))
    }
}
