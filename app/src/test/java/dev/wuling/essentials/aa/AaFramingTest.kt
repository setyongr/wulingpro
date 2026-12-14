package dev.wuling.essentials.aa

import org.junit.Assert.assertEquals
import org.junit.Test

class AaFramingTest {
    private fun hex(bytes: ByteArray): String =
        bytes.joinToString(" ") { String.format("%02X", it) }

    @Test
    fun `version request matches aasdk byte for byte`() {
        assertEquals("00 03 00 06 00 01 00 01 00 06", hex(AaFraming.versionRequest()))
    }

    @Test
    fun `version request honours explicit version`() {
        val bytes = AaFraming.versionRequest(major = 4, minor = 1)
        assertEquals("00 03 00 06 00 01 00 04 00 01", hex(bytes))
    }

    @Test
    fun `plain bulk frame header layout`() {
        val payload = byteArrayOf(1, 2, 3)
        val frame = AaFraming.frame(
            AaFraming.CHANNEL_CONTROL,
            AaFraming.FRAME_BULK,
            AaFraming.ENCRYPTION_PLAIN,
            AaFraming.MESSAGE_SPECIFIC,
            payload,
        )
        assertEquals("00 03 00 03 01 02 03", hex(frame))
    }

    @Test
    fun `encrypted control flag byte is 0x0B`() {
        val frame = AaFraming.frame(
            AaFraming.CHANNEL_CONTROL,
            AaFraming.FRAME_BULK,
            AaFraming.ENCRYPTION_ENCRYPTED,
            AaFraming.MESSAGE_SPECIFIC,
            byteArrayOf(9),
        )
        assertEquals(0x00, frame[0].toInt())
        assertEquals(0x0B, frame[1].toInt())
    }

    @Test
    fun `first frame uses extended size field`() {
        val payload = ByteArray(16) { it.toByte() }
        val frame = AaFraming.frame(
            AaFraming.CHANNEL_CONTROL,
            AaFraming.FRAME_FIRST,
            AaFraming.ENCRYPTION_PLAIN,
            AaFraming.MESSAGE_SPECIFIC,
            payload,
            totalSize = 100,
        )
        assertEquals(24, frame.size)
        assertEquals(0x01, frame[1].toInt())
        assertEquals(16, AaFraming.u16(frame, 2))
        assertEquals(100, AaFraming.u32(frame, 4))
    }

    @Test
    fun `control message prefixes big endian message id`() {
        val frame = AaFraming.controlMessage(AaFraming.MSG_PING_RESPONSE, byteArrayOf(0xAA.toByte()))
        assertEquals("00 03 00 03 00 0C AA", hex(frame))
    }

    @Test
    fun `uint16 and uint32 are big endian`() {
        val out = ByteArray(6)
        AaFraming.putU16(out, 0, 0x1234)
        AaFraming.putU32(out, 2, 0x01020304)
        assertEquals("12 34 01 02 03 04", hex(out))
        assertEquals(0x1234, AaFraming.u16(out, 0))
        assertEquals(0x01020304, AaFraming.u32(out, 2))
    }

    @Test
    fun `frame type names round trip`() {
        assertEquals("BULK", AaFraming.frameTypeName(AaFraming.FRAME_BULK))
        assertEquals("FIRST", AaFraming.frameTypeName(AaFraming.FRAME_FIRST))
        assertEquals("LAST", AaFraming.frameTypeName(AaFraming.FRAME_LAST))
        assertEquals("MIDDLE", AaFraming.frameTypeName(AaFraming.FRAME_MIDDLE))
    }
}
