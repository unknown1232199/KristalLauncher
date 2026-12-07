package kwz.love2d.launcher.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class DeltaruneDataWinReaderTest {

    @Test
    fun readsFormAndChunkHeadersWithoutLoadingPayloads() {
        val bytes = form(
            "GEN8" to byteArrayOf(1, 2, 3, 4),
            "CODE" to ByteArray(32) { 7 },
            "STRG" to ByteArray(16) { 9 }
        )

        val header = DeltaruneDataWinReader.readHeader(
            ByteArrayInputStream(bytes),
            bytes.size.toLong()
        )

        assertEquals(listOf("GEN8", "CODE", "STRG"), header.chunkNames)
        assertTrue(header.hasGeneralInfo)
        assertTrue(header.hasBytecode)
    }

    @Test
    fun identifiesYycWhenCodeChunkIsAbsent() {
        val bytes = form("GEN8" to byteArrayOf(1, 2, 3, 4))

        val header = DeltaruneDataWinReader.readHeader(ByteArrayInputStream(bytes))

        assertTrue(header.hasGeneralInfo)
        assertFalse(header.hasBytecode)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsFilesThatAreNotFormContainers() {
        DeltaruneDataWinReader.readHeader(ByteArrayInputStream("NOPE0000".toByteArray()))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsChunksThatExtendPastFormBounds() {
        val bytes = ByteArrayOutputStream().apply {
            write("FORM".toByteArray())
            write(le32(8))
            write("GEN8".toByteArray())
            write(le32(12))
        }.toByteArray()

        DeltaruneDataWinReader.readHeader(ByteArrayInputStream(bytes))
    }

    private fun form(vararg chunks: Pair<String, ByteArray>): ByteArray {
        val body = ByteArrayOutputStream()
        chunks.forEach { (name, payload) ->
            body.write(name.toByteArray())
            body.write(le32(payload.size))
            body.write(payload)
        }
        return ByteArrayOutputStream().apply {
            write("FORM".toByteArray())
            write(le32(body.size()))
            write(body.toByteArray())
        }.toByteArray()
    }

    private fun le32(value: Int): ByteArray = byteArrayOf(
        (value and 0xFF).toByte(),
        ((value ushr 8) and 0xFF).toByte(),
        ((value ushr 16) and 0xFF).toByte(),
        ((value ushr 24) and 0xFF).toByte()
    )
}
