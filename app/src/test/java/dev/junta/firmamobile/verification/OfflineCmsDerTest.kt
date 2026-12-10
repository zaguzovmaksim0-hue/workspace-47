package dev.junta.firmamobile.verification

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineCmsDerTest {
    @Test
    fun rejectsEmptyReservedTagsMultipleRootsAndTrailingBytes() {
        assertFalse(OfflineCmsDer.hasSafeNesting(ByteArray(0)))
        assertFalse(OfflineCmsDer.hasSafeNesting(byteArrayOf(0x00, 0x00)))
        assertFalse(OfflineCmsDer.hasSafeNesting(byteArrayOf(0x20, 0x00)))

        val singleNull = derElement(TAG_NULL, ByteArray(0))
        assertTrue(OfflineCmsDer.hasSafeNesting(singleNull))
        assertFalse(OfflineCmsDer.hasSafeNesting(singleNull + singleNull))
        assertFalse(OfflineCmsDer.hasSafeNesting(singleNull + byteArrayOf(0x00)))
        assertFalse(OfflineCmsDer.hasSafeNesting(byteArrayOf(TAG_NULL.toByte())))
    }

    @Test
    fun enforcesExactNestingDepthBoundaryForConstructedAndLeafElements() {
        var wrappedLeaf = derElement(TAG_NULL, ByteArray(0))
        repeat(MAX_DER_DEPTH) {
            wrappedLeaf = derElement(TAG_SEQUENCE, wrappedLeaf)
        }
        assertTrue(OfflineCmsDer.hasSafeNesting(wrappedLeaf))

        var wrappedEmptyConstructed = derElement(TAG_SEQUENCE, ByteArray(0))
        repeat(MAX_DER_DEPTH) {
            wrappedEmptyConstructed = derElement(TAG_SEQUENCE, wrappedEmptyConstructed)
        }
        assertTrue(OfflineCmsDer.hasSafeNesting(wrappedEmptyConstructed))

        val tooDeep = derElement(TAG_SEQUENCE, wrappedLeaf)
        assertFalse(OfflineCmsDer.hasSafeNesting(tooDeep))
    }

    @Test
    fun enforcesExactNodeCountBoundary() {
        val maxChildrenCount = OFFLINE_CMS_MAX_DER_NODES - 1
        val atLimitBody = ByteArray(maxChildrenCount * 2) { index ->
            if (index % 2 == 0) TAG_NULL.toByte() else 0x00
        }
        assertTrue(OfflineCmsDer.hasSafeNesting(derElement(TAG_SEQUENCE, atLimitBody)))

        val overLimitBody = atLimitBody + byteArrayOf(TAG_NULL.toByte(), 0x00)
        assertFalse(OfflineCmsDer.hasSafeNesting(derElement(TAG_SEQUENCE, overLimitBody)))
    }

    @Test
    fun validatesHighTagNumberBoundariesAndRejectsMalformedTags() {
        val minHighTag = byteArrayOf(0x9f.toByte(), 0x1f, 0x01, 0x42)
        assertTrue(OfflineCmsDer.hasSafeNesting(minHighTag))

        val nonMinimalHighTag = byteArrayOf(0x9f.toByte(), 0x1e, 0x01, 0x42)
        assertFalse(OfflineCmsDer.hasSafeNesting(nonMinimalHighTag))

        val leadingZeroHighTag = byteArrayOf(0x9f.toByte(), 0x80.toByte(), 0x1f, 0x01, 0x42)
        assertFalse(OfflineCmsDer.hasSafeNesting(leadingZeroHighTag))

        // Int.MAX_VALUE (0x7fffffff) in base-128: 0x87, 0xff, 0xff, 0xff, 0x7f
        val maxIntTag = byteArrayOf(
            0x9f.toByte(),
            0x87.toByte(),
            0xff.toByte(),
            0xff.toByte(),
            0xff.toByte(),
            0x7f,
            0x00,
        )
        assertTrue(OfflineCmsDer.hasSafeNesting(maxIntTag))

        // 0x80000000L exceeds Int.MAX_VALUE
        val overflowTag = byteArrayOf(
            0x9f.toByte(),
            0x88.toByte(),
            0x80.toByte(),
            0x80.toByte(),
            0x80.toByte(),
            0x00,
            0x00,
        )
        assertFalse(OfflineCmsDer.hasSafeNesting(overflowTag))

        val sixOctetHighTag = byteArrayOf(
            0x9f.toByte(),
            0x81.toByte(),
            0x80.toByte(),
            0x80.toByte(),
            0x80.toByte(),
            0x80.toByte(),
            0x01,
            0x00,
        )
        assertFalse(OfflineCmsDer.hasSafeNesting(sixOctetHighTag))

        val truncatedHighTag = byteArrayOf(0x9f.toByte(), 0x81.toByte())
        assertFalse(OfflineCmsDer.hasSafeNesting(truncatedHighTag))
    }

    @Test
    fun validatesShortAndLongLengthsAndRejectsNonCanonicalOrOverflowLengths() {
        assertTrue(OfflineCmsDer.hasSafeNesting(derElement(TAG_OCTET_STRING, ByteArray(SHORT_LEN_MAX))))
        assertTrue(OfflineCmsDer.hasSafeNesting(derElement(TAG_OCTET_STRING, ByteArray(LONG_LEN_MIN))))

        val nonCanonicalLongLen = byteArrayOf(TAG_OCTET_STRING.toByte(), 0x81.toByte(), 0x7f) +
            ByteArray(SHORT_LEN_MAX)
        assertFalse(OfflineCmsDer.hasSafeNesting(nonCanonicalLongLen))

        val leadingZeroLongLen = byteArrayOf(TAG_OCTET_STRING.toByte(), 0x82.toByte(), 0x00, 0x80.toByte()) +
            ByteArray(LONG_LEN_MIN)
        assertFalse(OfflineCmsDer.hasSafeNesting(leadingZeroLongLen))

        val indefiniteLength = byteArrayOf(TAG_SEQUENCE.toByte(), 0x80.toByte(), 0x00, 0x00)
        assertFalse(OfflineCmsDer.hasSafeNesting(indefiniteLength))

        val fiveOctetLength = byteArrayOf(TAG_OCTET_STRING.toByte(), 0x85.toByte(), 0x01, 0x00, 0x00, 0x00, 0x00)
        assertFalse(OfflineCmsDer.hasSafeNesting(fiveOctetLength))

        val truncatedLengthOctets = byteArrayOf(TAG_OCTET_STRING.toByte(), 0x82.toByte(), 0x01)
        assertFalse(OfflineCmsDer.hasSafeNesting(truncatedLengthOctets))

        // Parent claims 2 bytes, child inside claims 3 bytes
        val childOverflowsParent = byteArrayOf(
            TAG_SEQUENCE.toByte(),
            0x02,
            TAG_OCTET_STRING.toByte(),
            0x03,
            0x01,
            0x02,
        )
        assertFalse(OfflineCmsDer.hasSafeNesting(childOverflowsParent))
    }

    @Test
    fun propertyValidRandomDerTreesPassAndMutationsFail() {
        val random = Random(SEED)
        repeat(PROPERTY_ITERATIONS) {
            val tree = randomDerTree(random, maxDepth = RANDOM_MAX_DEPTH)
            assertTrue(OfflineCmsDer.hasSafeNesting(tree))

            val cut = random.nextInt(1, minOf(tree.size, MAX_MUTATION_BYTES) + 1)
            assertFalse(OfflineCmsDer.hasSafeNesting(tree.copyOf(tree.size - cut)))

            val extra = random.nextBytes(random.nextInt(1, MAX_MUTATION_BYTES + 1))
            assertFalse(OfflineCmsDer.hasSafeNesting(tree + extra))

            assertFalse(OfflineCmsDer.hasSafeNesting(tree + tree))
        }
    }

    @Test
    fun propertyRandomByteArraysNeverThrowAndAreDeterministic() {
        val random = Random(SEED)
        repeat(FUZZ_ITERATIONS) {
            val length = random.nextInt(0, MAX_FUZZ_LENGTH)
            val input = random.nextBytes(length)
            val first = OfflineCmsDer.hasSafeNesting(input)
            val second = OfflineCmsDer.hasSafeNesting(input.copyOf())
            assertEquals(first, second)
        }
    }

    private fun derElement(tag: Int, body: ByteArray): ByteArray {
        val lengthBytes = when {
            body.size < LONG_LEN_MIN -> byteArrayOf(body.size.toByte())
            body.size <= ONE_BYTE_MAX -> byteArrayOf(0x81.toByte(), body.size.toByte())
            else -> byteArrayOf(
                0x82.toByte(),
                ((body.size ushr BITS_PER_BYTE) and BYTE_MASK).toByte(),
                (body.size and BYTE_MASK).toByte(),
            )
        }
        return byteArrayOf(tag.toByte()) + lengthBytes + body
    }

    private fun randomDerTree(random: Random, maxDepth: Int): ByteArray {
        val makeConstructed = maxDepth > 0 && random.nextBoolean()
        if (!makeConstructed) {
            val payloadSize = if (random.nextInt(FOUR) == 0) {
                random.nextInt(LONG_LEN_MIN, LONG_LEN_MIN + EXTRA_LONG_PAYLOAD)
            } else {
                random.nextInt(0, MAX_SHORT_PAYLOAD)
            }
            return derElement(TAG_OCTET_STRING, random.nextBytes(payloadSize))
        }
        val childCount = random.nextInt(0, MAX_CHILDREN + 1)
        var body = ByteArray(0)
        repeat(childCount) {
            body += randomDerTree(random, maxDepth - 1)
        }
        return derElement(TAG_SEQUENCE, body)
    }

    private companion object {
        const val SEED = 13035
        const val PROPERTY_ITERATIONS = 160
        const val FUZZ_ITERATIONS = 300
        const val MAX_DER_DEPTH = 32
        const val RANDOM_MAX_DEPTH = 4
        const val MAX_CHILDREN = 3
        const val MAX_SHORT_PAYLOAD = 32
        const val EXTRA_LONG_PAYLOAD = 48
        const val MAX_MUTATION_BYTES = 5
        const val MAX_FUZZ_LENGTH = 96
        const val TAG_OCTET_STRING = 0x04
        const val TAG_NULL = 0x05
        const val TAG_SEQUENCE = 0x30
        const val SHORT_LEN_MAX = 127
        const val LONG_LEN_MIN = 128
        const val ONE_BYTE_MAX = 255
        const val BITS_PER_BYTE = 8
        const val BYTE_MASK = 0xff
        const val FOUR = 4
    }
}
