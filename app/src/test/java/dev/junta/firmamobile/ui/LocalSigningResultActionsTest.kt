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
class LocalSigningResultActionsTest {
    @Test
    fun sharesOnlySavedSignatureWithReadGrantAndClipData() {
        val destination = LocalSigningDestination("content://provider/saved", "signed.csig")
        assertPayload(destination, localSignatureShareIntent(destination))
    }

    @Test
    fun missingTargetPermissionAndIllegalArgumentDoNotCrash() {
        assertFalse(tryShareLocalSignature { throw ActivityNotFoundException("no target") })
        assertFalse(tryShareLocalSignature { throw SecurityException("no permission") })
        assertFalse(tryShareLocalSignature { throw IllegalArgumentException("bad chooser") })
        assertTrue(tryShareLocalSignature {})
    }

    @Test
    fun invalidUriFailsBeforeLaunch() {
        val launcher = RecordingLauncher()
        for (uri in listOf("", "file:///saved.csig", "https://provider/saved", "relative.csig")) {
            val destination = LocalSigningDestination(uri, "signed.csig")
            assertFalse(shareLocalSignature(launcher, destination))
            assertEquals(uri, destination.uri)
            assertEquals("signed.csig", destination.name)
        }
        assertTrue(launcher.attempts.isEmpty())
    }

    @Test
    fun everyLaunchFailureAllowsRetryWithSameSavedContentUri() {
        val destination = LocalSigningDestination("content://provider/saved%20signature", "signed.csig")
        for (failure in failures()) {
            val launcher = RecordingLauncher()
            launcher.failure = failure
            assertFalse(shareLocalSignature(launcher, destination))
            launcher.failure = null
            assertTrue(shareLocalSignature(launcher, destination))
            assertEquals(2, launcher.attempts.size)
            launcher.attempts.forEach { assertChooser(destination, it) }
            assertEquals("content://provider/saved%20signature", destination.uri)
            assertEquals("signed.csig", destination.name)
        }
    }

    @Test
    fun seededUriAndLaunchFailureMatrixPreservesSavedDestination() {
        val random = Random(3405)
        repeat(256) {
            val valid = random.nextBoolean()
            val suffix = random.nextInt(1, Int.MAX_VALUE).toString()
            val uri = if (valid) "content://provider/saved%20$suffix" else
                listOf("file:///", "https://provider/", "relative/", "").random(random) + suffix
            val name = "signed-$suffix.csig"
            val destination = LocalSigningDestination(uri, name)
            val launcher = RecordingLauncher()
            launcher.failure = (failures() + listOf(null)).random(random)
            assertEquals(valid && launcher.failure == null, shareLocalSignature(launcher, destination))
            assertEquals(if (valid) 1 else 0, launcher.attempts.size)
            launcher.failure = null
            assertEquals(valid, shareLocalSignature(launcher, destination))
            assertEquals(if (valid) 2 else 0, launcher.attempts.size)
            launcher.attempts.forEach { assertChooser(destination, it) }
            assertEquals(uri, destination.uri)
            assertEquals(name, destination.name)
        }
    }

    private fun failures(): List<RuntimeException> = listOf(
        ActivityNotFoundException("no target"),
        SecurityException("no permission"),
        IllegalArgumentException("invalid launch"),
    )

    private fun assertChooser(destination: LocalSigningDestination, chooser: Intent) {
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        @Suppress("DEPRECATION")
        val payload = checkNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
        assertPayload(destination, payload)
        assertEquals(0, chooser.flags and FORBIDDEN_GRANTS)
    }

    private fun assertPayload(destination: LocalSigningDestination, intent: Intent) {
        val uri = Uri.parse(destination.uri)
        assertEquals(Intent.ACTION_SEND, intent.action)
        assertEquals("application/pkcs7-signature", intent.type)
        assertEquals(uri, intent.extras?.get(Intent.EXTRA_STREAM))
        assertEquals(1, intent.clipData?.itemCount)
        assertEquals(uri, intent.clipData?.getItemAt(0)?.uri)
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals(0, intent.flags and FORBIDDEN_GRANTS)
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
        const val FORBIDDEN_GRANTS =
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
    }
}
