package dev.junta.firmamobile.afirma.external

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.afirma.servlet.OpenChoice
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
class AfirmaOpenDocumentTest {
    @Test fun selectionIsLocalSingleReadOnlyAndInertUntilTheNextReview() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val contract = AfirmaOpenDocument(context)
        val intent = contract.createIntent(context, Unit)
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, intent.action)
        assertTrue(intent.hasCategory(Intent.CATEGORY_OPENABLE))
        assertTrue(intent.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
        assertEquals(setOf(Intent.EXTRA_LOCAL_ONLY), intent.extras?.keySet())
        assertNull(intent.data)
        assertNull(intent.clipData)
        assertEquals(0, intent.flags)
        val response = Intent().setData(Uri.parse("content://test.documents/document/private-test"))
        assertEquals(OpenChoice.Cancelled, contract.parseResult(Activity.RESULT_CANCELED, null))
        assertEquals(OpenChoice.Failed, contract.parseResult(Activity.RESULT_OK, response))
        response.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val selected = contract.parseResult(Activity.RESULT_OK, response)
        assertTrue(selected is OpenChoice.Selected)
        assertFalse(selected.toString().contains("private-test"))
        assertEquals(OpenChoice.Failed, contract.parseResult(Activity.RESULT_OK,
            response.setData(Uri.parse("https://test.example/not-a-document"))))
    }
}
