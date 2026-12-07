package dev.junta.firmamobile.afirma.servlet

import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class NativeCmsBoundsTest {
    @Test fun acceptsDefiniteAndIndefiniteConstructedContainers() {
        assertTrue(NativeCmsBounds.accepts(byteArrayOf(0x30, 2, 5, 0), 64))
        assertTrue(NativeCmsBounds.accepts(byteArrayOf(0x30, 0x80.toByte(), 5, 0, 0, 0), 64))
        assertTrue(NativeCmsBounds.accepts(byteArrayOf(4, 4, 0, 0, 0x30, 0x80.toByte()), 64))
    }
    @Test fun missingEndMarkersAndTrailingSecondObjectsAreRejected() {
        for (bytes in listOf(byteArrayOf(0x30,0x80.toByte(),5,0),byteArrayOf(0x30,2,5,0,5,0),byteArrayOf(0x30,2,0,0))) {
            assertFalse(NativeCmsBounds.accepts(bytes,64))
        }
    }
    @Test fun malformedPrimitiveLengthOrOverrunIsRejectedBeforeAsn1Construction() {
        for (bytes in listOf(byteArrayOf(4,0x80.toByte(),0,0),byteArrayOf(4,0x84.toByte(),0x7f,0x7f,0x7f,0x7f),
            byteArrayOf(0x30,3,4,2,1),byteArrayOf(0x1f,0x80.toByte(),1,0))) {
            assertFalse(NativeCmsBounds.accepts(bytes,64))
        }
    }
    @Test fun deeplyNestedContainersHaveAnIterativeDepthLimit() {
        fun nested(depth:Int)=ByteArray(depth*2) { if(it%2==0)0x30 else 0x80.toByte() }+byteArrayOf(5,0)+ByteArray(depth*2)
        assertTrue(NativeCmsBounds.accepts(nested(10),4096))
        assertTrue(NativeCmsBounds.accepts(nested(31), 4096))
        assertTrue(NativeCmsBounds.accepts(nested(32), 4096))
        assertFalse(NativeCmsBounds.accepts(nested(33), 4096))
        assertFalse(NativeCmsBounds.accepts(nested(40),4096))
    }
    @Test fun largeNumbersOfTinyObjectsHaveANodeBudget() {
        val atLimit = byteArrayOf(0x30, 0x80.toByte()) +
            ByteArray(11_999 * 2) { if (it % 2 == 0) 5 else 0 } + byteArrayOf(0, 0)
        assertTrue(NativeCmsBounds.accepts(atLimit, 32_768))
        val children=ByteArray(24_000) { if(it%2==0)5 else 0 }
        val many=byteArrayOf(0x30,0x80.toByte())+children+byteArrayOf(0,0)
        assertFalse(NativeCmsBounds.accepts(many,32768))
        assertFalse(NativeCmsBounds.accepts(byteArrayOf(0x30,2,5,0),3))
    }
    @Test fun paddedRootLengthAllowsOnlyZeroPaddingAndEnforcesDepthAndNodeLimits() {
        val root = byteArrayOf(0x30, 2, 5, 0)
        assertEquals(root.size, NativeCmsBounds.paddedRootLength(root + ByteArray(32), 128))
        assertNull(NativeCmsBounds.paddedRootLength(root + byteArrayOf(0, 0, 1, 0), 128))
        val deep = ByteArray(40 * 2) { if (it % 2 == 0) 0x30 else 0x80.toByte() } +
            byteArrayOf(5, 0) + ByteArray(40 * 2)
        assertNull(NativeCmsBounds.paddedRootLength(deep + ByteArray(16), 4096))
        val wide = byteArrayOf(0x30, 0x80.toByte()) +
            ByteArray(24_000) { if (it % 2 == 0) 5 else 0 } + byteArrayOf(0, 0)
        assertNull(NativeCmsBounds.paddedRootLength(wide + ByteArray(16), 32_768))
    }
    @Test fun paddedRootLengthPropertyAcrossSeededValidAndMutatedCases() {
        val rng = Random(0x5EED4701L)
        repeat(120) {
            val depth = rng.nextInt(1, 20)
            val width = rng.nextInt(1, 16)
            val leaf = ByteArray(width * 2) { if (it % 2 == 0) 5 else 0 }
            val root = ByteArray(depth * 2) { if (it % 2 == 0) 0x30 else 0x80.toByte() } +
                leaf + ByteArray(depth * 2)
            val padLen = rng.nextInt(0, 65)
            val padded = root + ByteArray(padLen)
            assertEquals(root.size, NativeCmsBounds.paddedRootLength(padded, padded.size + 16))
            assertTrue(NativeCmsBounds.accepts(root, root.size))
            if (padLen > 0) {
                val corrupted = padded.copyOf()
                val idx = root.size + rng.nextInt(padLen)
                corrupted[idx] = rng.nextInt(1, 256).toByte()
                assertNull(NativeCmsBounds.paddedRootLength(corrupted, corrupted.size + 16))
            }
        }
    }
    @Test fun malformedCmsAndMissingSignersDoNotPassShapeAdmission() {
        for(bytes in listOf(byteArrayOf(0x30,0),byteArrayOf(4,2,1,2),"plain text".toByteArray())) {
            assertNull(NativeCadesHistory.isDetached(bytes))
            assertNull(NativeCadesHistory.inspect(bytes,1024))
        }
    }
}
