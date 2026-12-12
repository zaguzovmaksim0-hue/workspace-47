package dev.junta.firmamobile.afirma.external

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.afirma.servlet.AfirmaDocumentOutput
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveOutcome
import dev.junta.firmamobile.afirma.servlet.FileChoice
import dev.junta.firmamobile.afirma.servlet.saveVerified
import dev.junta.firmamobile.signing.LocalSignature
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class AfirmaCreateDocumentTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val contract get() = AfirmaCreateDocument(context, AfirmaDocumentOutput("Firma.xsig", "application/xml"))

    @Test fun pickerReceivesOnlyAnOutputSuggestionAndLocalOpenableFilter() {
        val picker = contract.createIntent(context, Unit)
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, picker.action)
        assertTrue(picker.hasCategory(Intent.CATEGORY_OPENABLE))
        assertEquals("application/octet-stream", picker.type)
        assertEquals("Firma.xsig", picker.getStringExtra(Intent.EXTRA_TITLE))
        assertTrue(picker.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
        assertEquals(setOf(Intent.EXTRA_TITLE, Intent.EXTRA_LOCAL_ONLY), picker.extras?.keySet())
        assertNull(picker.clipData)
        assertNull(picker.data)
        assertEquals(0, picker.flags)
    }

    @Test fun requiresOneDocumentWithTransientReadAndWriteGrantsAndNoAlternateUri() {
        assertEquals(FileChoice.Cancelled, contract.parseResult(Activity.RESULT_CANCELED, null))
        val selected = contract.parseResult(Activity.RESULT_OK, chosen())
        assertTrue(selected is FileChoice.Selected)
        assertFalse(selected.toString().contains("private"))
        listOf(
            null, Intent(), chosen().setFlags(0), chosen().setFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            chosen().setFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION),
            chosen().addFlags(Intent.FLAG_GRANT_PREFIX_URI_PERMISSION),
            chosen().apply { clipData = ClipData.newRawUri("extra", data) },
            chosen().apply { selector = Intent() },
            chosen("file:///not/allowed"), chosen("https://files.example/document/a"),
            chosen("content://files.example/tree/root"), chosen("content://files.example/document/a#other"),
            chosen("content://files.example/document/"), chosen("content://files.example/document/a?option=1"),
        ).forEach { assertEquals(FileChoice.Failed, contract.parseResult(Activity.RESULT_OK, it)) }
        assertEquals(FileChoice.Failed, contract.parseResult(Activity.RESULT_FIRST_USER, chosen()))
    }

    @Test fun staleSizeNeverAuthorizesOverwritingAnOccupiedDestination() = runBlocking {
        FixtureDocuments(context).use { provider ->
            val original = "prior draft".encodeToByteArray()
            provider.output.writeBytes(original)
            for (stale in listOf(false, true)) {
                provider.outputSize = { if (stale) 0L else provider.output.length() }
                val result = contract.parseResult(Activity.RESULT_OK, chosen(provider.outputUri.toString()))
                val target = (result as FileChoice.Selected).destination
                val outcome = LocalSignature("synthetic signature".encodeToByteArray()).use { target.saveVerified(it) }
                assertArrayEquals(original, provider.output.readBytes())
                assertEquals(AfirmaSaveOutcome.FAILED, outcome)
                assertEquals(if (stale) 1 else 0, provider.writes.get())
                assertEquals(0, provider.checks.get())
            }
        }
    }

    @Test fun unknownSizeOrUnsupportedAppendCannotFallBackToTruncation() = runBlocking {
        for (unknown in listOf(true, false)) {
            FixtureDocuments(context).use { provider ->
                provider.outputSize = { if (unknown) null else 0L }
                provider.rejectAppend = true
                val result = contract.parseResult(Activity.RESULT_OK, chosen(provider.outputUri.toString()))
                val target = (result as FileChoice.Selected).destination
                val outcome = LocalSignature(byteArrayOf(1, 2, 3)).use { target.saveVerified(it) }
                assertEquals(AfirmaSaveOutcome.FAILED, outcome)
                assertEquals(if (unknown) emptyList() else listOf("wa"), provider.outputModes)
                assertEquals(0L, provider.output.length())
                assertEquals(0, provider.checks.get())
            }
        }
    }

    private fun chosen(uri: String = "content://test.documents/document/private%3AFirma.xsig") =
        Intent().setData(Uri.parse(uri)).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
}
