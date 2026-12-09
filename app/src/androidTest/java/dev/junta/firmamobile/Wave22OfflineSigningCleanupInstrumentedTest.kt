package dev.junta.firmamobile

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave22OfflineSigningCleanupInstrumentedTest {
    private val uri = Uri.parse("content://media/external_primary/downloads/1")

    @Test
    fun publishedDeleteDoesNotRetryOrQuery() {
        val calls = mutableListOf<Boolean>()
        wave22DeleteDocument(uri, { calls.add(it); 1 }, { error("Unexpected absence query") })
        assertEquals(listOf(false), calls)
    }

    @Test
    fun pendingDeleteRetriesIncludingPending() {
        val calls = mutableListOf<Boolean>()
        wave22DeleteDocument(uri, { calls.add(it); if (it) 1 else 0 }, { error("Unexpected absence query") })
        assertEquals(listOf(false, true), calls)
    }

    @Test
    fun zeroDeletesRequireVerifiedAbsence() {
        for (absent in listOf(false, true)) {
            val calls = mutableListOf<String>()
            val cleanup = {
                wave22DeleteDocument(
                    uri,
                    { calls.add(if (it) "pending" else "normal"); 0 },
                    { calls.add("query"); absent },
                )
            }
            if (absent) cleanup() else assertThrows(IllegalStateException::class.java) { cleanup() }
            assertEquals(listOf("normal", "pending", "query"), calls)
        }
    }

    @Test
    fun unresolvedCleanupPreservesPrimaryFailure() {
        val primary = IllegalArgumentException("write failed")
        val thrown = assertThrows(IllegalArgumentException::class.java) {
            wave22WithCleanup({ wave22DeleteDocument(uri, { 0 }, { false }) }) { throw primary }
        }
        assertSame(primary, thrown)
        assertEquals(1, thrown.suppressed.size)
        assertEquals("Fixture URI not deleted: $uri", thrown.suppressed.single().message)
    }
}
