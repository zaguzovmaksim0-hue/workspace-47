package dev.junta.firmamobile.certificate

import android.net.Uri
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.time.Clock
import java.time.ZoneOffset
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class CertificateEntryChooserTest {
    private val clock = Clock.fixed(TestCertificateFactory.now, ZoneOffset.UTC)
    private val loader = Pkcs12Loader(clock = clock)

    @Test
    fun defaultInterfaceMethodsFailClosedWithoutSideEffects() = runBlocking {
        val chooser = object : CertificateEntryChooser {}
        assertTrue(chooser.certificateChoices(TestCertificateFactory.password()).isEmpty())
        assertEquals(
            CertificateLoadResult.Failure(CertificateErrorCode.NO_CERTIFICATE_SELECTED),
            chooser.unlockChosen(TestCertificateFactory.password(), "0".repeat(64)),
        )
    }

    @Test
    fun certificateChoicesListsMultiKeyEntriesWithoutMutatingStore() = runBlocking {
        val bytes = TestCertificateFactory.multiplePrivateEntries()
        val uri = Uri.parse("content://documents/multi.p12")
        val initial = StoredCertificateReference(uri, "multi.p12", "application/x-pkcs12", bytes.size.toLong(), null)
        val store = FakeStore(initial)
        val access = FakeAccess(mapOf(uri to { ByteArrayInputStream(bytes) }))
        val chooser = FileCertificateEntryChooser(access, store, loader, Dispatchers.Unconfined)

        val choices = chooser.certificateChoices(TestCertificateFactory.password())

        assertEquals(2, choices.size)
        assertEquals(listOf(1, 2), choices.map { it.number })
        assertTrue(choices.all { it.certificateSha256.length == 64 })
        assertEquals(initial, store.read())
        assertEquals(0, store.updateCalls)
    }

    @Test
    fun certificateChoicesIgnoresInvalidUriAndOpenFailuresButRethrowsCancellation() = runBlocking {
        val badUri = Uri.parse("https://example.com/cert.p12")
        val badStore = FakeStore(StoredCertificateReference(badUri, "cert.p12", "application/x-pkcs12", 10L, null))
        var opened = false
        val trackingAccess = FakeAccess(emptyMap(), onOpen = { opened = true })
        val badChooser = FileCertificateEntryChooser(trackingAccess, badStore, loader, Dispatchers.Unconfined)
        assertTrue(badChooser.certificateChoices(TestCertificateFactory.password()).isEmpty())
        assertEquals(false, opened)

        val goodUri = Uri.parse("content://documents/io-fail.p12")
        val goodStore = FakeStore(StoredCertificateReference(goodUri, "io.p12", "application/x-pkcs12", 10L, null))
        val ioAccess = FakeAccess(mapOf(goodUri to { throw IOException("boom") }))
        assertTrue(
            FileCertificateEntryChooser(ioAccess, goodStore, loader, Dispatchers.Unconfined)
                .certificateChoices(TestCertificateFactory.password()).isEmpty(),
        )

        val cancelAccess = FakeAccess(mapOf(goodUri to { throw CancellationException("cancelled") }))
        try {
            FileCertificateEntryChooser(cancelAccess, goodStore, loader, Dispatchers.Unconfined)
                .certificateChoices(TestCertificateFactory.password())
            fail("Expected CancellationException")
        } catch (_: CancellationException) {
            // Expected propagation
        }
    }

    @Test
    fun unlockChosenBindsSha256AndUpdatesStoreOnlyOnSuccess() = runBlocking {
        val bytes = TestCertificateFactory.multiplePrivateEntries()
        val uri = Uri.parse("content://documents/multi.p12")
        val initial = StoredCertificateReference(uri, "multi.p12", "application/x-pkcs12", bytes.size.toLong(), null)
        val store = FakeStore(initial)
        val access = FakeAccess(mapOf(uri to { ByteArrayInputStream(bytes) }))
        val chooser = FileCertificateEntryChooser(access, store, loader, Dispatchers.Unconfined)

        val choices = chooser.certificateChoices(TestCertificateFactory.password())
        val target = choices.last()

        val wrongPass = chooser.unlockChosen("wrong".toCharArray(), target.certificateSha256)
        assertEquals(CertificateLoadResult.Failure(CertificateErrorCode.INVALID_PASSWORD_OR_FILE), wrongPass)
        assertEquals(initial, store.read())
        assertEquals(0, store.updateCalls)

        val unknownSha = chooser.unlockChosen(TestCertificateFactory.password(), "f".repeat(64))
        assertEquals(CertificateLoadResult.Failure(CertificateErrorCode.NO_CERTIFICATE_SELECTED), unknownSha)
        assertEquals(initial, store.read())
        assertEquals(0, store.updateCalls)

        val success = chooser.unlockChosen(TestCertificateFactory.password(), target.certificateSha256)
        assertTrue(success is CertificateLoadResult.Success)
        val loaded = (success as CertificateLoadResult.Success).identity
        val actualSha = MessageDigest.getInstance("SHA-256")
            .digest(loaded.certificate.encoded).joinToString("") { "%02x".format(it) }
        assertEquals(target.certificateSha256, actualSha)
        assertEquals(target.certificateSha256, store.read()?.selectedCertificateSha256)
        assertEquals(loaded.summary, store.read()?.summary)
        assertEquals(1, store.updateCalls)
    }

    @Test
    fun unlockSavedHandlesStorageAndUriAndConcurrentUpdateFailures() = runBlocking {
        val bytes = TestCertificateFactory.validRsa()
        val validUri = Uri.parse("content://documents/valid.p12")
        val access = FakeAccess(mapOf(validUri to { ByteArrayInputStream(bytes) }))

        val emptyStore = FakeStore(null)
        assertEquals(
            CertificateLoadResult.Failure(CertificateErrorCode.NO_CERTIFICATE_SELECTED),
            emptyStore.unlockSaved(Dispatchers.Unconfined, access, loader, TestCertificateFactory.password()) { it },
        )

        val readThrowStore = FakeStore(null, readException = IllegalStateException("disk"))
        assertEquals(
            CertificateLoadResult.Failure(CertificateErrorCode.REFERENCE_STORAGE_FAILURE),
            readThrowStore.unlockSaved(
                Dispatchers.Unconfined, access, loader, TestCertificateFactory.password(),
            ) { it },
        )

        val stored = StoredCertificateReference(
            validUri, "valid.p12", "application/x-pkcs12", bytes.size.toLong(), null,
        )
        val badBindStore = FakeStore(stored)
        assertEquals(
            CertificateLoadResult.Failure(CertificateErrorCode.DOCUMENT_UNAVAILABLE),
            badBindStore.unlockSaved(
                Dispatchers.Unconfined, access, loader, TestCertificateFactory.password(),
            ) {
                it.copy(uri = Uri.parse("file:///tmp/cert.p12"))
            },
        )
        assertEquals(stored, badBindStore.read())

        val staleStore = FakeStore(stored, updateResult = false)
        assertEquals(
            CertificateLoadResult.Failure(CertificateErrorCode.NO_CERTIFICATE_SELECTED),
            staleStore.unlockSaved(Dispatchers.Unconfined, access, loader, TestCertificateFactory.password()) { it },
        )

        val writeThrowStore = FakeStore(stored, updateException = IllegalStateException("write"))
        assertEquals(
            CertificateLoadResult.Failure(CertificateErrorCode.REFERENCE_STORAGE_FAILURE),
            writeThrowStore.unlockSaved(
                Dispatchers.Unconfined, access, loader, TestCertificateFactory.password(),
            ) { it },
        )
    }

    @Test
    fun unlockSavedPropertyHoldsFailClosedCommitInvariant() = runBlocking {
        val random = Random(13025)
        val bytes = TestCertificateFactory.validRsa()
        val goodUri = Uri.parse("content://documents/prop.p12")
        val badUris = listOf(
            Uri.parse("http://example.com/a.p12"),
            Uri.parse("content://documents/a.p12#frag"),
            Uri.parse("content:///no-authority"),
        )
        repeat(17) { step ->
            val hasStored = if (step < 2) true else random.nextBoolean()
            val useValidUri = if (step < 2) true else random.nextBoolean()
            val updateSucceeds = if (step < 2) step == 0 else random.nextBoolean()
            val useGoodPassword = if (step < 2) true else random.nextBoolean()
            val uri = if (useValidUri) goodUri else badUris[step % badUris.size]
            val initial = if (hasStored) {
                StoredCertificateReference(
                    uri, "prop-$step.p12", "application/x-pkcs12", bytes.size.toLong(), null,
                )
            } else {
                null
            }
            val store = FakeStore(initial, updateResult = updateSucceeds)
            val access = FakeAccess(mapOf(goodUri to { ByteArrayInputStream(bytes) }))
            val password = if (useGoodPassword) TestCertificateFactory.password() else "bad".toCharArray()
            val result = store.unlockSaved(Dispatchers.Unconfined, access, loader, password) { it }

            val shouldUnlock = hasStored && useValidUri && useGoodPassword
            if (shouldUnlock && updateSucceeds) {
                assertTrue(result is CertificateLoadResult.Success)
                assertEquals(1, store.updateCalls)
                assertEquals((result as CertificateLoadResult.Success).identity.summary, store.read()?.summary)
            } else if (shouldUnlock) {
                assertEquals(
                    CertificateLoadResult.Failure(CertificateErrorCode.NO_CERTIFICATE_SELECTED),
                    result,
                )
                assertEquals(1, store.updateCalls)
                assertEquals(initial, store.read())
            } else {
                assertTrue(result is CertificateLoadResult.Failure)
                assertEquals(0, store.updateCalls)
                assertEquals(initial, store.read())
            }
            if (!hasStored) assertNull(store.read())
        }
    }

    private class FakeStore(
        private var current: StoredCertificateReference?,
        private val readException: Throwable? = null,
        private val updateResult: Boolean = true,
        private val updateException: Throwable? = null,
    ) : CertificateReferenceStore {
        var updateCalls = 0
            private set

        override suspend fun read(): StoredCertificateReference? {
            readException?.let { throw it }
            return current
        }

        override suspend fun write(reference: StoredCertificateReference) {
            current = reference
        }

        override suspend fun clear() {
            current = null
        }

        override suspend fun updateSelectedFile(
            expected: StoredCertificateEntry,
            update: StoredCertificateReference?,
        ): Boolean {
            updateCalls++
            updateException?.let { throw it }
            if (!updateResult) return false
            return super.updateSelectedFile(expected, update)
        }
    }

    private class FakeAccess(
        private val streams: Map<Uri, () -> InputStream>,
        private val onOpen: () -> Unit = {},
    ) : CertificateDocumentAccess {
        override fun queryMetadata(uri: Uri): CertificateDocumentMetadata =
            CertificateDocumentMetadata("cert.p12", "application/x-pkcs12", null)

        override fun takePersistableReadPermission(uri: Uri) = Unit

        override fun releasePersistableReadPermission(uri: Uri) = Unit

        override fun open(uri: Uri): InputStream {
            onOpen()
            return streams[uri]?.invoke() ?: throw IOException("missing $uri")
        }
    }
}
