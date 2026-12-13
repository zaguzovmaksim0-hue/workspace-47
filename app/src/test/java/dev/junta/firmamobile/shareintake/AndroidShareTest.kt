package dev.junta.firmamobile.shareintake

import android.app.Application
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class AndroidShareTest {
    private val first = Uri.parse(FIRST)
    private val second = Uri.parse(SECOND)

    private fun request(action: String) = Intent(action).apply {
        type = PDF
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    @Test
    fun viewAndSendSupportUriAndMirroredClipWithoutDoubleCounting() {
        val view = request(Intent.ACTION_VIEW).setDataAndType(first, PDF)
        val send = request(Intent.ACTION_SEND).apply {
            putExtra(Intent.EXTRA_STREAM, first)
            clipData = ClipData.newRawUri(null, first)
        }
        val clips = request(Intent.ACTION_SEND).apply { clipData = ClipData.newRawUri(null, first) }
        for (intent in listOf(view, send, clips)) {
            val input = LocalShares()
            assertEquals(ShareRoute.REVIEW_PDF, review(planAndroidShare(intent, input)).single().kind.route)
            assertEquals(listOf(FIRST), input.opened)
        }
    }

    @Test
    fun preserveMultipleOrderAndDoNotGrantOrLaunchAnythingOnTheCallersBehalf() {
        val input = LocalShares()
        val batch = request(Intent.ACTION_SEND_MULTIPLE).apply {
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(second, first))
            clipData = ClipData.newRawUri(null, second).apply { addItem(ClipData.Item(first)) }
        }
        assertEquals(2, review(planAndroidShare(batch, input)).size)
        assertEquals(listOf(SECOND, FIRST), input.opened)
        batch.flags = Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        rejects(ShareIssue.READ_DENIED, planAndroidShare(batch, input))
        assertEquals(Intent.FLAG_GRANT_WRITE_URI_PERMISSION, batch.flags)
        assertEquals(2, input.opened.size)
    }

    @Test
    fun refuseDisagreementMalformedStreamAndNestedIntentWithoutCallingTheResolver() {
        val input = LocalShares()
        val mixed = request(Intent.ACTION_SEND).apply {
            putExtra(Intent.EXTRA_STREAM, first)
            clipData = ClipData.newRawUri(null, second)
        }
        val invalid = request(Intent.ACTION_SEND).apply {
            putExtra(Intent.EXTRA_STREAM, FIRST)
            clipData = ClipData.newRawUri(null, first)
        }
        val nested = request(Intent.ACTION_SEND).apply {
            clipData = ClipData.newIntent(null, request(Intent.ACTION_VIEW))
        }
        for (intent in listOf(mixed, invalid, nested)) {
            rejects(ShareIssue.CONFLICTING_URIS, planAndroidShare(intent, input))
        }
        assertEquals(0, input.queried.size)
    }
}
