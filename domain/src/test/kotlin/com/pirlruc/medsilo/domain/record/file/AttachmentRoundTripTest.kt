package com.pirlruc.medsilo.domain.record.file

import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AttachmentRoundTripTest {
    private val sizes = listOf(0, 1, 65_535, 65_536, 65_537, 3 * 65_536)

    @Test
    fun everyBoundarySizeRoundTripsWithTheExactFileLength() = runBlocking {
        checkAll(40, Arb.element(sizes), Arb.long()) { size, seed ->
            val plain = Fixtures.plain(size, seed)
            val file = Fixtures.seal(plain)
            assertEquals(AttachmentFormat.cipherLength(size.toLong()), file.size.toLong())
            assertArrayEquals(plain, Fixtures.readAll(file, size.toLong()))
        }
    }

    @Test
    fun anySingleBitFlipFailsAsAnIoException() = runBlocking {
        val plain = Fixtures.plain(70_000)
        val file = Fixtures.seal(plain)
        checkAll(60, Arb.int(0, file.size - 1), Arb.int(0, 7)) { position, bit ->
            val bad = file.copyOf().also { it[position] = (it[position].toInt() xor (1 shl bit)).toByte() }
            assertThrows(IOException::class.java) { Fixtures.readAll(bad, plain.size.toLong()) }
        }
    }

    @Test
    fun sealingTwiceGivesDifferentFilesForTheSamePlaintext() {
        val plain = Fixtures.plain(100)
        assertTrue(!Fixtures.seal(plain).contentEquals(Fixtures.seal(plain)))
    }

    @Test
    fun resultCarriesSizeAndSha256() {
        val out = ByteArrayOutputStream()
        val plain = Fixtures.plain(70_000)
        val result = AttachmentSealer.seal(Fixtures.key, Fixtures.PERSON, Fixtures.ID, ByteArrayInputStream(plain), out)
        assertEquals(70_000L, result.plainSize)
        val expected = java.security.MessageDigest.getInstance("SHA-256").digest(plain)
        assertArrayEquals(expected, result.sha256)
    }

    @Test
    fun truncationAndAppendedBytesFail() {
        val plain = Fixtures.plain(3 * 65_536)
        val file = Fixtures.seal(plain)
        val size = plain.size.toLong()
        assertThrows(AttachmentFormatException::class.java) { Fixtures.readAll(file.copyOf(file.size - 1), size) }
        assertThrows(AttachmentFormatException::class.java) { Fixtures.readAll(file + 0, size) }
        // The file length matches but the stream ends early or runs on: the reader still refuses.
        assertThrows(AttachmentFormatException::class.java) {
            Fixtures.open(file.copyOf(file.size - 20), size, cipherLength = file.size.toLong()).use { it.transferTo(OutputStream.nullOutputStream()) }
        }
        assertThrows(AttachmentFormatException::class.java) {
            Fixtures.open(file + 0, size, cipherLength = file.size.toLong()).use { it.transferTo(OutputStream.nullOutputStream()) }
        }
        val chunk = AttachmentFormat.CHUNK_CIPHER
        val dropped = file.copyOfRange(0, 61 + chunk) + file.copyOfRange(61 + 2 * chunk, file.size)
        assertThrows(IOException::class.java) { Fixtures.open(dropped + ByteArray(chunk), size).use { it.transferTo(OutputStream.nullOutputStream()) } }
    }

    @Test
    fun reorderedAndDuplicatedChunksFail() {
        val plain = Fixtures.plain(3 * 65_536 + 5)
        val file = Fixtures.seal(plain)
        val c = AttachmentFormat.CHUNK_CIPHER
        fun chunk(i: Int) = file.copyOfRange(61 + i * c, 61 + (i + 1) * c)
        val head = file.copyOf(61)
        val tail = file.copyOfRange(61 + 3 * c, file.size)
        val swapped = head + chunk(1) + chunk(0) + chunk(2) + tail
        val repeated = head + chunk(0) + chunk(0) + chunk(2) + tail
        listOf(swapped, repeated).forEach {
            assertThrows(IOException::class.java) { Fixtures.readAll(it, plain.size.toLong()) }
        }
    }

    @Test
    fun aFlippedFinalFlagFails() {
        // Seal 1 byte as a final chunk, then seal 65537 bytes: the first chunk of the longer file is a non-final chunk.
        val long = Fixtures.seal(Fixtures.plain(65_537))
        val shortFile = long.copyOf(61 + AttachmentFormat.CHUNK_CIPHER)
        assertThrows(IOException::class.java) { Fixtures.readAll(shortFile, 65_536) }
    }

    @Test
    fun movedFilesAndWrongKeysDoNotOpen() {
        val plain = Fixtures.plain(10)
        val file = Fixtures.seal(plain)
        assertThrows(AttachmentFormatException::class.java) { Fixtures.readAll(file, 10, id = Fixtures.OTHER_ID) }
        assertThrows(AttachmentFormatException::class.java) { Fixtures.readAll(file, 10, person = "anna") }
        assertThrows(AttachmentFormatException::class.java) { Fixtures.readAll(file, 10, personKey = ByteArray(32)) }
    }

    @Test
    fun sizeMismatchAndBadHeadersAreRefusedAndCloseTheSource() {
        val file = Fixtures.seal(Fixtures.plain(10))
        var closed = 0
        fun counting(bytes: ByteArray) = object : FilterInputStream(ByteArrayInputStream(bytes)) {
            override fun close() {
                closed++
            }
        }
        assertThrows(AttachmentFormatException::class.java) { Fixtures.open(file, 11, source = counting(file)) }
        assertThrows(AttachmentFormatException::class.java) { Fixtures.open(file, -1, source = counting(file)) }
        assertThrows(AttachmentFormatException::class.java) {
            Fixtures.open(file, AttachmentFormat.MAX_PLAIN + 1, cipherLength = AttachmentFormat.cipherLength(AttachmentFormat.MAX_PLAIN + 1), source = counting(file))
        }
        assertThrows(AttachmentFormatException::class.java) { Fixtures.open(file.copyOf(40), 10, cipherLength = file.size.toLong(), source = counting(file.copyOf(40))) }
        val badMagic = file.copyOf().also { it[0] = 0 }
        assertThrows(AttachmentFormatException::class.java) { Fixtures.open(badMagic, 10) }
        assertEquals(4, closed)
    }

    @Test
    fun streamContractReadByteBoundsCloseAndAvailable() {
        val plain = Fixtures.plain(5)
        val stream = Fixtures.open(Fixtures.seal(plain), 5)
        assertEquals(0, stream.available())
        assertEquals(plain[0].toInt() and 0xFF, stream.read())
        assertEquals(4, stream.available())
        assertEquals(0, stream.read(ByteArray(2), 0, 0))
        assertThrows(IndexOutOfBoundsException::class.java) { stream.read(ByteArray(2), 1, 2) }
        assertThrows(IndexOutOfBoundsException::class.java) { stream.read(ByteArray(2), -1, 1) }
        assertThrows(IndexOutOfBoundsException::class.java) { stream.read(ByteArray(2), 0, -1) }
        assertEquals(4, stream.readBytes().size)
        assertEquals(-1, stream.read())
        stream.close()
        stream.close()
        assertEquals(0, stream.available())
        assertThrows(IOException::class.java) { stream.read() }
    }

    @Test
    fun emptyFileReadsAsEndOfStream() {
        val stream = Fixtures.open(Fixtures.seal(ByteArray(0)), 0)
        assertEquals(-1, stream.read())
        assertEquals(-1, stream.read(ByteArray(3), 0, 3))
    }

    @Test
    fun oversizeInputAbortsMidStreamBeforeWritingTheOffendingChunk() {
        val out = ByteArrayOutputStream()
        val plain = ByteArrayInputStream(Fixtures.plain(3 * 65_536 + 1))
        assertThrows(AttachmentTooLargeException::class.java) {
            AttachmentSealer.seal(Fixtures.key, Fixtures.PERSON, Fixtures.ID, plain, out, maxPlain = 2L * 65_536)
        }
        assertEquals(61 + 2 * AttachmentFormat.CHUNK_CIPHER, out.size())
        val exact = Fixtures.seal(Fixtures.plain(2 * 65_536), maxPlain = 2L * 65_536)
        assertEquals(AttachmentFormat.cipherLength(2L * 65_536), exact.size.toLong())
    }

    @Test
    fun aBadAttachmentIdIsRefusedBeforeWriting() {
        val out = ByteArrayOutputStream()
        assertThrows(AttachmentFormatException::class.java) {
            AttachmentSealer.seal(Fixtures.key, Fixtures.PERSON, "nope", ByteArrayInputStream(ByteArray(1)), out)
        }
        assertEquals(0, out.size())
    }

    @Test
    fun theChunkHookRunsOncePerChunkOnBothSides() {
        val plain = Fixtures.plain(2 * 65_536 + 1)
        var sealed = 0
        val out = ByteArrayOutputStream()
        AttachmentSealer.seal(Fixtures.key, Fixtures.PERSON, Fixtures.ID, ByteArrayInputStream(plain), out, onChunk = { sealed++ })
        assertEquals(3, sealed)
        var opened = 0
        val file = out.toByteArray()
        DecryptingInputStream.open(
            Fixtures.key,
            Fixtures.PERSON,
            Fixtures.ID,
            ByteArrayInputStream(file),
            file.size.toLong(),
            plain.size.toLong(),
            onChunk = { opened++ },
        ).use { it.transferTo(OutputStream.nullOutputStream()) }
        assertEquals(3, opened)
    }

    @Test
    fun aSourceThatReturnsShortReadsStillSealsAndOpens() {
        val plain = Fixtures.plain(65_537)
        val trickle = object : InputStream() {
            private val inner = ByteArrayInputStream(plain)

            override fun read(): Int = inner.read()

            override fun read(b: ByteArray, off: Int, len: Int): Int = inner.read(b, off, minOf(len, 1000))
        }
        val file = Fixtures.seal(plain, source = trickle)
        assertArrayEquals(plain, Fixtures.readAll(file, plain.size.toLong()))
    }
}
