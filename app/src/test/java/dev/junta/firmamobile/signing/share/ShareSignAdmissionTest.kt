package dev.junta.firmamobile.signing.share

import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareSignAdmissionTest {

    @Test
    fun admitsPdfXmlAndXsigContentUris() {
        var now = 1_000L
        val admission = ShareSignAdmission(ttlNanos = 100L, nowNanos = { now })

        val pdf = request(
            uris = listOf("content://com.android.providers.downloads.documents/document/42"),
            mimeType = "application/pdf",
        )
        assertSame(ShareSignAdmissionResult.Admitted, admission.admit(pdf))
        val deliveredPdf = admission.take() as ShareSignDelivery.Fresh
        assertEquals(pdf.uris, deliveredPdf.request.uris)
        assertEquals("application/pdf", deliveredPdf.request.mimeType)
        assertTrue(deliveredPdf.request.requiresUserConfirmation)

        val appXml = request(
            uris = listOf("content://org.example.files/docs/factura"),
            mimeType = "application/xml; charset=utf-8",
        )
        assertSame(ShareSignAdmissionResult.Admitted, admission.admit(appXml))
        assertEquals("application/xml", (admission.take() as ShareSignDelivery.Fresh).request.mimeType)

        val textXml = request(
            uris = listOf("content://org.example.files/docs/invoice.xml"),
            mimeType = "text/xml",
        )
        assertSame(ShareSignAdmissionResult.Admitted, admission.admit(textXml))
        assertEquals("text/xml", (admission.take() as ShareSignDelivery.Fresh).request.mimeType)

        val xsigByExtension = request(
            uris = listOf("content://org.example.files/docs/facturae.XSIG"),
            mimeType = "application/octet-stream",
        )
        assertSame(ShareSignAdmissionResult.Admitted, admission.admit(xsigByExtension))
        assertTrue(admission.take() is ShareSignDelivery.Fresh)

        val mixedBatch = request(
            uris = listOf(
                "content://org.example.files/docs/a.pdf",
                "content://org.example.files/docs/b.xml",
                "content://org.example.files/docs/c.xsig",
            ),
            mimeType = "*/*",
            isMultiple = true,
        )
        assertSame(ShareSignAdmissionResult.Admitted, admission.admit(mixedBatch))
        assertEquals(3, (admission.take() as ShareSignDelivery.Fresh).request.uris.size)
    }

    @Test
    fun rejectsUnsupportedMimeTypes() {
        val admission = ShareSignAdmission(ttlNanos = 100L, nowNanos = { 0L })

        val image = request(
            uris = listOf("content://org.example.files/photo.jpg"),
            mimeType = "image/jpeg",
        )
        assertEquals(
            ShareSignAdmissionResult.Rejected(ShareSignRejectionReason.UNSUPPORTED_MIME_TYPE),
            admission.admit(image),
        )

        val opaqueOctetStream = request(
            uris = listOf("content://org.example.files/document/99"),
            mimeType = "application/octet-stream",
        )
        assertEquals(
            ShareSignAdmissionResult.Rejected(ShareSignRejectionReason.UNSUPPORTED_MIME_TYPE),
            admission.admit(opaqueOctetStream),
        )

        val mixedWithDisallowedExtension = request(
            uris = listOf(
                "content://org.example.files/ok.pdf",
                "content://org.example.files/payload.apk",
            ),
            mimeType = "*/*",
            isMultiple = true,
        )
        assertEquals(
            ShareSignAdmissionResult.Rejected(ShareSignRejectionReason.UNSUPPORTED_MIME_TYPE),
            admission.admit(mixedWithDisallowedExtension),
        )
        assertFalse(admission.hasPending())
    }

    @Test
    fun rejectsNonContentSchemesAndMalformedUris() {
        val admission = ShareSignAdmission(ttlNanos = 100L, nowNanos = { 0L })
        val invalidUris = listOf(
            "file:///sdcard/Download/doc.pdf",
            "https://example.test/doc.pdf",
            "http://example.test/doc.pdf",
            "afirma://sign?op=sign",
            "javascript:alert(1)",
            "content://",
            "content:///missing-authority.pdf",
            "content://org.example.files/a/../secret.pdf",
            "content://org.example.files/has space.pdf",
            "content://org.example.files/ctrl\n.pdf",
            "content://org.example.files/back\\slash.pdf",
            "content://org.example.files/" + "a".repeat(ShareSignAdmission.MAX_URI_CHARS),
        )

        for (badUri in invalidUris) {
            val result = admission.admit(
                request(uris = listOf(badUri), mimeType = "application/pdf"),
            )
            assertEquals(
                "Expected rejection for $badUri",
                ShareSignAdmissionResult.Rejected(ShareSignRejectionReason.INVALID_URI_SCHEME),
                result,
            )
        }

        val mixedBatchWithFileUri = request(
            uris = listOf(
                "content://org.example.files/ok.pdf",
                "file:///data/local/tmp/evil.pdf",
            ),
            mimeType = "application/pdf",
            isMultiple = true,
        )
        assertEquals(
            ShareSignAdmissionResult.Rejected(ShareSignRejectionReason.INVALID_URI_SCHEME),
            admission.admit(mixedBatchWithFileUri),
        )
        assertFalse(admission.hasPending())
    }

    @Test
    fun enforcesBatchCapAndEmptyRequestRejection() {
        val admission = ShareSignAdmission(
            ttlNanos = 100L,
            nowNanos = { 0L },
            maxFileCount = 20,
        )

        assertEquals(
            ShareSignAdmissionResult.Rejected(ShareSignRejectionReason.EMPTY_REQUEST),
            admission.admit(request(uris = emptyList(), mimeType = "application/pdf")),
        )

        val atLimit = (1..20).map { "content://org.example.files/doc_$it.pdf" }
        assertSame(
            ShareSignAdmissionResult.Admitted,
            admission.admit(request(uris = atLimit, mimeType = "application/pdf", isMultiple = true)),
        )
        assertEquals(20, (admission.take() as ShareSignDelivery.Fresh).request.uris.size)

        val overLimit = (1..21).map { "content://org.example.files/doc_$it.pdf" }
        assertEquals(
            ShareSignAdmissionResult.Rejected(ShareSignRejectionReason.TOO_MANY_FILES),
            admission.admit(request(uris = overLimit, mimeType = "application/pdf", isMultiple = true)),
        )
        assertFalse(admission.hasPending())
    }

    @Test
    fun enforcesMaxByteSizePerFile() {
        val maxBytes = 1_024L
        val admission = ShareSignAdmission(
            ttlNanos = 100L,
            nowNanos = { 0L },
            maxFileBytes = maxBytes,
        )
        val uri = "content://org.example.files/doc.pdf"

        assertTrue(admission.isFileSizeAllowed(1L))
        assertTrue(admission.isFileSizeAllowed(maxBytes))
        assertFalse(admission.isFileSizeAllowed(0L))
        assertFalse(admission.isFileSizeAllowed(-5L))
        assertFalse(admission.isFileSizeAllowed(maxBytes + 1L))

        assertEquals(
            ShareSignAdmissionResult.Rejected(ShareSignRejectionReason.FILE_TOO_LARGE),
            admission.admit(
                request(
                    uris = listOf(uri),
                    mimeType = "application/pdf",
                    fileSizesBytes = mapOf(uri to maxBytes + 1L),
                ),
            ),
        )
        assertEquals(
            ShareSignAdmissionResult.Rejected(ShareSignRejectionReason.INVALID_FILE_SIZE),
            admission.admit(
                request(
                    uris = listOf(uri),
                    mimeType = "application/pdf",
                    fileSizesBytes = mapOf(uri to 0L),
                ),
            ),
        )
        assertSame(
            ShareSignAdmissionResult.Admitted,
            admission.admit(
                request(
                    uris = listOf(uri),
                    mimeType = "application/pdf",
                    fileSizesBytes = mapOf(uri to maxBytes),
                ),
            ),
        )
    }

    @Test
    fun consumedStaleAndClockRollbackSlotsAreClearedAndNeverExecuted() {
        var now = 100L
        val admission = ShareSignAdmission(ttlNanos = 10L, nowNanos = { now })

        assertSame(ShareSignDelivery.None, admission.take())
        assertFalse(admission.hasPending())

        // Consumed slot is cleared immediately.
        assertSame(ShareSignAdmissionResult.Admitted, admission.admit(request(uris = listOf("content://a/1.pdf"))))
        assertTrue(admission.hasPending())
        now = 109L
        assertEquals(listOf("content://a/1.pdf"), (admission.take() as ShareSignDelivery.Fresh).request.uris)
        assertFalse(admission.hasPending())
        assertSame(ShareSignDelivery.None, admission.take())

        // Stale (expired) slot returns Stale and clears.
        assertSame(ShareSignAdmissionResult.Admitted, admission.admit(request(uris = listOf("content://a/2.pdf"))))
        now = 119L
        assertSame(ShareSignDelivery.Stale, admission.take())
        assertFalse(admission.hasPending())
        assertSame(ShareSignDelivery.None, admission.take())

        // Clock rollback returns Stale and clears.
        assertSame(ShareSignAdmissionResult.Admitted, admission.admit(request(uris = listOf("content://a/3.pdf"))))
        now = 50L
        assertSame(ShareSignDelivery.Stale, admission.take())
        assertFalse(admission.hasPending())

        // Explicit clear() removes pending slot.
        assertSame(ShareSignAdmissionResult.Admitted, admission.admit(request(uris = listOf("content://a/4.pdf"))))
        admission.clear()
        assertFalse(admission.hasPending())
        assertSame(ShareSignDelivery.None, admission.take())
    }

    @Test
    fun overwriteSemanticsProtectFreshSlotAndReplaceStaleSlot() {
        var now = 100L
        val admission = ShareSignAdmission(ttlNanos = 10L, nowNanos = { now })
        val first = request(uris = listOf("content://a/first.pdf"))
        val second = request(uris = listOf("content://a/second.pdf"))
        val replacement = request(uris = listOf("content://a/replacement.pdf"))

        assertSame(ShareSignAdmissionResult.Admitted, admission.admit(first))
        now = 105L
        assertEquals(
            ShareSignAdmissionResult.Rejected(ShareSignRejectionReason.BUSY),
            admission.admit(second),
        )
        // Fresh slot was not overwritten.
        assertEquals(first.uris, (admission.take() as ShareSignDelivery.Fresh).request.uris)

        // Once stale, a new request overwrites the expired slot cleanly.
        assertSame(ShareSignAdmissionResult.Admitted, admission.admit(first))
        now = 115L
        assertSame(ShareSignAdmissionResult.Admitted, admission.admit(replacement))
        assertEquals(replacement.uris, (admission.take() as ShareSignDelivery.Fresh).request.uris)
    }

    @Test
    fun launchPendingWithdrawsOnlyItsOwnSlotOnFailure() {
        var now = 0L
        val admission = ShareSignAdmission(ttlNanos = 10L, nowNanos = { now })
        val first = request(uris = listOf("content://a/first.pdf"))
        val second = request(uris = listOf("content://a/second.pdf"))

        // Launch failure withdraws own slot.
        assertEquals(
            ShareSignLaunchResult.UNAVAILABLE,
            admission.launchPending(first) { false },
        )
        assertFalse(admission.hasPending())

        // Launch rejection does not invoke launch callback.
        var called = false
        assertEquals(
            ShareSignLaunchResult.REJECTED,
            admission.launchPending(request(uris = listOf("file:///bad.pdf"))) {
                called = true
                true
            },
        )
        assertFalse(called)

        // If slot is consumed and replaced while launch() runs, failure must not clear the new slot.
        assertEquals(
            ShareSignLaunchResult.UNAVAILABLE,
            admission.launchPending(first) {
                assertTrue(admission.take() is ShareSignDelivery.Fresh)
                assertSame(ShareSignAdmissionResult.Admitted, admission.admit(second))
                false
            },
        )
        assertEquals(second.uris, (admission.take() as ShareSignDelivery.Fresh).request.uris)

        // Successful launch keeps the slot pending and rejects concurrent second launch as BUSY.
        assertEquals(ShareSignLaunchResult.OPENED, admission.launchPending(first) { true })
        assertEquals(ShareSignLaunchResult.BUSY, admission.launchPending(second) { true })
        assertEquals(first.uris, (admission.take() as ShareSignDelivery.Fresh).request.uris)
    }

    @Test
    fun neverAllowsAutoSignAndRedactsUrisInToString() {
        assertThrows(IllegalArgumentException::class.java) {
            ShareSignRequest(
                uris = listOf("content://secret.provider/private-tax-return.pdf"),
                mimeType = "application/pdf",
                sourceLabel = "secret.caller",
                isMultiple = false,
                requiresUserConfirmation = false,
            )
        }

        val req = request(
            uris = listOf("content://secret.provider/private-tax-return.pdf"),
            sourceLabel = "secret.caller",
        )
        assertFalse(req.toString().contains("private-tax-return"))
        assertFalse(req.toString().contains("secret.caller"))
        val delivery = ShareSignDelivery.Fresh(req)
        assertEquals("Fresh(count=1)", delivery.toString())
    }

    @Test
    fun concurrentAdmissionAllowsExactlyOneWinner() {
        val admission = ShareSignAdmission(ttlNanos = 60_000_000_000L, nowNanos = { 1_000L })
        val threads = 8
        val executor = Executors.newFixedThreadPool(threads)
        val ready = CountDownLatch(threads)
        val start = CountDownLatch(1)
        try {
            val futures = (1..threads).map { idx ->
                executor.submit(
                    Callable {
                        ready.countDown()
                        start.await()
                        admission.admit(request(uris = listOf("content://org.example.files/doc_$idx.pdf")))
                    },
                )
            }
            ready.await()
            start.countDown()
            val results = futures.map { it.get() }
            assertEquals(1, results.count { it is ShareSignAdmissionResult.Admitted })
            assertEquals(
                threads - 1,
                results.count { it == ShareSignAdmissionResult.Rejected(ShareSignRejectionReason.BUSY) },
            )
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun parserExtractsSingleAndMultipleRequestsAndSanitizesSourceLabel() {
        val single = ShareSignIntentParser.parseRaw(
            action = ShareSignIntentParser.ACTION_SEND,
            mimeType = "application/pdf",
            uris = listOf("content://org.example.files/one.pdf", "content://org.example.files/ignored.pdf"),
            sourceLabel = "com.example.mail\u0000\n",
        )
        assertNotNull(single)
        assertEquals(listOf("content://org.example.files/one.pdf"), single!!.uris)
        assertEquals("application/pdf", single.mimeType)
        assertEquals("com.example.mail", single.sourceLabel)
        assertFalse(single.isMultiple)
        assertTrue(single.requiresUserConfirmation)

        val multi = ShareSignIntentParser.parseRaw(
            action = ShareSignIntentParser.ACTION_SEND_MULTIPLE,
            mimeType = "text/xml",
            uris = listOf("content://org.example.files/1.xml", "content://org.example.files/2.xml"),
            sourceLabel = "x".repeat(200),
        )
        assertNotNull(multi)
        assertEquals(2, multi!!.uris.size)
        assertTrue(multi.isMultiple)
        assertEquals(128, multi.sourceLabel?.length)

        assertNull(
            ShareSignIntentParser.parseRaw(
                action = "android.intent.action.VIEW",
                mimeType = "application/pdf",
                uris = listOf("content://org.example.files/one.pdf"),
            ),
        )
        assertNull(
            ShareSignIntentParser.parseRaw(
                action = ShareSignIntentParser.ACTION_SEND,
                mimeType = "application/pdf",
                uris = emptyList(),
            ),
        )
    }

    private fun request(
        uris: List<String>,
        mimeType: String? = "application/pdf",
        sourceLabel: String? = "com.example.caller",
        isMultiple: Boolean = false,
        fileSizesBytes: Map<String, Long> = emptyMap(),
    ) = ShareSignRequest(
        uris = uris,
        mimeType = mimeType,
        sourceLabel = sourceLabel,
        isMultiple = isMultiple,
        fileSizesBytes = fileSizesBytes,
    )
}
