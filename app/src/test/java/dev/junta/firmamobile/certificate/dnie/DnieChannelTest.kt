package dev.junta.firmamobile.certificate.dnie

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DnieChannelTest {
    @Test fun noBitInAProtectedFrameMayBeChanged() {
        val frame = SM_READ_RESPONSE.bytes()
        for (bit in 0 until frame.size * 8) {
            val changed = frame.copyOf()
            changed[bit / 8] = (changed[bit / 8].toInt() xor (1 shl (bit % 8))).toByte()
            reject(changed)
        }
    }

    @Test fun replayTruncationBadPaddingAndAuthenticatedFailureAreTerminal() {
        val good = SM_READ_RESPONSE.bytes()
        good.indices.forEach { reject(good.copyOf(it)) }
        reject(SM_SELECT_RESPONSE.bytes())
        reject("8711013647C4B14944A3589243255E79A5F9CC990290008E0862658A9C134022F29000".bytes())
        reject("990263C18E08363CC340974B3E579000".bytes())
        reject("99029000".bytes() + good)
    }

    @Test fun counterWrapIsRejectedAndCannotRestartTheSession() {
        val ssc = ByteArray(16) { -1 }
        assertThrows(DnieFailure::class.java) { DnieMessaging.increment(ssc) }
        assertArrayEquals(ByteArray(16) { -1 }, ssc)
        val normal = ByteArray(16).also { it[15] = -1 }
        DnieMessaging.increment(normal)
        assertArrayEquals(ByteArray(16).also { it[14] = 1 }, normal)
    }

    @Test fun keysAndSharedSecretAreConsumedOnFailedAuthentication() {
        val secret = ByteArray(32) { 11 }
        assertThrows(DnieFailure::class.java) {
            DnieChannel.authenticated(ScriptLink(), secret, PacePoints(ByteArray(65), ByteArray(65)),
                exchange = { ByteArray(8) }, read = { error("No files before authentication") })
        }
        assertTrue(secret.all { it == 0.toByte() })
        val enc = ByteArray(16) { 1 }
        val mac = ByteArray(16) { 2 }
        DnieMessaging(enc, mac).clear()
        assertTrue((enc + mac).all { it == 0.toByte() })
    }

    private fun reject(badReadResponse: ByteArray) {
        val link = ScriptLink { index, frame -> if (index == 10) badReadResponse else frame }
        DniePace(VectorEntropy()).read(link, syntheticCan()) { channel ->
            assertThrows(DnieFailure::class.java) { channel.read(DnieFile.DIRECTORY) }
            assertThrows(DnieFailure::class.java) { channel.read(DnieFile.DIRECTORY) }
        }
        assertEquals(11, link.count)
        link.assertClosed()
    }
}
