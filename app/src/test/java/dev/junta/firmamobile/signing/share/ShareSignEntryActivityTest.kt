package dev.junta.firmamobile.signing.share

import android.app.Application
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.CancellationSignal
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "es-rES")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class ShareSignEntryActivityTest {
    private val app: Application
        get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        ShareSignAdmissionRegistry.resetForTest()
        ShareSignEntryActivity.uriReadGrantCheckerForTest = null
        ShadowToast.reset()
    }

    @After
    fun tearDown() {
        ShareSignEntryActivity.uriReadGrantCheckerForTest = null
        ShareSignAdmissionRegistry.resetForTest()
    }

    @Test
    fun rejectsActionSendMultipleEvenWithSingleGrantedContentUri() {
        val uri = Uri.parse("content://com.example.docs/single.pdf")
        ShareSignEntryActivity.uriReadGrantCheckerForTest = { true }
        val incoming = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "application/pdf"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(uri))
            clipData = ClipData.newRawUri(null, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        val controller = Robolectric.buildActivity(ShareSignEntryActivity::class.java, incoming).create()
        val activity = controller.get()

        assertTrue(activity.isFinishing)
        assertFalse(ShareSignAdmissionRegistry.current.hasPending())
        assertNull(shadowOf(activity).nextStartedActivity)
        assertEquals(app.getString(R.string.external_afirma_rejected), ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun rejectsActionSendWithoutReadUriGrantOrNonContentScheme() {
        val contentUri = Uri.parse("content://com.example.docs/ungranted.pdf")
        ShareSignEntryActivity.uriReadGrantCheckerForTest = { false }
        val ungranted = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, contentUri)
        }
        val ungrantedActivity = Robolectric.buildActivity(ShareSignEntryActivity::class.java, ungranted).create().get()
        assertTrue(ungrantedActivity.isFinishing)
        assertFalse(ShareSignAdmissionRegistry.current.hasPending())
        assertNull(shadowOf(ungrantedActivity).nextStartedActivity)
        assertEquals(app.getString(R.string.external_afirma_rejected), ShadowToast.getTextOfLatestToast())

        ShadowToast.reset()
        ShareSignEntryActivity.uriReadGrantCheckerForTest = { true }
        val fileIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, Uri.parse("file:///sdcard/Download/evil.pdf"))
        }
        val fileActivity = Robolectric.buildActivity(ShareSignEntryActivity::class.java, fileIntent).create().get()
        assertTrue(fileActivity.isFinishing)
        assertFalse(ShareSignAdmissionRegistry.current.hasPending())
        assertNull(shadowOf(fileActivity).nextStartedActivity)
        assertEquals(app.getString(R.string.external_afirma_rejected), ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun forwardsReadGrantAndClipDataForSingleValidatedContentUriWithoutUntrustedExtras() {
        val uri = Uri.parse("content://com.example.docs/contract.pdf")
        ShareSignEntryActivity.uriReadGrantCheckerForTest = { it == uri }
        val incoming = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra("untrusted_extra", "malicious")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }

        val activity = Robolectric.buildActivity(ShareSignEntryActivity::class.java, incoming).create().get()
        val launched = shadowOf(activity).nextStartedActivity

        assertTrue(activity.isFinishing)
        assertNotNull(launched)
        val launcher = requireNotNull(launched)
        assertTrue((launcher.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        assertEquals(0, launcher.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        assertEquals(0, launcher.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        assertNull(launcher.getStringExtra("untrusted_extra"))
        val forwardedClip = launcher.clipData
        assertNotNull(forwardedClip)
        assertEquals(1, forwardedClip?.itemCount)
        assertEquals(uri, forwardedClip?.getItemAt(0)?.uri)

        val delivered = ShareSignAdmissionRegistry.current.take()
        assertTrue(delivered is ShareSignDelivery.Fresh)
        assertEquals(listOf(uri.toString()), (delivered as ShareSignDelivery.Fresh).request.uris)
    }

    @Test
    fun boundedReaderHonorsAndroidCancellationSignalWithContentResolver() = runBlocking {
        val signal = CancellationSignal()
        signal.cancel()
        val reader = ShareSignBoundedReader(ioDispatcher = Dispatchers.Unconfined)
        val request = ShareSignRequest(
            uris = listOf("content://com.example.docs/cancelled.pdf"),
            mimeType = "application/pdf",
            unverifiedSourceLabel = "com.example.caller",
            isMultiple = false,
        )

        val result = reader.readBatch(request, app.contentResolver, signal)
        assertEquals(ShareSignReadResult.Rejected(ShareSignRejectionReason.READ_CANCELLED), result)
    }
}
