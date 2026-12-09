package dev.junta.firmamobile.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import dev.junta.firmamobile.signing.LocalSigningDestination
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
        val intent = localSignatureShareIntent(destination)
        val uri = Uri.parse(destination.uri)
        assertEquals(Intent.ACTION_SEND, intent.action)
        assertEquals("application/pkcs7-signature", intent.type)
        assertEquals(uri, intent.extras?.get(Intent.EXTRA_STREAM))
        assertEquals(1, intent.clipData?.itemCount)
        assertEquals(uri, intent.clipData?.getItemAt(0)?.uri)
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals(0, intent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }

    @Test
    fun missingTargetAndPermissionErrorDoNotCrash() {
        assertFalse(tryShareLocalSignature { throw ActivityNotFoundException("no target") })
        assertFalse(tryShareLocalSignature { throw SecurityException("no permission") })
        assertTrue(tryShareLocalSignature {})
    }
}
