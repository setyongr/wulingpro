package dev.wuling.essentials.aa

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZonedDateTime

class NightModeTest {
    private fun jakarta(time: String): Boolean = NightMode.isNight(
        -6.2088,
        106.8456,
        ZonedDateTime.parse("2026-12-14T$time+07:00[Asia/Jakarta]").toInstant().toEpochMilli(),
    )

    @Test
    fun `noon is day and midnight is night at Jakarta coordinates`() {
        assertFalse(jakarta("12:00"))
        assertTrue(jakarta("00:00"))
    }
}
