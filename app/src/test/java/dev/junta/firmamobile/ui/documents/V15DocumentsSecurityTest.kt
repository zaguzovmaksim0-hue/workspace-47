package dev.junta.firmamobile.ui.documents

import android.app.Application
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import com.tom_roush.pdfbox.pdmodel.PDDocument
import dev.junta.firmamobile.afirma.servlet.NativePadesEngine
import dev.junta.firmamobile.afirma.servlet.nativePadesFixture
import dev.junta.firmamobile.certificate.CertificateSession
import dev.junta.firmamobile.shareintake.FIRST
import dev.junta.firmamobile.shareintake.LocalShares
import dev.junta.firmamobile.shareintake.pdf
import dev.junta.firmamobile.shareintake.projectIncomingShare
import dev.junta.firmamobile.shareintake.validatedUris
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.freshSyntheticIdentity
import dev.junta.firmamobile.signing.share.ShareSignEntryActivity
import dev.junta.firmamobile.signing.share.ShareSignRequest
import dev.junta.firmamobile.signing.share.allowedSource
import dev.junta.firmamobile.ui.offlineverification.inspectEvidence
import java.time.Clock
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class V15DocumentsSecurityTest {
    @Test
    fun onlySingleConsistentReadOnlyGrantReachesHome() {
        val uri = Uri.parse(FIRST)
        val incoming = Intent(Intent.ACTION_SEND).setType(PDF_TYPE).putExtra(Intent.EXTRA_STREAM, uri)
        assertTrue(runCatching { projectIncomingShare(incoming, 1) }.isFailure)
        incoming.flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
        incoming.clipData = ClipData.newRawUri(null, uri)
        assertEquals(FIRST, projectIncomingShare(incoming, 1).validatedUris(1).single())
        incoming.clipData = ClipData.newRawUri(null, Uri.parse("content://other.documents/other"))
        assertTrue(runCatching { projectIncomingShare(incoming, 1).validatedUris(1) }.isFailure)
        val launcher = ShareSignEntryActivity.buildLauncherIntent(Intent(Intent.ACTION_MAIN), uri)
        assertEquals(Intent.ACTION_MAIN, launcher.action)
        assertEquals(uri, launcher.clipData!!.getItemAt(0).uri)
        assertTrue(launcher.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals(0, launcher.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        assertNull(launcher.extras)
    }

    @Test
    fun shareIsBoundToTheGrantedBytesInsteadOfJustTheFileName() {
        val request = ShareSignRequest(FIRST, PDF_TYPE)
        val sender = LocalShares()
        val selection = checkNotNull(request.review(sender))
        assertArrayEquals(pdf(), selection.readConfirmed(sender))
        sender.stream = { pdf("B").inputStream() }
        assertNull(selection.readConfirmed(sender))
        sender.allowed = { false }
        assertNull(selection.readConfirmed(sender))
        assertNull(request.review(sender))
        assertFalse(allowedSource(Uri.parse("file:///storage/emulated/0/file"), "test"))
        assertFalse(allowedSource(Uri.parse("content://test.files/private"), "test"))
    }

    @Test
    fun everyReadBoundIsInclusiveAndNeverSilentlyTruncates() = runBlocking {
        for (cap in listOf(1, 8, 8191, 8192, 8193, 16384)) {
            val expected = ByteArray(cap) { it.toByte() }
            assertArrayEquals(expected, readBounded(expected.inputStream(), cap))
            assertTrue(runCatching { readBounded((expected + 1.toByte()).inputStream(), cap) }.isFailure)
            assertTrue(runCatching { readBounded(byteArrayOf().inputStream(), cap) }.isFailure)
        }
    }

    @Test
    fun changedDocumentAndRelockedCertificateInvalidateReviewEvenWithIdenticalIdentity() {
        val identity = freshSyntheticIdentity()
        val clock = Clock.fixed(identity.certificate.notBefore.toInstant().plusSeconds(60), ZoneOffset.UTC)
        val session = CertificateSession(clock)
        session.unlock(identity)
        val original = nativePadesFixture()
        val file = DocumentFile(Uri.parse(FIRST), "Test.pdf", original)
        DocumentApproval(session, file, checkNotNull(session.signingSnapshot()), "").use { approved ->
            original[1] = 1
            assertTrue(runCatching { approved.sign(null, clock) }.isFailure)
        }
        assertTrue(original.all { it == 0.toByte() })
        val next = DocumentFile(Uri.parse(FIRST), "Test.pdf", nativePadesFixture())
        DocumentApproval(session, next, checkNotNull(session.signingSnapshot()), "").use { approved ->
            session.lock()
            session.unlock(identity)
            assertTrue(runCatching { approved.sign(null, clock) }.isFailure)
        }
    }

    @Test
    fun signingUsesRealPadesOneTimeAndReceiptHasItsOwnDistinctHash() {
        val identity = freshSyntheticIdentity()
        val clock = Clock.fixed(identity.certificate.notBefore.toInstant().plusSeconds(60), ZoneOffset.UTC)
        val session = CertificateSession(clock)
        session.unlock(identity)
        val original = nativePadesFixture()
        val file = DocumentFile(Uri.parse(FIRST), "Test.pdf", original)
        DocumentApproval(session, file, checkNotNull(session.signingSnapshot()), "").use { approved ->
            val copy = approved.sign(null, clock)
            copy.use {
                val bytes = copy.output.bytes
                val algorithm = SigningAlgorithm.SHA256_WITH_RSA
                assertTrue(NativePadesEngine(clock).verify(bytes, original, identity.certificate, algorithm))
                assertEquals(bytes.documentDigest(), copy.metadata.sha256Hex)
                assertEquals(1, inspectEvidence(bytes, null, false, true)?.count)
                assertTrue(runCatching { approved.sign(null, clock) }.isFailure)
                val (receipt, hash) = copy.localReceipt(RuntimeEnvironment.getApplication())
                receipt.use {
                    assertFalse(bytes.documentDigest() == hash)
                    assertEquals(receipt.bytes.documentDigest(), hash)
                    PDDocument.load(receipt.bytes).use { pdf -> assertEquals(1, pdf.numberOfPages) }
                }
            }
            assertTrue(copy.output.bytes.all { it == 0.toByte() })
        }
    }
}
