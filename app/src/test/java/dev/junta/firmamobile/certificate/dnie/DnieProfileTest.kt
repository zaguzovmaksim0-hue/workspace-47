package dev.junta.firmamobile.certificate.dnie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DnieProfileTest {
    private val info = "3012060A04007F0007020204020202010202010D"
    private val ef = ("3114" + info).bytes()

    @Test fun acceptsOnlyExplicitPaceV2EcdhGmBrainpoolP256Aes128() {
        DnieProfile.verify(ef)
        val invalid = listOf(
            ("3114" + info.dropLast(2) + "0C").bytes(),
            ("3114" + info.replace("020102", "020101")).bytes(),
            ("3114" + info.replace("040202", "040203")).bytes(),
            ("3128" + info + info).bytes(), "3100".bytes(), ef + 0, ef.copyOf(ef.lastIndex),
            ("318114" + info).bytes(), ("3080" + info + "0000").bytes(),
        )
        invalid.forEach { assertThrows(DnieFailure::class.java) { DnieProfile.verify(it) } }
    }

    @Test fun everySingleBitMutationOfMinimalCardAccessFailsClosed() {
        (0 until ef.size * 8).forEach { bit ->
            val mutated = ef.copyOf()
            mutated[bit / 8] = (mutated[bit / 8].toInt() xor (1 shl (bit % 8))).toByte()
            assertThrows(DnieFailure::class.java) { DnieProfile.verify(mutated) }
        }
    }

    @Test fun noAuthenticationCommandForUnknownCurveOrExcessiveLength() {
        val link = ScriptLink { index, frame ->
            if (index == 1) frame[frame.size - 3] = 12
            frame
        }
        val failure = assertThrows(DnieFailure::class.java) {
            DniePace().read(link, syntheticCan()) { error("No reader") }
        }
        assertEquals(DnieFailure.Reason.UNSUPPORTED_PROFILE, failure.reason)
        assertEquals(2, link.count)
        link.assertClosed()
        val large = ScriptLink { index, frame -> if (index == 0) "3182FFFF9000".bytes() else frame }
        assertThrows(DnieFailure::class.java) {
            DniePace().read(large, syntheticCan()) { error("No reader") }
        }
        assertEquals(1, large.count)
        large.assertClosed()
    }

    @Test fun selectMustConfirmExpectedDirectoryFileIdTypeAndBoundedHeader() {
        val directory = "6F19840B4D61737465722E46696C65850A383F00000B0011111111".bytes()
        assertEquals(11, DnieFci.size(directory, 0x3f00, true))
        val leaf = "6F0C850A24700106790020FFFFFF".bytes()
        assertEquals(1657, DnieFci.size(leaf, 0x7001, false))
        assertThrows(DnieFailure::class.java) { DnieFci.size(leaf, 0x7002, false) }
        assertThrows(DnieFailure::class.java) { DnieFci.size(leaf, 0x7001, true) }
        assertThrows(DnieFailure::class.java) { DnieFci.size(leaf + 0, 0x7001, false) }
        directory.indices.forEach { i ->
            assertThrows(DnieFailure::class.java) { DnieFci.size(directory.copyOf(i), 0x3f00, true) }
        }
    }
}
