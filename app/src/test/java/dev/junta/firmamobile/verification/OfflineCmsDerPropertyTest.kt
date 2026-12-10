package dev.junta.firmamobile.verification

import java.io.ByteArrayOutputStream
import kotlin.random.Random
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineCmsDerPropertyTest {
    @Test
    fun rejectsEmptyTruncatedAndMultiRootInputs() {
        assertFalse(OfflineCmsDer.hasSafeNesting(ByteArray(0)))
        assertFalse(OfflineCmsDer.hasSafeNesting(byteArrayOf(0x05)))
        assertFalse(OfflineCmsDer.hasSafeNesting(byteArrayOf(0x04, 0x02, 0x01)))
        assertFalse(OfflineCmsDer.hasSafeNesting(byteArrayOf(0x05, 0x00, 0x00)))
        assertFalse(OfflineCmsDer.hasSafeNesting(byteArrayOf(0x05, 0x00, 0x05, 0x00)))
        assertFalse(OfflineCmsDer.hasSafeNesting(byteArrayOf(0x30, 0x03, 0x05, 0x00)))
        assertTrue(OfflineCmsDer.hasSafeNesting(byteArrayOf(0x05, 0x00)))
    }

    @Test
    fun validatesShortAndLongDefiniteLengthsStrictly() {
        assertTrue(OfflineCmsDer.hasSafeNesting(tlv(0x04, ByteArray(127))))
        assertTrue(OfflineCmsDer.hasSafeNesting(tlv(0x04, ByteArray(128))))
        assertTrue(OfflineCmsDer.hasSafeNesting(tlv(0x04, ByteArray(256))))

        // Indefinite length (0x80) is forbidden in DER.
        assertFalse(OfflineCmsDer.hasSafeNesting(byteArrayOf(0x30, 0x80.toByte(), 0x00, 0x00)))
        // Non-minimal long length for value < 128.
        assertFalse(OfflineCmsDer.hasSafeNesting(byteArrayOf(0x04, 0x81.toByte(), 0x01, 0x41)))
        // Leading zero in long length.
        assertFalse(
            OfflineCmsDer.hasSafeNesting(
                byteArrayOf(0x04, 0x82.toByte(), 0x00, 0x80.toByte()) + ByteArray(128),
            ),
        )
        // More than 4 length octets.
        assertFalse(OfflineCmsDer.hasSafeNesting(byteArrayOf(0x04, 0x85.toByte(), 0x01, 0x00, 0x00, 0x00, 0x00)))
        // Truncated long length octets.
        assertFalse(OfflineCmsDer.hasSafeNesting(byteArrayOf(0x04, 0x82.toByte(), 0x01)))
    }

    @Test
    fun validatesTagsAndHighTagNumberEncoding() {
        // Reserved end-of-contents tags (0x00 primitive and 0x20 constructed).
        assertFalse(OfflineCmsDer.hasSafeNesting(byteArrayOf(0x00, 0x00)))
        assertFalse(OfflineCmsDer.hasSafeNesting(byteArrayOf(0x20, 0x00)))

        // Valid high-tag-number encodings (tag 31, tag 128, tag Int.MAX_VALUE).
        assertTrue(OfflineCmsDer.hasSafeNesting(byteArrayOf(0x1f, 0x1f, 0x01, 0x42)))
        assertTrue(OfflineCmsDer.hasSafeNesting(byteArrayOf(0x1f, 0x81.toByte(), 0x00, 0x00)))
        assertTrue(
            OfflineCmsDer.hasSafeNesting(
                byteArrayOf(
                    0x1f, 0x87.toByte(), 0xff.toByte(), 0xff.toByte(), 0xff.toByte(), 0x7f, 0x00,
                ),
            ),
        )

        // Invalid high-tag-number encodings: < 31, leading zero, > 5 octets, > Int.MAX_VALUE, truncated.
        assertFalse(OfflineCmsDer.hasSafeNesting(byteArrayOf(0x1f, 0x1e, 0x00)))
        assertFalse(OfflineCmsDer.hasSafeNesting(byteArrayOf(0x1f, 0x80.toByte(), 0x1f, 0x00)))
        assertFalse(
            OfflineCmsDer.hasSafeNesting(
                byteArrayOf(
                    0x1f, 0x81.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte(), 0x01, 0x00,
                ),
            ),
        )
        assertFalse(
            OfflineCmsDer.hasSafeNesting(
                byteArrayOf(
                    0x1f, 0x88.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte(), 0x00, 0x00,
                ),
            ),
        )
        assertFalse(OfflineCmsDer.hasSafeNesting(byteArrayOf(0x1f, 0x81.toByte())))
    }

    @Test
    fun enforcesExactNestingDepthBoundaryAndEmptyConstructedElements() {
        var nested32 = byteArrayOf(0x05, 0x00)
        repeat(32) { nested32 = tlv(0x30, nested32) }
        assertTrue(OfflineCmsDer.hasSafeNesting(nested32))

        val nested33 = tlv(0x30, nested32)
        assertFalse(OfflineCmsDer.hasSafeNesting(nested33))

        var emptyConstructedAtDepth32 = byteArrayOf(0x30, 0x00)
        repeat(32) { emptyConstructedAtDepth32 = tlv(0x30, emptyConstructedAtDepth32) }
        assertTrue(OfflineCmsDer.hasSafeNesting(emptyConstructedAtDepth32))
    }

    @Test
    fun enforcesExactNodeBudgetBoundary() {
        val exactChildren = ByteArrayOutputStream((OFFLINE_CMS_MAX_DER_NODES - 1) * 2)
        repeat(OFFLINE_CMS_MAX_DER_NODES - 1) {
            exactChildren.write(0x05)
            exactChildren.write(0x00)
        }
        assertTrue(OfflineCmsDer.hasSafeNesting(tlv(0x30, exactChildren.toByteArray())))

        exactChildren.write(0x05)
        exactChildren.write(0x00)
        assertFalse(OfflineCmsDer.hasSafeNesting(tlv(0x30, exactChildren.toByteArray())))
    }

    @Test
    fun seededRandomWellFramedDerTreesAreAccepted() {
        val random = Random(13034)
        repeat(80) {
            val tree = randomDerNode(random, maxDepth = 8)
            assertTrue("Expected generated well-framed DER tree to be accepted", OfflineCmsDer.hasSafeNesting(tree))
        }
    }

    @Test
    fun seededRandomTruncationsAndTrailingBytesAreRejected() {
        val random = Random(13034)
        repeat(40) {
            val tree = randomDerNode(random, maxDepth = 5)
            assertTrue(OfflineCmsDer.hasSafeNesting(tree))
            val cut = random.nextInt(tree.size)
            assertFalse(OfflineCmsDer.hasSafeNesting(tree.copyOf(cut)))
            val trailing = tree + byteArrayOf(random.nextInt(256).toByte())
            assertFalse(OfflineCmsDer.hasSafeNesting(trailing))
        }
    }

    private fun randomDerNode(random: Random, maxDepth: Int): ByteArray {
        val makeConstructed = maxDepth > 0 && random.nextInt(10) < 4
        return if (!makeConstructed) {
            val primitiveTags = intArrayOf(0x02, 0x04, 0x05, 0x06, 0x0c, 0x13)
            val tag = primitiveTags[random.nextInt(primitiveTags.size)]
            val length = if (tag == 0x05) 0 else random.nextInt(150)
            val payload = ByteArray(length).also(random::nextBytes)
            tlv(tag, payload)
        } else {
            val constructedTags = intArrayOf(0x30, 0x31, 0xa0, 0xa1)
            val tag = constructedTags[random.nextInt(constructedTags.size)]
            val childCount = random.nextInt(4)
            val children = ByteArrayOutputStream()
            repeat(childCount) { children.write(randomDerNode(random, maxDepth - 1)) }
            tlv(tag, children.toByteArray())
        }
    }

    private fun tlv(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(content.size + 6)
        out.write(tag)
        writeDerLength(out, content.size)
        out.write(content)
        return out.toByteArray()
    }

    private fun writeDerLength(out: ByteArrayOutputStream, length: Int) {
        if (length < 0x80) {
            out.write(length)
            return
        }
        val octets = ArrayList<Int>(4)
        var remaining = length
        while (remaining > 0) {
            octets.add(remaining and 0xff)
            remaining = remaining ushr 8
        }
        out.write(0x80 or octets.size)
        for (index in octets.lastIndex downTo 0) {
            out.write(octets[index])
        }
    }
}
