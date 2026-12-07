package dev.junta.firmamobile.signing

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalSigningDestinationTest {
    @Test
    fun onlyDistinctVerifiedEmptyDestinationMayOpen() {
        for (size in listOf(null, -1L, 0L, 1L, Long.MAX_VALUE)) {
            for (same in listOf(false, true)) {
                for (queryFails in listOf(false, true)) {
                    assertDestination(size, same, queryFails)
                }
            }
        }
        assertTrue(runCatching {
            openVerifiedLocalSigningDestination(null, "target", { 0L }) { error("Opened without source") }
        }.isFailure)
    }

    @Test
    fun seededDestinationProofIsNecessaryAndSufficient() {
        val random = Random(934871L)
        repeat(256) {
            val size = when (random.nextInt(4)) {
                0 -> null
                1 -> 0L
                else -> random.nextLong()
            }
            assertDestination(size, random.nextBoolean(), random.nextBoolean())
        }
    }

    private fun assertDestination(size: Long?, same: Boolean, queryFails: Boolean) {
        var opens = 0
        var queries = 0
        val result = runCatching {
            openVerifiedLocalSigningDestination("source", if (same) "source" else "target", {
                queries++
                if (queryFails) throw IOException("query")
                size
            }) { opens++; ByteArrayOutputStream() }
        }
        val allowed = !same && !queryFails && size == 0L
        assertEquals(allowed, result.isSuccess)
        assertEquals(if (allowed) 1 else 0, opens)
        assertEquals(if (same) 0 else 1, queries)
        result.getOrNull()?.close()
    }
}
