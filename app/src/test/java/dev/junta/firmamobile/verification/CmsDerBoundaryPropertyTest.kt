package dev.junta.firmamobile.verification

import dev.junta.firmamobile.afirma.servlet.NativeCmsBounds
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CmsDerBoundaryPropertyTest {
    @Test
    fun canonicalDefiniteTreesHaveExactRootLength() {
        val random = Random(0x47_C0DE)
        repeat(96) { trial ->
            val size = listOf(0, 1, 127, 128, 255, 256, random.nextInt(1024)).random(random)
            var root = tlv(4, random.nextBytes(size))
            repeat(random.nextInt(1, 10)) { root = tlv(0x30, root + tlv(5, byteArrayOf())) }
            assertTrue("trial $trial", OfflineCmsDer.hasSafeNesting(root))
            assertTrue(NativeCmsBounds.accepts(root, root.size))
            val padding = ByteArray(random.nextInt(1, 64))
            assertEquals(root.size, NativeCmsBounds.paddedRootLength(root + padding, root.size + padding.size))
            assertFalse(OfflineCmsDer.hasSafeNesting(root + padding))
            assertFalse(NativeCmsBounds.accepts(root + padding, root.size + padding.size))
            padding[random.nextInt(padding.size)] = random.nextInt(1, 256).toByte()
            assertNull(NativeCmsBounds.paddedRootLength(root + padding, root.size + padding.size))
            assertFalse(OfflineCmsDer.hasSafeNesting(root.copyOf(root.size - 1)))
            assertNull(NativeCmsBounds.paddedRootLength(root.copyOf(root.size - 1), root.size))
            assertNull(NativeCmsBounds.paddedRootLength(root, root.size - 1))
        }
    }

    @Test
    fun malformedLengthsFailBeforeReadingPastTheEnvelope() {
        val random = Random(0x47_C0DF)
        repeat(96) {
            val count = random.nextInt(1, 5)
            val truncated = byteArrayOf(4, (0x80 + count).toByte()) + random.nextBytes(count - 1)
            rejectsBoth(truncated)
            val oversized = byteArrayOf(4, 0x84.toByte(), -1, -1, -1, -1) + random.nextBytes(16)
            rejectsBoth(oversized)
            rejectsBoth(byteArrayOf(4, 0x80.toByte(), 0, 0))
            rejectsBoth(byteArrayOf(4, 0x85.toByte(), 1, 0, 0, 0, 0))
            val content = random.nextBytes(random.nextInt(128))
            val nonMinimal = byteArrayOf(4, 0x82.toByte(), 0, content.size.toByte()) + content
            assertFalse(OfflineCmsDer.hasSafeNesting(nonMinimal))
            // Native scanner deliberately admits BER long-form lengths.
            assertTrue(NativeCmsBounds.accepts(nonMinimal, nonMinimal.size))
        }
    }

    @Test
    fun constructedDepthAndNodeBudgetsIncludeTheRoot() {
        for (depth in listOf(31, 32, 33, 128)) {
            var der = tlv(5, byteArrayOf())
            repeat(depth) { der = tlv(0x30, der) }
            val ber = ByteArray(depth * 2) { if (it % 2 == 0) 0x30 else 0x80.toByte() } +
                tlv(5, byteArrayOf()) + ByteArray(depth * 2)
            assertEquals(depth <= 32, OfflineCmsDer.hasSafeNesting(der))
            assertEquals(depth <= 32, NativeCmsBounds.accepts(der, der.size))
            assertFalse(OfflineCmsDer.hasSafeNesting(ber))
            assertEquals(depth <= 32, NativeCmsBounds.accepts(ber, ber.size))
        }
        for (nodes in OFFLINE_CMS_MAX_DER_NODES - 1..OFFLINE_CMS_MAX_DER_NODES + 1) {
            val root = tlv(0x30, ByteArray((nodes - 1) * 2) { if (it % 2 == 0) 5 else 0 })
            val expected = nodes <= OFFLINE_CMS_MAX_DER_NODES
            assertEquals(expected, OfflineCmsDer.hasSafeNesting(root))
            assertEquals(expected, NativeCmsBounds.accepts(root, root.size))
        }
    }

    private fun rejectsBoth(bytes: ByteArray) {
        assertFalse(OfflineCmsDer.hasSafeNesting(bytes))
        assertNull(NativeCmsBounds.paddedRootLength(bytes, bytes.size))
    }

    private fun tlv(tag: Int, bytes: ByteArray): ByteArray {
        val size = bytes.size
        val length = when {
            size < 128 -> byteArrayOf(size.toByte())
            size < 256 -> byteArrayOf(0x81.toByte(), size.toByte())
            else -> byteArrayOf(0x82.toByte(), (size shr 8).toByte(), size.toByte())
        }
        return byteArrayOf(tag.toByte()) + length + bytes
    }
}
