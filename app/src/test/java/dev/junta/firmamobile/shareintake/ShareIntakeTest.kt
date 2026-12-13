package dev.junta.firmamobile.shareintake

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

internal const val FIRST = "content://fixture.documents/document/primary%3ADownload%2Ftest.pdf"
internal const val SECOND = "content://fixture.media/22"
internal const val PDF = "application/pdf"
internal const val VIEW = "android.intent.action.VIEW"
internal const val SEND = "android.intent.action.SEND"
internal const val MULTIPLE = "android.intent.action.SEND_MULTIPLE"

internal class LocalShares(
    var metadata: (String) -> ShareMetadata = { ShareMetadata("Informe.pdf", PDF) },
    var stream: (String) -> InputStream? = { pdf().inputStream() },
) : ShareResolver {
    var allowed: (String) -> Boolean = { true }
    val queried = mutableListOf<String>()
    val opened = mutableListOf<String>()

    override fun hasReadGrant(uri: String) = allowed(uri)

    override fun describe(uri: String): ShareMetadata {
        queried.add(uri)
        return metadata(uri)
    }

    override fun open(uri: String): InputStream? {
        opened.add(uri)
        return stream(uri)
    }
}

internal fun review(plan: SharePlan) = (plan as SharePlan.Review).documents

internal fun rejects(reason: ShareIssue, plan: SharePlan) {
    assertEquals(reason, (plan as SharePlan.Rejected).reason)
}

class ShareIntakeTest {
    private val open = ShareRequest(VIEW, PDF, true, dataUri = FIRST)
    private val pair = ShareRequest(MULTIPLE, "*/*", true, streams = listOf(FIRST, SECOND))

    @Test
    fun viewAndShareReviewTheSameOpaqueDocumentWithoutLoggingNamesOrUris() {
        val input = LocalShares()
        val send = ShareRequest(SEND, PDF, true, streams = listOf(FIRST), clips = listOf(FIRST))
        val clipOnly = ShareRequest(SEND, PDF, true, clips = listOf(FIRST))
        for (request in listOf(open, send, clipOnly)) {
            val plan = planShare(request, input)
            val document = review(plan).single()
            assertEquals(ShareKind.PDF, document.kind)
            assertEquals("Informe.pdf", document.name)
            assertEquals(pdf().size, document.size)
            assertArrayEquals(pdf(), document.readConfirmed(input))
            for (value in listOf(request, input.metadata(FIRST), plan, document)) {
                assertFalse(value.toString().contains(FIRST))
                assertFalse(value.toString().contains("Informe"))
            }
        }
        assertEquals(List(6) { FIRST }, input.opened)
    }

    @Test
    fun changingOrWithdrawingTheSourceDoesNotChangeAnAlreadyReviewedDocument() {
        val input = LocalShares()
        val document = review(planShare(open, input)).single()
        input.stream = { pdf("B").inputStream() }
        assertNull(document.readConfirmed(input))
        input.stream = { (pdf() + 0).inputStream() }
        assertNull(document.readConfirmed(input))
        input.stream = { pdf().dropLast(1).toByteArray().inputStream() }
        assertNull(document.readConfirmed(input))
        input.allowed = { false }
        assertNull(document.readConfirmed(input))
        assertEquals(4, input.opened.size)
    }

    @Test
    fun grantFlagNeverSubstitutesForIndividualReadAccessEvenLaterInABatch() {
        val input = LocalShares()
        rejects(ShareIssue.READ_DENIED, planShare(ShareRequest(VIEW, PDF, false, dataUri = FIRST), input))
        input.allowed = { it != SECOND }
        rejects(ShareIssue.READ_DENIED, planShare(pair, input))
        assertEquals(emptyList<String>(), input.queried)
        assertEquals(emptyList<String>(), input.opened)
    }

    @Test
    fun aWithdrawnGrantStopsTheBatchBeforeQueryingTheNextDocument() {
        val input = LocalShares()
        input.stream = {
            input.allowed = { uri -> uri == FIRST }
            pdf().inputStream()
        }
        rejects(ShareIssue.READ_DENIED, planShare(pair, input))
        assertEquals(listOf(FIRST), input.queried)
        assertEquals(listOf(FIRST), input.opened)
    }

    @Test
    fun refuseConflictingCarriersAndWrongActionShapesBeforeResolvingAnything() {
        val input = LocalShares()
        val both = listOf(FIRST, SECOND)
        val requests = listOf(
            ShareRequest("android.intent.action.EDIT", PDF, true, dataUri = FIRST),
            ShareRequest(VIEW, PDF, true, streams = listOf(FIRST)),
            ShareRequest(VIEW, PDF, true, dataUri = FIRST, streams = listOf(FIRST)),
            ShareRequest(SEND, PDF, true, dataUri = FIRST, streams = listOf(FIRST)),
            ShareRequest(SEND, PDF, true, streams = both),
            ShareRequest(SEND, PDF, true, streams = listOf(FIRST), clips = listOf(SECOND)),
            ShareRequest(MULTIPLE, PDF, true, streams = both, clips = both.reversed()),
            ShareRequest(MULTIPLE, PDF, true, clips = emptyList()),
            ShareRequest(MULTIPLE, PDF, true, streams = listOf(FIRST, FIRST)),
        )
        requests.forEach { assertEquals(true, planShare(it, input) is SharePlan.Rejected) }
        assertEquals(emptyList<String>(), input.queried)
    }

    @Test
    fun requireRealContentIdsAndKeepDocumentProviderEscapesOpaque() {
        val input = LocalShares()
        listOf(
            "file:///data/informe.pdf", "https://fixture.local/doc", "content:opaque",
            "content:///document", "content://source/", "content://s@source/id", "content://source:80/id",
            "content://source/../id", "content://source/%2e%2e%2Fid", "content://source/id%00",
            "content://source/id#part", "content://source/id%ZZ", "content://source/id%E2%80%AE",
        ).forEach { uri ->
            rejects(ShareIssue.INVALID_URI, planShare(ShareRequest(VIEW, PDF, true, dataUri = uri), input))
        }
        assertEquals(emptyList<String>(), input.queried)
        review(planShare(open, input))
        assertEquals(listOf(FIRST), input.opened)
    }

    @Test
    fun unreadableOrRevokedFilesFailTheWholeReviewAndCloseInput() {
        val input = LocalShares()
        var closed = 0
        input.stream = { uri ->
            object : ByteArrayInputStream(pdf()) {
                override fun close() {
                    closed++
                    if (uri == SECOND) throw IOException()
                }
            }
        }
        rejects(ShareIssue.UNREADABLE, planShare(pair, input))
        assertEquals(2, closed)
        input.stream = { null }
        rejects(ShareIssue.UNREADABLE, planShare(open, input))
        input.stream = { throw SecurityException() }
        rejects(ShareIssue.READ_DENIED, planShare(open, input))
    }
}
