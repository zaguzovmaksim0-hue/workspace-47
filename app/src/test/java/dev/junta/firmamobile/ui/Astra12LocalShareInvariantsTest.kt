package dev.junta.firmamobile.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.signing.LocalSigningDestination
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class Astra12LocalShareInvariantsTest {
    @Test
    fun onlyTheSavedDocumentReachesTheChooser() {
        val launcher = RecordingLauncher()
        val invalid = listOf(
            "", "file:///saved", "https://portal.example/saved", "content:document", "content:///saved",
            "content://", "content://provider", "content://provider/doc\n1", "content://provider/doc%0a1",
            "content://provider/document/1?label=%C2%85", "content://provider/document/1#%E2%80%A9",
            "content://provider/document/1%E2%80%AE", "content://provider/document/\u2067id",
            "content://one%2Ftwo/document/1", "content://provider%20name/document/1",
        )
        invalid.forEach { raw ->
            assertFalse(raw, shareLocalSignature(launcher, LocalSigningDestination(raw, "firma.csig")))
        }
        assertTrue(launcher.attempts.isEmpty())
    }

    @Test
    fun aProviderMayUseUnicodeAndLiteralPercentInItsOpaqueDocumentId() {
        val raw = "content://10@provider/doc/%C3%B1-%F0%9F%91%A9%E2%80%8D%F0%9F%92%BB%250D"
        assertShare(localSignatureShareIntent(LocalSigningDestination(raw, "Xunta.xsig")), Uri.parse(raw),
            "application/xml")
    }

    @Test
    fun grantsOnlyOneReadAndLabelsTheClipWithTheSafeBasename() {
        val cases = mapOf(
            "folder/Declaración\u202e.PDF" to ("Declaración.PDF" to "application/pdf"),
            "folder\\Justificante.xSig" to ("Justificante.xSig" to "application/xml"),
            "firmado.pdf.CSIG" to ("firmado.pdf.CSIG" to CMS),
            "justificante" to ("justificante" to CMS),
        )
        cases.forEach { (name, expected) ->
            val destination = LocalSigningDestination(VALID_URI, name)
            val intent = localSignatureShareIntent(destination)
            assertShare(intent, Uri.parse(VALID_URI), expected.second)
            assertEquals(expected.first, intent.clipData!!.description.label.toString())
        }
    }

    @Test
    fun chooserFailureDoesNotConsumeTheSavedSignatureOrRelabelCmsWhenRenamed() {
        val destination = LocalSigningDestination(VALID_URI, "nombre elegido.pdf")
        val launcher = RecordingLauncher()
        for (failure in listOf(ActivityNotFoundException(), SecurityException())) {
            launcher.failure = failure
            assertFalse(shareLocalSignature(launcher, destination))
        }
        launcher.failure = null
        assertTrue(shareLocalSignature(launcher, destination))
        assertEquals(3, launcher.attempts.size)
        launcher.attempts.forEach { chooser ->
            assertEquals(Intent.ACTION_CHOOSER, chooser.action)
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, chooser.flags and URI_GRANTS)
            @Suppress("DEPRECATION")
            val payload = checkNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
            assertShare(payload, Uri.parse(VALID_URI), CMS)
        }
    }

    @Test
    fun seededLabelsAndSafAddressesPreserveTheDocumentAndOnlyGrantRead() {
        val random = Random(120_606)
        val suffixes = mapOf("csig" to CMS, "pdf" to "application/pdf", "xsig" to "application/xml")
        val accents = listOf("A Coruña", "L’Escala", "Jerez", "Eibar", "🙂")
        val marks = listOf("\u0000", "\u007f", "\u0085", "\u2028", "\u2029", "\u202e", "")
        val controls = listOf("\r", "%00", "%0D", "%0a", "%7F", "%C2%85", "%E2%80%A8", "%E2%81%A7", "%D8%9C")
        repeat(512) {
            val (suffix, mime) = suffixes.entries.random(random)
            val dir = listOf("carpeta/", "privado\\", "").random(random)
            val stem = accents.random(random).repeat(random.nextInt(1, 70)) + marks.random(random)
            val name = dir + stem + "." + if (random.nextBoolean()) suffix.uppercase() else suffix
            val destination = LocalSigningDestination(VALID_URI, name)
            val intent = localSignatureShareIntent(destination)
            assertShare(intent, Uri.parse(VALID_URI), mime)
            val label = intent.clipData!!.description.label.toString()
            assertTrue(label.isNotBlank() && label.toByteArray(Charsets.UTF_8).size <= 180)
            assertTrue(label.endsWith(".$suffix", ignoreCase = true))
            assertTrue(label.none { it.isISOControl() || it in "/\\\u2028\u2029\u202e" })
            val bad = destination.copy(uri = VALID_URI + controls.random(random))
            assertFalse(tryShareLocalSignature { localSignatureShareIntent(bad) })
        }
    }

    private fun assertShare(intent: Intent, uri: Uri, mime: String) {
        assertEquals(Intent.ACTION_SEND, intent.action)
        assertEquals(mime, intent.type)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags)
        @Suppress("DEPRECATION")
        assertEquals(uri, intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        val clip = checkNotNull(intent.clipData)
        assertEquals(1, clip.itemCount)
        assertEquals(uri, clip.getItemAt(0).uri)
        assertEquals(1, clip.description.mimeTypeCount)
        assertEquals(mime, clip.description.getMimeType(0))
    }

    private class RecordingLauncher : ContextWrapper(ApplicationProvider.getApplicationContext<Context>()) {
        val attempts = mutableListOf<Intent>()
        var failure: RuntimeException? = null

        override fun startActivity(intent: Intent) {
            attempts += intent
            failure?.let { throw it }
        }
    }

    private companion object {
        const val CMS = "application/pkcs7-signature"
        const val VALID_URI = "content://com.android.externalstorage.documents/document/primary%3ADescargas%2F2026%250A"
        const val URI_GRANTS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
            Intent.FLAG_GRANT_PREFIX_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
    }
}
