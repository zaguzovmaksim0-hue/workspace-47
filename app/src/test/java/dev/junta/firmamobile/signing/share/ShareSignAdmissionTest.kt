package dev.junta.firmamobile.signing.share

import android.net.Uri
import dev.junta.firmamobile.signing.BouncyCastleCadesSigner
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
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
    fun admitsManifestAlignedPdfAndXmlContentUrisAndAlignsLimitsWithLocalSigning() {
        var now = 1_000L
        val admission = ShareSignAdmission(ttlNanos = 100L, nowNanos = { now })

        assertEquals(1, ShareSignAdmission.DEFAULT_MAX_FILE_COUNT)
        assertEquals(BouncyCastleCadesSigner.MAX_INPUT_BYTES.toLong(), ShareSignAdmission.DEFAULT_MAX_FILE_BYTES)
        assertEquals(BouncyCastleCadesSigner.MAX_INPUT_BYTES.toLong(), ShareSignAdmission.DEFAULT_MAX_BATCH_BYTES)
        assertEquals(BouncyCastleCadesSigner.MAX_INPUT_BYTES.toLong(), admission.maxFileBytes)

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
    }

    @Test
    fun explicitlyRejectsActionSendMultipleEvenWithSingleUri() = runBlocking {
        val admission = ShareSignAdmission(ttlNanos = 100L, nowNanos = { 0L })
        val singleMulti = request(
            uris = listOf("content://org.example.files/only_one.pdf"),
            mimeType = "application/pdf",
            isMultiple = true,
        )
        val multiBatch = request(
            uris = listOf("content://org.example.files/a.pdf", "content://org.example.files/b.pdf"),
            mimeType = "application/pdf",
            isMultiple = true,
        )

        assertEquals(
            ShareSignAdmissionResult.Rejected(ShareSignRejectionReason.MULTIPLE_NOT_SUPPORTED),
            admission.admit(singleMulti),
        )
        assertEquals(
            ShareSignAdmissionResult.Rejected(ShareSignRejectionReason.MULTIPLE_NOT_SUPPORTED),
            admission.admit(multiBatch),
        )
        var launched = false
        assertEquals(
            ShareSignLaunchResult.REJECTED,
            admission.launchPending(singleMulti) {
                launched = true
                true
            },
        )
        assertFalse(launched)
        assertFalse(admission.hasPending())

        assertNull(
            ShareSignIntentParser.parseRaw(
                action = ShareSignIntentParser.ACTION_SEND_MULTIPLE,
                mimeType = "application/pdf",
                uris = listOf("content://org.example.files/only_one.pdf"),
            ),
        )
        assertNull(
            ShareSignIntentParser.parseRaw(
                action = ShareSignIntentParser.ACTION_SEND_MULTIPLE,
                mimeType = "application/pdf",
                uris = listOf("content://org.example.files/1.pdf", "content://org.example.files/2.pdf"),
            ),
        )

        val openCalls = AtomicInteger(0)
        val reader = ShareSignBoundedReader(ioDispatcher = Dispatchers.Unconfined)
        val readResult = reader.readBatch(singleMulti) {
            openCalls.incrementAndGet()
            ByteArrayInputStream("%PDF-1.7".toByteArray())
        }
        assertEquals(ShareSignReadResult.Rejected(ShareSignRejectionReason.MULTIPLE_NOT_SUPPORTED), readResult)
        assertEquals(0, openCalls.get())
    }

    @Test
    fun enforcesManifestMimeAlignmentAndRejectsWildcards() {
        val admission = ShareSignAdmission(ttlNanos = 100L, nowNanos = { 0L })
        val rejectedRequests = listOf(
            request(uris = listOf("content://org.example.files/photo.jpg"), mimeType = "image/jpeg"),
            request(uris = listOf("content://org.example.files/doc.pdf"), mimeType = "*/*"),
            request(uris = listOf("content://org.example.files/doc.pdf"), mimeType = "application/*"),
            request(uris = listOf("content://org.example.files/doc.pdf"), mimeType = "application/octet-stream"),
            request(uris = listOf("content://org.example.files/doc.pdf"), mimeType = null),
            request(uris = listOf("content://org.example.files/doc.xsig"), mimeType = "application/xsig"),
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
    fun enforcesFileCountCapAndEmptyRequestRejection() {
        val admission = ShareSignAdmission(
            ttlNanos = 100L,
            nowNanos = { 0L },
            limits = ShareSignLimits(maxFileCount = 1),
        )

        assertEquals(
            ShareSignAdmissionResult.Rejected(ShareSignRejectionReason.EMPTY_REQUEST),
            admission.admit(request(uris = emptyList(), mimeType = "application/pdf")),
        )

        val overCount = listOf("content://org.example.files/doc_1.pdf", "content://org.example.files/doc_2.pdf")
        assertEquals(
            ShareSignAdmissionResult.Rejected(ShareSignRejectionReason.TOO_MANY_FILES),
            admission.admit(request(uris = overCount, mimeType = "application/pdf")),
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
            limits = ShareSignLimits(maxFileCount = 3, maxFileBytes = maxFileBytes, maxBatchBytes = maxBatchBytes),
        )
        val uri1 = "content://org.example.files/doc1.pdf"
        val uri2 = "content://org.example.files/doc2.pdf"
        val uri3 = "content://org.example.files/doc3.pdf"

        assertTrue(admission.isFileSizeAllowed(maxFileBytes))
        assertFalse(admission.isFileSizeAllowed(0L))
        assertFalse(admission.isFileSizeAllowed(maxFileBytes + 1L))

        assertEquals(
            ShareSignAdmissionResult.Rejected(ShareSignRejectionReason.FILE_TOO_LARGE),
            admission.admit(request(uris = listOf(uri1), fileSizesBytes = mapOf(uri1 to maxFileBytes + 1L))),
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
                    fileSizesBytes = mapOf(uri1 to 1_000L, uri2 to 1_000L, uri3 to 100L),
                ),
            ),
        )
    }

    @Test
    fun admissionTtlExpiresStaleSlotsAndRejectsUnboundedTtl() {
        assertThrows(IllegalArgumentException::class.java) {
            ShareSignAdmission(ttlNanos = 0L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ShareSignAdmission(ttlNanos = TimeUnit.SECONDS.toNanos(ShareSignAdmission.MAX_TTL_SECONDS + 1L))
        }

        var now = 100L
        val admission = ShareSignAdmission(ttlNanos = 10L, nowNanos = { now })

        assertSame(ShareSignDelivery.None, admission.take())
        assertFalse(admission.hasPending())
        assertFalse(admission.purgeExpired())

        assertSame(ShareSignAdmissionResult.Admitted, admission.admit(request(uris = listOf("content://a/1.pdf"))))
        assertTrue(admission.hasPending())
        assertFalse(admission.purgeExpired())
        now = 109L
        assertEquals(listOf("content://a/1.pdf"), (admission.take() as ShareSignDelivery.Fresh).request.uris)
        assertFalse(admission.hasPending())

        assertSame(ShareSignAdmissionResult.Admitted, admission.admit(request(uris = listOf("content://a/2.pdf"))))
        now = 119L
        assertFalse(admission.hasPending())
        assertSame(ShareSignDelivery.Stale, admission.take())
        assertSame(ShareSignDelivery.None, admission.take())

        assertSame(ShareSignAdmissionResult.Admitted, admission.admit(request(uris = listOf("content://a/3.pdf"))))
        now = 130L
        assertFalse(admission.hasPending())
        assertTrue(admission.purgeExpired())
        assertSame(ShareSignDelivery.None, admission.take())

        assertSame(ShareSignAdmissionResult.Admitted, admission.admit(request(uris = listOf("content://a/4.pdf"))))
        now = 50L
        assertFalse(admission.hasPending())
        assertSame(ShareSignDelivery.Stale, admission.take())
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
        assertEquals(ShareSignAdmissionResult.Rejected(ShareSignRejectionReason.BUSY), admission.admit(second))
        assertEquals(first.uris, (admission.take() as ShareSignDelivery.Fresh).request.uris)

        assertSame(ShareSignAdmissionResult.Admitted, admission.admit(first))
        now = 115L
        assertSame(ShareSignAdmissionResult.Admitted, admission.admit(replacement))
        assertEquals(replacement.uris, (admission.take() as ShareSignDelivery.Fresh).request.uris)

        assertEquals(ShareSignLaunchResult.UNAVAILABLE, admission.launchPending(first) { false })
        assertFalse(admission.hasPending())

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
        assertEquals("Fresh(count=1)", ShareSignDelivery.Fresh(req).toString())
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
    fun zeroIpcParserExtractsSingleNormalizedRequestAndFiltersMixedParcelables() {
        val single = ShareSignIntentParser.parseRaw(
            action = ShareSignIntentParser.ACTION_SEND,
            mimeType = "application/pdf; charset=utf-8",
            uris = listOf("content://org.example.files/one.pdf", "content://org.example.files/ignored.pdf"),
            unverifiedSourceLabel = "com.example.mail\u0000\n",
        )
        assertNotNull(single)
        val parsedSingle = requireNotNull(single)
        assertEquals(listOf("content://org.example.files/one.pdf"), parsedSingle.uris)
        assertEquals("application/pdf", parsedSingle.mimeType)
        assertEquals("com.example.mail", parsedSingle.unverifiedSourceLabel)
        assertFalse(parsedSingle.isSourceVerified)
        assertTrue(parsedSingle.fileSizesBytes.isEmpty())
        assertFalse(parsedSingle.isMultiple)
        assertTrue(parsedSingle.requiresUserConfirmation)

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
    fun boundedReaderEnforcesStreamingByteCapsAndCoroutineCancellation() {
        val allocated = mutableListOf<ByteArray>()
        val reader = ShareSignBoundedReader(
            limits = ShareSignLimits(maxFileCount = 5, maxFileBytes = 64L, maxBatchBytes = 100L),
            ioDispatcher = Dispatchers.Unconfined,
            allocate = { size -> ByteArray(size).also(allocated::add) },
        )
        runBlocking {
            val oversizedFile = reader.readBatch(
                request(uris = listOf("content://org.example.files/big.pdf"), mimeType = "application/pdf"),
            ) { ByteArrayInputStream(("%PDF-" + "A".repeat(70)).toByteArray()) }
            assertEquals(ShareSignReadResult.Rejected(ShareSignRejectionReason.FILE_TOO_LARGE), oversizedFile)
            assertAllZeroized(allocated)
        }

        allocated.clear()
        val closed = AtomicBoolean(false)
        val job = Job()
        val cancellingStream = object : InputStream() {
            override fun read(): Int = -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                b[off] = 0x5A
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
        val zeroizeDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
        while (System.nanoTime() < zeroizeDeadline &&
            allocated.any { buf -> buf.any { it != 0.toByte() } }
        ) {
            Thread.sleep(5)
        }
        assertAllZeroized(allocated)
    }

    @Test
    fun boundedReaderEnforcesDeadlineUnblocksStalledProviderAndZeroizesBuffers() = runBlocking {
        val allocated = mutableListOf<ByteArray>()
        val closed = AtomicBoolean(false)
        val closeLatch = CountDownLatch(1)
        val stalledStream = object : InputStream() {
            override fun read(): Int = -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                b[off] = 0x7F
                closeLatch.await(10, TimeUnit.SECONDS)
                throw IOException("aborted by deadline")
            }
            override fun close() {
                closed.set(true)
                closeLatch.countDown()
            }
        }
        val reader = ShareSignBoundedReader(
            limits = ShareSignLimits(maxFileCount = 1, maxFileBytes = 1_024L, maxBatchBytes = 1_024L),
            ioDispatcher = Dispatchers.IO,
            readTimeoutMillis = 50L,
            allocate = { size -> ByteArray(size).also(allocated::add) },
        )

        val startedNanos = System.nanoTime()
        val result = reader.readBatch(request(uris = listOf("content://org.example.files/stalled.pdf"))) {
            stalledStream
        }
        val elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos)
        assertEquals(ShareSignReadResult.Rejected(ShareSignRejectionReason.READ_TIMEOUT), result)
        assertTrue("Expected deadline abort well under 1000ms, got ${elapsedMillis}ms", elapsedMillis < 1_000L)
        assertTrue(closed.get())
        assertTrue(closeLatch.await(1, TimeUnit.SECONDS))
        assertAllZeroized(allocated)
    }

    @Test
    fun boundedReaderZeroizesLateCompletionAfterOpenStageTimeout() = runBlocking {
        val allocated = mutableListOf<ByteArray>()
        val releaseOpen = CountDownLatch(1)
        val openFinished = CountDownLatch(1)
        val payload = "%PDF-1.7 late-secret-payload".toByteArray()
        val reader = ShareSignBoundedReader(
            limits = ShareSignLimits(maxFileCount = 1, maxFileBytes = 1_024L, maxBatchBytes = 1_024L),
            ioDispatcher = Dispatchers.IO,
            readTimeoutMillis = 50L,
            allocate = { size -> ByteArray(size).also(allocated::add) },
        )

        val startedNanos = System.nanoTime()
        val result = reader.readBatch(request(uris = listOf("content://org.example.files/late-open.pdf"))) {
            runCatching { releaseOpen.await(2, TimeUnit.SECONDS) }
            openFinished.countDown()
            ByteArrayInputStream(payload)
        }
        val elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos)
        assertEquals(ShareSignReadResult.Rejected(ShareSignRejectionReason.READ_TIMEOUT), result)
        assertTrue("Expected open-stage timeout under 1000ms, got ${elapsedMillis}ms", elapsedMillis < 1_000L)

        releaseOpen.countDown()
        assertTrue(openFinished.await(2, TimeUnit.SECONDS))
        assertAllZeroized(allocated)
    }

    @Test
    fun boundedReaderSupportsCancelHookAndZeroizesOnIoErrorAndInvalidMagic() = runBlocking {
        val allocated = mutableListOf<ByteArray>()
        val reader = ShareSignBoundedReader(
            limits = ShareSignLimits(maxFileCount = 1, maxFileBytes = 1_024L, maxBatchBytes = 1_024L),
            ioDispatcher = Dispatchers.Unconfined,
            allocate = { size -> ByteArray(size).also(allocated::add) },
        )

        val preCancelledHook = TestCancelHook(initiallyCanceled = true)
        val openCalls = AtomicInteger(0)
        val preCancelledResult = reader.readBatch(
            request(uris = listOf("content://org.example.files/cancelled.pdf")),
            preCancelledHook,
        ) {
            openCalls.incrementAndGet()
            ByteArrayInputStream("%PDF-1.7".toByteArray())
        }
        assertEquals(ShareSignReadResult.Rejected(ShareSignRejectionReason.READ_CANCELLED), preCancelledResult)
        assertEquals(0, openCalls.get())

        val midCancelHook = TestCancelHook(initiallyCanceled = false)
        val midClosed = AtomicBoolean(false)
        val midStream = object : InputStream() {
            override fun read(): Int = -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                b[off] = 0x42
                midCancelHook.cancel()
                return 1
            }
            override fun close() {
                midClosed.set(true)
            }
        }
        val midResult = reader.readBatch(
            request(uris = listOf("content://org.example.files/mid.pdf")),
            midCancelHook,
        ) { midStream }
        assertEquals(ShareSignReadResult.Rejected(ShareSignRejectionReason.READ_CANCELLED), midResult)
        assertTrue(midClosed.get())
        assertAllZeroized(allocated)

        allocated.clear()
        val ioErrStream = object : InputStream() {
            override fun read(): Int = -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                b[off] = 0x33
                throw IOException("provider crash")
            }
        }
        val ioErrResult = reader.readBatch(request(uris = listOf("content://org.example.files/err.pdf"))) {
            ioErrStream
        }
        assertEquals(ShareSignReadResult.Rejected(ShareSignRejectionReason.INVALID_FILE_SIZE), ioErrResult)
        assertAllZeroized(allocated)

        allocated.clear()
        val badMagicResult = reader.readBatch(request(uris = listOf("content://org.example.files/notpdf.pdf"))) {
            ByteArrayInputStream("SECRET_PAYLOAD_NOT_PDF".toByteArray())
        }
        assertEquals(ShareSignReadResult.Rejected(ShareSignRejectionReason.INVALID_CONTENT_MAGIC), badMagicResult)
        assertAllZeroized(allocated)
    }

    private fun assertAllZeroized(buffers: List<ByteArray>) {
        assertTrue("Expected at least one allocated temporary buffer", buffers.isNotEmpty())
        for (buf in buffers) {
            assertTrue("Temporary buffer was not zeroized", buf.all { it == 0.toByte() })
        }
    }

    private class TestCancelHook(initiallyCanceled: Boolean) : ReadCancelHook {
        private val canceled = AtomicBoolean(initiallyCanceled)
        private val listenerRef = AtomicReference<(() -> Unit)?>(null)

        override fun isCanceled(): Boolean = canceled.get()

        override fun cancel() {
            if (canceled.compareAndSet(false, true)) {
                listenerRef.get()?.invoke()
            }
        }

        override fun setOnCancelListener(listener: () -> Unit) {
            listenerRef.set(listener)
            if (canceled.get()) listener()
        }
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
