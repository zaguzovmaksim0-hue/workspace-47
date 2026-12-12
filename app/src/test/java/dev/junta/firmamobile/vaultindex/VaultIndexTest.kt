package dev.junta.firmamobile.vaultindex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.KeyGenerator

internal fun newVaultKey() = KeyGenerator.getInstance("HmacSHA256").apply { init(256) }.generateKey()

class VaultIndexTest {
    private val key = newVaultKey()

    @Test
    fun matchesAllWordsRegardlessOfCaseAccentsAndPunctuation() {
        val first = VaultIndex.empty(key).add(key, "Padrón municipal · MÁLAGA 2026")
        val next = first.index.add(key, "Málaga alquiler 2026")
        assertEquals(listOf(first.id), next.index.findWords(key, "PAdro\u0301n/malaga"))
        assertEquals(listOf(first.id, next.id), next.index.findWords(key, "2026 málaga 2026"))
        assertTrue(next.index.findWords(key, "Padró").isEmpty())
        assertTrue(next.index.findWords(key, " ... ").isEmpty())
    }
}
