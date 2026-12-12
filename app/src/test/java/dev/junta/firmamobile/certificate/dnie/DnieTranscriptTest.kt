package dev.junta.firmamobile.certificate.dnie

import java.security.SecureRandom
import java.util.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G.1 public ephemeral values + a synthetic six-digit input. Nonce re-encrypted and secure
 * messaging bytes independently computed with Python cryptography AES-CBC and AES-CMAC.
 */
class DnieTranscriptTest {
    @Test fun matchesEveryCommandAndClosesEvenWhenTheReaderEscapes() {
        val link = ScriptLink()
        val can = syntheticCan()
        val channel = DniePace(VectorEntropy()).read(link, can) {
            assertArrayEquals("30820156".bytes(), it.read(DnieFile.DIRECTORY))
            it
        }
        assertEquals(11, link.count)
        assertTrue(can.all { it == 0.toByte() })
        link.assertClosed()
        assertThrows(DnieFailure::class.java) { channel.read(DnieFile.DIRECTORY) }
    }

    @Test fun noReplayOrRetryAtAnyStepEvenAfterTransportLoss() {
        for (cut in 0 until 11) {
            val link = ScriptLink { step, frame ->
                if (step == cut) throw DnieFailure(DnieFailure.Reason.CONNECTION_LOST)
                frame
            }
            val can = syntheticCan()
            val error = assertThrows(DnieFailure::class.java) { runScript(link, can) }
            assertEquals(DnieFailure.Reason.CONNECTION_LOST, error.reason)
            assertEquals(cut + 1, link.count)
            assertTrue(can.all { it == 0.toByte() })
            link.assertClosed()
        }
    }

    @Test fun neverReportsAPinAttemptFromCanOrReadOnlyStatus() {
        for (status in listOf("63C0", "63C1", "63CF", "6983", "6C00", "6104")) {
            val link = ScriptLink { step, frame -> if (step == 3) status.bytes() else frame }
            val error = assertThrows(DnieFailure::class.java) { runScript(link) }
            assertEquals(DnieFailure.Reason.ACCESS_FAILED, error.reason)
            assertEquals(4, link.count)
            link.assertClosed()
        }
    }

    @Test fun malformedCanNeverTouchesTheCardAndIsConsumed() {
        listOf(ByteArray(0), ByteArray(5) { 50 }, ByteArray(7) { 48 }, ByteArray(6) { 1 }).forEach { can ->
            val link = ScriptLink()
            assertThrows(DnieFailure::class.java) { runScript(link, can) }
            assertTrue(can.all { it == 0.toByte() })
            assertEquals(0, link.count)
            link.assertClosed()
        }
    }

    @Test fun tamperedHandshakeCannotExposeFiles() {
        for (step in 0..6) {
            val link = ScriptLink { index, frame -> if (index == step) frame + 0 else frame }
            assertThrows(DnieFailure::class.java) { runScript(link) }
            assertEquals(step + 1, link.count)
            link.assertClosed()
        }
        val forged = ScriptLink { index, frame ->
            if (index == 6) frame[5] = (frame[5].toInt() xor 1).toByte()
            frame
        }
        assertEquals(DnieFailure.Reason.ACCESS_FAILED, assertThrows(DnieFailure::class.java) {
            runScript(forged)
        }.reason)
        assertEquals(7, forged.count)
    }

    @Test fun seededMalformedTlvInputsStayBounded() {
        val random = Random(0x7c860dL)
        repeat(4_096) {
            val sample = ByteArray(random.nextInt(300)).also(random::nextBytes)
            val result = runCatching { DnieTlv(sample).only(0x87) }
            if (result.isFailure) assertTrue(result.exceptionOrNull() is DnieFailure)
            else assertArrayEquals(sample, DnieTlv.encode(0x87, result.getOrThrow()))
        }
    }

    private fun runScript(link: ScriptLink, can: ByteArray = syntheticCan()) =
        DniePace(VectorEntropy()).read(link, can) {
            it.read(DnieFile.DIRECTORY)
        }
}

internal fun syntheticCan() = byteArrayOf(57, 48, 56, 49, 55, 50)

internal class VectorEntropy : SecureRandom() {
    private val values = listOf(
        "7F4EF07B9EA82FD78AD689B38D0BC78CF21F249D953BC46F4C6E19259C010F99",
        "A73FB703AC1436A18E0CFA5ABB3F7BEC7A070E7A6788486BEE230C4A22762595",
    ).iterator()
    override fun nextBytes(bytes: ByteArray) {
        values.next().bytes().copyInto(bytes)
    }
}

internal class ScriptLink(
    private val intercept: (Int, ByteArray) -> ByteArray = { _, frame -> frame },
) : DnieLink {
    private val commands = listOf(
        "00B09C0004",
        "00B0000412",
        "0022C1A412800A04007F0007020204020283010284010D",
        "10860000027C0000",
        "10860000457C438141047ACF3EFC982EC45565A4B155129EFBC74650DCBFA6362D896FC70262E0C2CC5E" +
            "544552DCB6725218799115B55C9BAA6D9F6BC3A9618E70C25AF71777A9C4922D00",
        "10860000457C438341042DB7A64C0355044EC9DF190514C625CBA2CEA48754887122F3A5EF0D5EDD301C" +
            "3556F3B3B186DF10B857B58F6A7EB80F20BA5DC7BE1D43D9BF850149FBB3646200",
        "008600000C7C0A8508C2B0BD78D94BA86600",
        "0CA400001D8711012DA6D81C8335923F6B693DA6D3892E768E0869EA10422A592C6B00",
        "0CA400001D8711016D44D4C194ECBEFDDD380FF01C7688D48E085505E9EDFA805BED00",
        "0CA400001D871101783D20D2C9C987876B39E0E6AD058FD88E0817E443D6E78A818100",
        "0CB000000D9701048E0836EEC26F2EED038500",
    )
    private val replies = listOf(
        "311430129000", "060A04007F0007020204020202010202010D9000", "9000",
        "7C128010A4FEABC8FC7A73984C704EEDB444CC5E9000",
        "7C43824104824FBA91C9CBE26BEF53A0EBE7342A3BF178CEA9F45DE0B70AA601651FBA3F57" +
            "30D8C879AAA9C9F73991E61B58F4D52EB87A0A0C709A49DC63719363CCD13C549000",
        "7C438441049E880F842905B8B3181F7AF7CAA9F0EFB743847F44A306D2D28C1D9EC65DF6DB" +
            "7764B22277A2EDDC3C265A9F018F9CB852E111B768B326904B59A0193776F0949000",
        "7C0A86083ABB9674BCE93C089000",
        "871101ECD25C01BD6DF17D2043CBC0962353E8990290008E08AE113FACF0ADC4F69000",
        "8711019FAD1EF77BF45DE69162B39AF16491EE990290008E08A23A783BBFA6465B9000",
        SM_SELECT_RESPONSE, SM_READ_RESPONSE,
    )
    var count = 0
    private var closed = false
    private val ownedFrames = mutableListOf<ByteArray>()
    override fun transfer(command: ByteArray): ByteArray {
        check(!closed)
        val idx = count++
        ownedFrames += command
        assertArrayEquals(commands[idx].bytes(), command)
        return intercept(idx, replies[idx].bytes()).also { ownedFrames += it }
    }
    override fun close() { closed = true }
    fun assertClosed() {
        assertTrue(closed)
        assertTrue(ownedFrames.all { frame -> frame.all { it == 0.toByte() } })
    }
}

internal const val SM_SELECT_RESPONSE = "87110140F385E8D961815EA3D52C777B1151F7990290008E086028AC5409FD13BE9000"
internal const val SM_READ_RESPONSE = "871101D3F42E012F588E71E36934177E4058CD990290008E087A5909FDF6F1CA8B9000"
