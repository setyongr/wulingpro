package dev.wuling.essentials.aa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AaProtobufTest {
    private fun hex(bytes: ByteArray): String =
        bytes.joinToString(" ") { String.format("%02X", it) }

    @Test
    fun `string field encodes tag then length then utf8`() {
        val bytes = AaProtobuf.Writer().string(5, "A").build()
        assertEquals("2A 01 41", hex(bytes))
    }

    @Test
    fun `varint field encodes tag then value`() {
        val bytes = AaProtobuf.Writer().int(1, 300).build()
        assertEquals("08 AC 02", hex(bytes))
    }

    @Test
    fun `discovery request round trips`() {
        val bytes = AaProtobuf.Writer()
            .string(4, "Wuling Essentials")
            .string(5, "QingLink")
            .build()

        val fields = AaProtobuf.parse(bytes)
        assertEquals(2, fields.size)
        assertEquals(4, fields[0].number)
        assertEquals("Wuling Essentials", AaProtobuf.utf8(fields[0]))
        assertEquals(5, fields[1].number)
        assertEquals("QingLink", AaProtobuf.utf8(fields[1]))
    }

    @Test
    fun `nested message field parses back out`() {
        val inner = AaProtobuf.Writer().int(1, 7).build()
        val outer = AaProtobuf.Writer().message(1, inner).build()
        val fields = AaProtobuf.parse(outer)
        assertEquals(1, fields.size)
        val innerFields = AaProtobuf.parse(fields[0].bytes!!)
        assertEquals(7L, innerFields[0].varint)
    }

    @Test
    fun `large varint round trips`() {
        val bytes = AaProtobuf.Writer().int(13, 2_000_000).build()
        val fields = AaProtobuf.parse(bytes)
        assertEquals(2_000_000L, fields[0].varint)
    }

    @Test
    fun `truncated length-delimited field is rejected`() {
        val bad = byteArrayOf(0x0A, 0x05, 0x41, 0x42)
        assertTrue(runCatching { AaProtobuf.parse(bad) }.isFailure)
    }

    @Test
    fun `unsupported wire type is rejected`() {
        val bad = byteArrayOf(0x0B)
        assertTrue(runCatching { AaProtobuf.parse(bad) }.isFailure)
    }
}
