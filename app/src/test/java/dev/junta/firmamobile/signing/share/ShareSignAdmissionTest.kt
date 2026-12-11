package dev.junta.firmamobile.signing.share

import android.net.Uri
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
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
    fun admitsManifestAlignedPdfAndXmlContentUris() {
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
        assertFalse(deliveredPdf.request.isSourceVerified)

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

        val pdfBatch = request(
            uris = listOf(
                "content://org.example.files/docs/a.pdf",
                "content://org.example.files/docs/b.pdf",
                "content://com.android.externalstorage.documents/document/primary%3ADownload%2Fc.pdf",
            ),
            mimeType = "application/pdf",
            isMultiple = true,
        )
        assertSame(ShareSignAdmissionResult.Admitted, admission.admit(pdfBatch))
        assertEquals(3, (admission.take() as ShareSignDelivery.Fresh).request.uris.size)
    }

    @Test
    fun enforcesManifestMimeAlignmentAndRejectsWildcardsAndMultiXml() {
        val admission = ShareSignAdmission(ttlNanos = 100L, nowNanos = { 0L })
        val rejectedRequests = listOf(
            request(uris = listOf("content://org.example.files/photo.jpg"), mimeType = "image/jpeg"),
            request(uris = listOf("content://org.example.files/doc.pdf"), mimeType = "*/*"),
            request(uris = listOf("content://org.example.files/doc.pdf"), mimeType = "application/*"),
            request(uris = listOf("content://org.example.files/doc.pdf"), mimeType = "application/octet-stream"),
            request(uris = listOf("content://org.example.files/doc.pdf"), mimeType = null),
            request(uris = listOf("content://org.example.files/doc.xsig"), mimeType = "application/xsig"),
            request(
                uris = listOf("content://org.example.files/a.pdf", "content://org.example.files/b.pdf"),
                mimeType = "*/*",
                isMultiple = true,
            ),
            request(
                uris = listOf("content://org.example.files/a.xml", "content://org.example.files/b.xml"),
                mimeType = "application/xml",
                isMultiple = true,
            ),
            request(
                uris = listOf("content://org.example.files/a.xml", "content://org.example.files/b.xml"),
                mimeType = "text/xml",
                isMultiple = true,
            ),
        )

        for (candidate in rejectedRequests) {
            assertEquals(
                ShareSignAdmissionResult.Rejected(ShareSignRejectionReason.UNSUPPORTED_MIME_TYPE),
                admission.admit(candidate),
            )
        }
        assertFalse(admission.hasPending())
    }

    @Test
    fun rejectsNonContentSchemesEncodedTraversalAndNullBytes() {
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
            "content://org.example.files/a/%2e%2e/secret.pdf",
            "content://org.example.files/a/%2E%2E/secret.pdf",
            "content://org.example.files/a/.%2e/secret.pdf",
            "content://org.example.files/a/%252e%252e/secret.pdf",
            "content://org.example.files/a%2f..%2fsecret.pdf",
            "content://org.example.files/doc%00.pdf",
            "content://org.example.files/doc.pdf?x=%00",
            "content://org.example.files/a%5csecret.pdf",
            "content://org.example.files/bad%2",
            "content://0@org.example.files/doc.pdf",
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
    fun rejectsInternalAppOwnedAuthorities() {
        val admission = ShareSignAdmission(
            ttlNanos = 100L,
            nowNanos = { 0L },
            appPackageName = "dev.junta.firmamobile.qa",
        )
        val internalUris = listOf(
            "content://dev.junta.firmamobile/files/cert.pdf",
            "content://dev.junta.firmamobile.fileprovider/cache/receipt.pdf",
            "content://DEV.JUNTA.FIRMAMOBILE.FileProvider/cache/receipt.pdf",
            "content://dev.junta.firmamobile.qa/private/doc.pdf",
            "content://dev.junta.firmamobile.qa.provider/private/doc.pdf",
        )

        for (internalUri in internalUris) {
            assertEquals(
                "Expected internal authority rejection for $internalUri",
                ShareSignAdmissionResult.Rejected(ShareSignRejectionReason.INTERNAL_AUTHORITY),
                admission.admit(request(uris = listOf(internalUri), mimeType = "application/pdf")),
            )
        }
        assertFalse(admission.hasPending())
    }

    @Test
    fun enforcesBatchCapAndEmptyRequestRejection() {
        val admission = ShareSignAdmission(
            ttlNanos = 100L,
            nowNanos = { 0L },
            limits = ShareSignLimits(maxFileCount = 20),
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

        val overCount = (1..21).map { "content://org.example.files/doc_$it.pdf" }
        assertEquals(
            ShareSignAdmissionResult.Rejected(ShareSignRejectionReason.TOO_MANY_FILES),
            admission.admit(request(uris = overCount, mimeType = "application/pdf", isMultiple = true)),
        )
        assertFalse(admission.hasPending())
    }

    @Test
    fun enforcesPerFileAndTotalBatchByteCaps() {
        val maxFileBytes = 1_024L
        val maxBatchBytes = 2_048L
        val admission = ShareSignAdmission(
            ttlNanos = 100L,
            nowNanos = { 0L },
            limits = ShareSignLimits(maxFileBytes = maxFileBytes, maxBatchBytes = maxBatchBytes),
        )
        val uri1 = "content://org.example.files/doc1.pdf"
        val uri2 = "content://org.example.files/doc2.pdf"
        val uri3 = "content://org.example.files/doc3.pdf"

        assertTrue(admission.isFileSizeAllowed(maxFileBytes))
        assertFalse(admission.isFileSizeAllowed(0L))
        assertFalse(admission.isFileSizeAllowed(maxFileBytes + 1L))

        assertEquals(
            ShareSignAdmissionResult.Rejected(ShareSignRejectionReason.FILE_TOO_LARGE),
            admission.admit(
                request(uris = listOf(uri1), fileSizesBytes = mapOf(uri1 to maxFileBytes + 1L)),
            ),
        )
        assertEquals(
            ShareSignAdmissionResult.Rejected(ShareSignRejectionReason.INVALID_FILE_SIZE),
            admission.admit(request(uris = listOf(uri1), fileSizesBytes = mapOf(uri1 to 0L))),
        )
        assertEquals(
            ShareSignAdmissionResult.Rejected(ShareSignRejectionReason.BATCH_TOO_LARGE),
            admission.admit(
                request(
                    uris = listOf(uri1, uri2, uri3),
                    isMultiple = true,
                    fileSizesBytes = mapOf(uri1 to 1_000L, uri2 to 1_000L, uri3 to 100L),
                ),
            ),
        )
        assertSame(
            ShareSignAdmissionResult.Admitted,
            admission.admit(
                request(
                    uris = listOf(uri1, uri2),
                    isMultiple = true,
                    fileSizesBytes = mapOf(uri1 to maxFileBytes, uri2 to maxFileBytes),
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

        assertSame(ShareSignAdmissionResult.Admitted, admission.admit(request(uris = listOf("content://a/1.pdf"))))
        assertTrue(admission.hasPending())
        now = 109L
        assertEquals(listOf("content://a/1.pdf"), (admission.take() as ShareSignDelivery.Fresh).request.uris)
        assertFalse(admission.hasPending())
        assertSame(ShareSignDelivery.None, admission.take())

        assertSame(ShareSignAdmissionResult.Admitted, admission.admit(request(uris = listOf("content://a/2.pdf"))))
        now = 119L
        assertSame(ShareSignDelivery.Stale, admission.take())
        assertFalse(admission.hasPending())
        assertSame(ShareSignDelivery.None, admission.take())

        assertSame(ShareSignAdmissionResult.Admitted, admission.admit(request(uris = listOf("content://a/3.pdf"))))
        now = 50L
        assertSame(ShareSignDelivery.Stale, admission.take())
        assertFalse(admission.hasPending())

        assertSame(ShareSignAdmissionResult.Admitted, admission.admit(request(uris = listOf("content://a/4.pdf"))))
        admission.clear()
        assertFalse(admission.hasPending())
        assertSame(ShareSignDelivery.None, admission.take())
    }

    @Test
    fun overwriteSemanticsProtectFreshSlotAndLaunchPendingWithdrawsOnlyOwnSlot() {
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
        assertEquals(first.uris, (admission.take() as ShareSignDelivery.Fresh).request.uris)

        assertSame(ShareSignAdmissionResult.Admitted, admission.admit(first))
        now = 115L
        assertSame(ShareSignAdmissionResult.Admitted, admission.admit(replacement))
        assertEquals(replacement.uris, (admission.take() as ShareSignDelivery.Fresh).request.uris)

        assertEquals(ShareSignLaunchResult.UNAVAILABLE, admission.launchPending(first) { false })
        assertFalse(admission.hasPending())

        var called = false
        assertEquals(
            ShareSignLaunchResult.REJECTED,
            admission.launchPending(request(uris = listOf("file:///bad.pdf"))) {
                called = true
                true
            },
        )
        assertFalse(called)

        assertEquals(
            ShareSignLaunchResult.UNAVAILABLE,
            admission.launchPending(first) {
                assertTrue(admission.take() is ShareSignDelivery.Fresh)
                assertSame(ShareSignAdmissionResult.Admitted, admission.admit(second))
                false
            },
        )
        assertEquals(second.uris, (admission.take() as ShareSignDelivery.Fresh).request.uris)

        assertEquals(ShareSignLaunchResult.OPENED, admission.launchPending(first) { true })
        assertEquals(ShareSignLaunchResult.BUSY, admission.launchPending(second) { true })
        assertEquals(first.uris, (admission.take() as ShareSignDelivery.Fresh).request.uris)
    }

    @Test
    fun neverAllowsAutoSignRedactsSensitiveFieldsAndMarksSourceUnverified() {
        assertThrows(IllegalArgumentException::class.java) {
            ShareSignRequest(
                uris = listOf("content://secret.provider/private-tax-return.pdf"),
                mimeType = "application/pdf",
                unverifiedSourceLabel = "secret.caller",
                isMultiple = false,
                requiresUserConfirmation = false,
            )
        }

        val req = request(
            uris = listOf("content://secret.provider/private-tax-return.pdf"),
            unverifiedSourceLabel = "secret.caller",
        )
        assertFalse(req.isSourceVerified)
        assertFalse(req.toString().contains("private-tax-return"))
        assertFalse(req.toString().contains("secret.caller"))
        assertTrue(req.toString().contains("isSourceVerified=false"))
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
    fun zeroIpcParserExtractsNormalizedRequestsAndFiltersMixedTypeParcelables() {
        val single = ShareSignIntentParser.parseRaw(
            action = ShareSignIntentParser.ACTION_SEND,
            mimeType = "application/pdf; charset=utf-8",
            uris = listOf("content://org.example.files/one.pdf", "content://org.example.files/ignored.pdf"),
            unverifiedSourceLabel = "com.example.mail\u0000\n",
        )
        assertNotNull(single)
        assertEquals(listOf("content://org.example.files/one.pdf"), single!!.uris)
        assertEquals("application/pdf", single.mimeType)
        assertEquals("com.example.mail", single.unverifiedSourceLabel)
        assertFalse(single.isSourceVerified)
        assertTrue(single.fileSizesBytes.isEmpty())
        assertFalse(single.isMultiple)
        assertTrue(single.requiresUserConfirmation)

        val multi = ShareSignIntentParser.parseRaw(
            action = ShareSignIntentParser.ACTION_SEND_MULTIPLE,
            mimeType = "application/pdf",
            uris = listOf("content://org.example.files/1.pdf", "content://org.example.files/2.pdf"),
            unverifiedSourceLabel = "x".repeat(200),
        )
        assertNotNull(multi)
        assertEquals(2, multi!!.uris.size)
        assertTrue(multi.isMultiple)
        assertEquals(128, multi.unverifiedSourceLabel?.length)
        assertTrue(multi.fileSizesBytes.isEmpty())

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

        val mixedForUri = listOf<Any?>("not-a-uri", 42, null, Any())
        assertTrue(ShareSignIntentParser.filterSafeParcelables(mixedForUri, Uri::class.java, 20).isEmpty())

        val mixedStrings = listOf<Any?>("content://a/1.pdf", 42, null, "content://a/2.pdf", "content://a/3.pdf")
        assertEquals(
            listOf("content://a/1.pdf", "content://a/2.pdf"),
            ShareSignIntentParser.filterSafeParcelables(mixedStrings, String::class.java, 2),
        )
    }

    @Test
    fun boundedReaderValidatesBeforeIpcAndSniffsPdfAndSafeXml() = runBlocking {
        val reader = ShareSignBoundedReader(
            limits = ShareSignLimits(maxFileCount = 5, maxFileBytes = 64L, maxBatchBytes = 100L),
            ioDispatcher = Dispatchers.Unconfined,
        )
        val openCalls = AtomicInteger(0)

        val blocked = reader.readBatch(
            request(uris = listOf("content://dev.junta.firmamobile.fileprovider/secret.pdf")),
        ) {
            openCalls.incrementAndGet()
            ByteArrayInputStream("%PDF-1.7".toByteArray())
        }
        assertEquals(ShareSignReadResult.Rejected(ShareSignRejectionReason.INTERNAL_AUTHORITY), blocked)
        assertEquals(0, openCalls.get())

        val pdfBytes = "%PDF-1.7\nbody".toByteArray(Charsets.US_ASCII)
        val pdfResult = reader.readBatch(
            request(uris = listOf("content://org.example.files/ok.pdf"), mimeType = "application/pdf"),
        ) { ByteArrayInputStream(pdfBytes) }
        assertTrue(pdfResult is ShareSignReadResult.Loaded)
        assertEquals(ShareSignContentFormat.PDF, (pdfResult as ShareSignReadResult.Loaded).documents.single().format)

        val xmlBytes = "\uFEFF  <?xml version=\"1.0\"?><Facturae/>".toByteArray(Charsets.UTF_8)
        val xmlResult = reader.readBatch(
            request(uris = listOf("content://org.example.files/ok.xml"), mimeType = "application/xml"),
        ) { ByteArrayInputStream(xmlBytes) }
        assertTrue(xmlResult is ShareSignReadResult.Loaded)
        assertEquals(ShareSignContentFormat.XML, (xmlResult as ShareSignReadResult.Loaded).documents.single().format)

        val badPdf = reader.readBatch(
            request(uris = listOf("content://org.example.files/fake.pdf"), mimeType = "application/pdf"),
        ) { ByteArrayInputStream("NOT_A_PDF".toByteArray()) }
        assertEquals(ShareSignReadResult.Rejected(ShareSignRejectionReason.INVALID_CONTENT_MAGIC), badPdf)

        val xxeXml = reader.readBatch(
            request(uris = listOf("content://org.example.files/xxe.xml"), mimeType = "text/xml"),
        ) {
            ByteArrayInputStream(
                "<?xml version=\"1.0\"?><!DOCTYPE x [<!ENTITY a \"b\">]><x/>".toByteArray(),
            )
        }
        assertEquals(ShareSignReadResult.Rejected(ShareSignRejectionReason.INVALID_CONTENT_MAGIC), xxeXml)
    }

    @Test
    fun boundedReaderEnforcesStreamingByteCapsAndCancellation() {
        val reader = ShareSignBoundedReader(
            limits = ShareSignLimits(maxFileCount = 5, maxFileBytes = 64L, maxBatchBytes = 100L),
            ioDispatcher = Dispatchers.Unconfined,
        )
        runBlocking {
            val oversizedFile = reader.readBatch(
                request(uris = listOf("content://org.example.files/big.pdf"), mimeType = "application/pdf"),
            ) { ByteArrayInputStream(("%PDF-" + "A".repeat(70)).toByteArray()) }
            assertEquals(ShareSignReadResult.Rejected(ShareSignRejectionReason.FILE_TOO_LARGE), oversizedFile)

            val sixtyBytes = ("%PDF-" + "A".repeat(55)).toByteArray()
            val oversizedBatch = reader.readBatch(
                request(
                    uris = listOf("content://org.example.files/1.pdf", "content://org.example.files/2.pdf"),
                    mimeType = "application/pdf",
                    isMultiple = true,
                ),
            ) { ByteArrayInputStream(sixtyBytes) }
            assertEquals(ShareSignReadResult.Rejected(ShareSignRejectionReason.BATCH_TOO_LARGE), oversizedBatch)
        }

        val closed = AtomicBoolean(false)
        val job = Job()
        val cancellingStream = object : InputStream() {
            override fun read(): Int = -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                job.cancel()
                return 1
            }
            override fun close() {
                closed.set(true)
            }
        }
        assertThrows(CancellationException::class.java) {
            runBlocking(job) {
                reader.readBatch(request(uris = listOf("content://org.example.files/slow.pdf"))) { cancellingStream }
            }
        }
        assertTrue(closed.get())
    }

    private fun request(
        uris: List<String>,
        mimeType: String? = "application/pdf",
        unverifiedSourceLabel: String? = "com.example.caller",
        isMultiple: Boolean = false,
        fileSizesBytes: Map<String, Long> = emptyMap(),
    ) = ShareSignRequest(
        uris = uris,
        mimeType = mimeType,
        unverifiedSourceLabel = unverifiedSourceLabel,
        isMultiple = isMultiple,
        fileSizesBytes = fileSizesBytes,
    )
}
