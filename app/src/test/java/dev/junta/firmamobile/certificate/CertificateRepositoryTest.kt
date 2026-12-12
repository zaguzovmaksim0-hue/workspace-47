package dev.junta.firmamobile.certificate

import android.net.Uri
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.security.KeyStore
import java.time.Clock
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@OptIn(ExperimentalCoroutinesApi::class)
class CertificateRepositoryTest {
    @get:Rule val temporaryFolder = TemporaryFolder()
    private val scopes = mutableListOf<CoroutineScope>()

    @After
    fun tearDown() = scopes.forEach { it.cancel() }

    @Test
    fun selectsSupportedContentDocumentAndPersistsReadPermissionBeforeReference() = runTest {
        val events = mutableListOf<String>()
        val bytes = TestCertificateFactory.validRsa()
        val access = FakeDocumentAccess(events).apply {
            metadata = CertificateDocumentMetadata(
                displayName = "identidad.p12",
                mimeType = "application/x-pkcs12",
                size = bytes.size.toLong(),
            )
            content = bytes
        }
        val store = FakeReferenceStore(events)
        val repository = repository(access, store)
        val uri = Uri.parse("content://documents/identity")

        val result = repository.select(uri)

        val success = result as CertificateSelectionResult.Success
        assertEquals(uri, success.reference.uri)
        assertEquals("identidad.p12", success.reference.displayName)
        assertEquals(listOf("persist:$uri", "store:$uri"), events)
        assertEquals(success.reference, store.reference)
    }

    @Test
    fun acceptsCaseInsensitivePfxForOctetStreamFallback() = runTest {
        val access = FakeDocumentAccess().apply {
            metadata = CertificateDocumentMetadata(
                displayName = "IDENTIDAD.PFX",
                mimeType = "application/octet-stream",
                size = 1024,
            )
        }

        val result = repository(access).select(Uri.parse("content://documents/pfx"))

        assertTrue(result is CertificateSelectionResult.Success)
    }

    @Test
    fun stripsUnicodeBidiControlsFromProviderDisplayName() = runTest {
        val access = FakeDocumentAccess().apply {
            metadata = CertificateDocumentMetadata(
                displayName = "cert\u202Eevil\u2066.p12",
                mimeType = "application/pkcs12",
                size = 1024,
            )
        }
        val store = FakeReferenceStore()

        val result = repository(access, store).select(Uri.parse("content://documents/bidi-name"))

        val success = result as CertificateSelectionResult.Success
        assertEquals("certevil.p12", success.reference.displayName)
        assertEquals("certevil.p12", store.reference?.displayName)
    }

    @Test
    fun newCertificateLabelsKeepTheirDistinctEndWithoutSplittingCharacters() {
        val access = FakeDocumentAccess()
        val uri = Uri.parse("content://documents/long-name")
        val random = Random(261213)
        repeat(128) { round ->
            val common = "á".repeat(255) + "🌼".repeat(random.nextInt(1, 120))
            val labels = listOf("-2025.p12", "-2026.PFX").map { suffix ->
                access.metadata = CertificateDocumentMetadata(
                    common + "\u202E\uDFFF" + suffix, "application/octet-stream", 4096L,
                )
                val selected = access.inspectCertificate(uri) as CertificateSelectionResult.Success
                val label = selected.reference.displayName
                assertTrue("round=$round", label.length <= 256 && label.endsWith(suffix))
                assertEquals(label, String(label.toByteArray(), Charsets.UTF_8))
                assertEquals(label, CertificateDisplayNamePolicy.sanitize(label))
                assertEquals(CertificateDisplayName.Named(label), CertificateDisplayNamePolicy.presentation(label))
                label
            }
            assertEquals(2, labels.distinct().size)
        }
        assertTrue(access.persisted.isEmpty() && access.opened.isEmpty())
    }

    @Test
    fun invisiblePaddingDoesNotMakeDifferentCertificateYearsIdentical() {
        val access = FakeDocumentAccess()
        val uri = Uri.parse("content://documents/versions")
        val prefix = "Identidad-".repeat(31)
        val random = Random(481210)
        repeat(64) {
            val padding = listOf("\u2060", "\u200E", "\u200B", "\uDB40\uDC01").random(random)
                .repeat(random.nextInt(42, 73))
            val labels = listOf("2025", "2026").map { year ->
                val plain = "$prefix🌼-$year"
                access.metadata = CertificateDocumentMetadata("$plain$padding.PFX", "application/octet-stream", 4096L)
                val selected = access.inspectCertificate(uri) as CertificateSelectionResult.Success
                selected.reference.displayName.also { name ->
                    assertEquals(CertificateDisplayNamePolicy.selectedFileLabel("$plain.PFX"), name)
                    assertTrue(name.endsWith("🌼-$year.PFX"))
                }
            }
            assertEquals(2, labels.distinct().size)
        }
        assertTrue(access.persisted.isEmpty() && access.opened.isEmpty())
    }

    @Test
    fun officialPkcs12MimeDoesNotDependOnProviderFilename() = runTest {
        val access = FakeDocumentAccess().apply {
            metadata = CertificateDocumentMetadata(
                displayName = null,
                mimeType = "application/pkcs12",
                size = null,
            )
        }

        val result = repository(access).select(Uri.parse("content://documents/opaque"))

        val success = result as CertificateSelectionResult.Success
        assertEquals(CertificateRepository.DEFAULT_DISPLAY_NAME, success.reference.displayName)
    }

    @Test
    fun rejectsNonContentUriBeforeQueryOrPermission() = runTest {
        val access = FakeDocumentAccess()

        val result = repository(access).select(Uri.parse("file:///sdcard/identity.p12"))

        assertSelectionFailure(CertificateSelectionErrorCode.INVALID_URI, result)
        assertEquals(0, access.metadataCalls)
        assertTrue(access.persisted.isEmpty())
    }

    @Test
    fun rejectsOversizedOpaqueContentUriBeforeQuery() = runTest {
        val access = FakeDocumentAccess()
        val uri = Uri.parse("content://documents/${"a".repeat(4096)}")

        val result = repository(access).select(uri)

        assertSelectionFailure(CertificateSelectionErrorCode.INVALID_URI, result)
        assertEquals(0, access.metadataCalls)
    }

    @Test
    fun rejectsUnsupportedMimeAndDisguisedFallbackName() = runTest {
        val uri = Uri.parse("content://documents/rejected")
        val access = FakeDocumentAccess().apply {
            metadata = CertificateDocumentMetadata("identity.p12", "text/plain", 100)
        }
        assertSelectionFailure(
            CertificateSelectionErrorCode.UNSUPPORTED_FILE,
            repository(access).select(uri),
        )

        access.metadata = CertificateDocumentMetadata(
            "identity.p12.exe",
            "application/octet-stream",
            100,
        )
        assertSelectionFailure(
            CertificateSelectionErrorCode.UNSUPPORTED_FILE,
            repository(access).select(uri),
        )
    }

    @Test
    fun rejectsDeclaredOversizeBeforePermission() = runTest {
        val access = FakeDocumentAccess().apply {
            metadata = CertificateDocumentMetadata(
                "identity.p12",
                "application/x-pkcs12",
                Pkcs12Loader.MAX_INPUT_BYTES + 1L,
            )
        }

        val result = repository(access).select(Uri.parse("content://documents/large"))

        assertSelectionFailure(CertificateSelectionErrorCode.FILE_TOO_LARGE, result)
        assertTrue(access.persisted.isEmpty())
    }

    @Test
    fun mapsMetadataAndPersistPermissionFailuresWithoutMessages() = runTest {
        val uri = Uri.parse("content://documents/failure")
        val access = FakeDocumentAccess().apply { metadataFailure = true }
        assertSelectionFailure(
            CertificateSelectionErrorCode.DOCUMENT_UNAVAILABLE,
            repository(access).select(uri),
        )

        access.metadataFailure = false
        access.metadata = CertificateDocumentMetadata(
            "identity.p12",
            "application/x-pkcs12",
            100,
        )
        access.persistFailure = true
        assertSelectionFailure(
            CertificateSelectionErrorCode.PERMISSION_DENIED,
            repository(access).select(uri),
        )
    }

    @Test
    fun cancelledSelectionBeforeReferenceCommitReleasesNewPermission() = runTest {
        val uri = Uri.parse("content://documents/cancelled-selection")
        val access = validAccess()
        val store = BlockingReferenceStore()
        val repository = CertificateRepository(
            documentAccess = access,
            referenceStore = store,
            loader = Pkcs12Loader(
                clock = Clock.fixed(TestCertificateFactory.now, ZoneOffset.UTC),
            ),
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        val selection = async { repository.select(uri) }
        store.writeStarted.await()
        assertEquals(listOf(uri), access.persisted)

        selection.cancelAndJoin()

        assertNull(store.reference)
        assertEquals(listOf(uri), access.released)
    }

    @Test
    fun failedStoreWriteReleasesNewPermissionAndKeepsNoReference() = runTest {
        val uri = Uri.parse("content://documents/write-failure")
        val access = validAccess()
        val store = FakeReferenceStore().apply { writeFailure = true }

        val result = repository(access, store).select(uri)

        assertSelectionFailure(CertificateSelectionErrorCode.STORAGE_FAILURE, result)
        assertEquals(listOf(uri), access.released)
        assertNull(store.reference)
    }

    @Test
    fun failedRewriteOfSameUriKeepsExistingPermissionAndReference() = runTest {
        val uri = Uri.parse("content://documents/existing")
        val existing = StoredCertificateReference(
            uri,
            "existing.p12",
            "application/x-pkcs12",
            100,
            summary = null,
        )
        val access = validAccess()
        val store = FakeReferenceStore().apply {
            reference = existing
            writeFailure = true
        }

        val result = repository(access, store).select(uri)

        assertSelectionFailure(CertificateSelectionErrorCode.STORAGE_FAILURE, result)
        assertTrue(access.released.isEmpty())
        assertEquals(existing, store.reference)
    }

    @Test
    fun failedSelectionOfAnotherSavedEntryNeverReleasesThatEntryPermission() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scopes += it }
        val catalog = PreferencesCertificateReferenceStore(PreferenceDataStoreFactory.create(scope = scope) {
            File(temporaryFolder.root, "catalog.preferences_pb")
        })
        val active = StoredCertificateReference(
            Uri.parse("content://documents/active"), "active.p12", "application/x-pkcs12", 100, null,
        )
        val saved = active.copy(uri = Uri.parse("content://documents/saved"), displayName = "saved.p12")
        catalog.write(active)
        catalog.add(saved)
        val access = validAccess()
        val repository = CertificateRepository(
            documentAccess = access,
            // Same decoration as the production module.
            referenceStore = ReminderCertificateReferenceStore(ApplicationProvider.getApplicationContext(), catalog),
            loader = Pkcs12Loader(clock = Clock.fixed(TestCertificateFactory.now, ZoneOffset.UTC)),
            ioDispatcher = Dispatchers.IO,
        )

        // The catalogue refuses a second entry for one URI, so replacing the active entry with it fails.
        val result = repository.select(saved.uri)

        assertSelectionFailure(CertificateSelectionErrorCode.ALREADY_SAVED, result)
        assertTrue(access.released.isEmpty())
        assertEquals(listOf(active.uri, saved.uri), catalog.readCatalog().entries.map { it.reference?.uri })
        assertEquals(active, catalog.read())
    }

    @Test
    fun replacementReleasesOldPermissionAfterNewReferenceIsStored() = runTest {
        val events = mutableListOf<String>()
        val oldUri = Uri.parse("content://documents/old")
        val newUri = Uri.parse("content://documents/new")
        val oldReference = StoredCertificateReference(
            oldUri,
            "old.p12",
            "application/x-pkcs12",
            100,
            summary = null,
        )
        val store = FakeReferenceStore(events).apply { reference = oldReference }
        val access = validAccess(events)

        val result = repository(access, store).select(newUri)

        assertTrue(result is CertificateSelectionResult.Success)
        assertEquals(
            listOf("persist:$newUri", "store:$newUri", "release:$oldUri"),
            events,
        )
    }

    @Test
    fun recreatedRepositoryReopensUriAndStoresOnlySafeSummary() = runTest {
        val bytes = TestCertificateFactory.validRsa()
        val access = validAccess().apply { content = bytes }
        val store = FakeReferenceStore()
        val uri = Uri.parse("content://documents/recreated")
        val first = repository(access, store)
        assertTrue(first.select(uri) is CertificateSelectionResult.Success)

        val recreated = repository(access, store)
        val password = TestCertificateFactory.password()
        val original = password.copyOf()
        val result = recreated.unlock(password)

        assertTrue(result is CertificateLoadResult.Success)
        assertTrue(store.reference?.summary != null)
        assertEquals(uri, access.opened.single())
        assertTrue(password.contentEquals(original))
        assertFalse(
            StoredCertificateReference::class.java.declaredFields.any {
                it.type == ByteArray::class.java ||
                    it.type == CharArray::class.java ||
                    java.security.PrivateKey::class.java.isAssignableFrom(it.type)
            },
        )
    }

    @Test
    fun cancelledUnlockAfterBlockingLoadDoesNotWriteStaleReferenceSummary() = runTest {
        val bytes = TestCertificateFactory.validRsa()
        val uri = Uri.parse("content://documents/cancelled-unlock")
        val reference = StoredCertificateReference(
            uri,
            "cancelled-unlock.p12",
            "application/x-pkcs12",
            bytes.size.toLong(),
            summary = null,
        )
        val readStarted = CountDownLatch(1)
        val allowRead = CountDownLatch(1)
        val access = validAccess().apply {
            content = bytes
            openOverride = BlockingInputStream(bytes, readStarted, allowRead)
        }
        val store = RecordingReferenceStore(reference)
        val repository = CertificateRepository(
            documentAccess = access,
            referenceStore = store,
            loader = Pkcs12Loader(
                clock = Clock.fixed(TestCertificateFactory.now, ZoneOffset.UTC),
            ),
            ioDispatcher = Dispatchers.Default,
        )
        val password = TestCertificateFactory.password()
        val unlock = async(Dispatchers.Default) { repository.unlock(password) }

        assertTrue(readStarted.await(5, TimeUnit.SECONDS))
        unlock.cancel()
        allowRead.countDown()
        unlock.cancelAndJoin()

        assertTrue(store.writes.isEmpty())
        assertEquals(reference, store.reference)
    }

    @Test
    fun unlockWithoutSelectionAndUnavailableDocumentUseClosedErrors() = runTest {
        assertFailure(
            CertificateErrorCode.NO_CERTIFICATE_SELECTED,
            repository(FakeDocumentAccess()).unlock(TestCertificateFactory.password()),
        )

        val access = validAccess().apply { openFailure = true }
        val store = FakeReferenceStore().apply {
            reference = StoredCertificateReference(
                Uri.parse("content://documents/missing"),
                "missing.p12",
                "application/x-pkcs12",
                100,
                null,
            )
        }
        assertFailure(
            CertificateErrorCode.DOCUMENT_UNAVAILABLE,
            repository(access, store).unlock(TestCertificateFactory.password()),
        )
    }

    @Test
    fun boundSelectionReopensOnlyTheStoredEntryAndNeverFallsBack() = runTest {
        val bytes = TestCertificateFactory.multiplePrivateEntries()
        val loader = Pkcs12Loader(clock = Clock.fixed(TestCertificateFactory.now, ZoneOffset.UTC))
        val hashes = (loader.inspect(ByteArrayInputStream(bytes), null, TestCertificateFactory.password())
            as Pkcs12InspectionResult.Success).selection.use { selection -> selection.candidates.map { it.certificateSha256 } }
        val access = validAccess().apply { content = bytes }
        val plain = StoredCertificateReference(
            Uri.parse("content://documents/several"), "several.p12", "application/x-pkcs12", null, null,
        )
        val store = FakeReferenceStore()

        store.reference = plain
        assertFailure(
            CertificateErrorCode.MULTIPLE_PRIVATE_KEYS,
            repository(access, store).unlock(TestCertificateFactory.password()),
        )

        for (hash in hashes) {
            store.reference = plain.copy(selectedCertificateSha256 = hash)
            val loaded = repository(access, store).unlock(TestCertificateFactory.password()) as CertificateLoadResult.Success
            val actual = java.security.MessageDigest.getInstance("SHA-256").digest(loaded.identity.certificate.encoded)
                .joinToString("") { "%02x".format(it) }
            assertEquals(hash, actual)
            assertEquals(hash, store.reference?.selectedCertificateSha256)
            assertEquals(loaded.identity.summary, store.reference?.summary)
        }

        val missing = plain.copy(selectedCertificateSha256 = "0".repeat(64))
        store.reference = missing
        assertFailure(
            CertificateErrorCode.NO_CERTIFICATE_SELECTED,
            repository(access, store).unlock(TestCertificateFactory.password()),
        )
        assertEquals(missing, store.reference)
    }

    @Test
    fun choicesListEveryKeyAndOnlyASuccessfulChosenUnlockSavesTheBinding() = runTest {
        val access = validAccess().apply { content = TestCertificateFactory.multiplePrivateEntries() }
        val plain = StoredCertificateReference(
            Uri.parse("content://documents/several"), "several.p12", "application/x-pkcs12", null, null,
        )
        val store = FakeReferenceStore().apply { reference = plain }
        val repository = repository(access, store)

        val choices = repository.certificateChoices(TestCertificateFactory.password())
        assertEquals(listOf(1, 2), choices.map { it.number })
        assertTrue(repository.certificateChoices("wrong".toCharArray()).isEmpty())

        assertFailure(
            CertificateErrorCode.INVALID_PASSWORD_OR_FILE,
            repository.unlockChosen("wrong".toCharArray(), choices[1].certificateSha256),
        )
        assertEquals(plain, store.reference)

        val loaded = repository.unlockChosen(TestCertificateFactory.password(), choices[1].certificateSha256)
        assertEquals(choices[1].summary.ownerName, (loaded as CertificateLoadResult.Success).identity.summary.ownerName)
        assertEquals(choices[1].certificateSha256, store.reference?.selectedCertificateSha256)
    }

    @Test
    fun boundDuplicateLeafMultiAliasPkcs12UnlocksWithoutNoCertificateSelected() = runTest {
        val password = TestCertificateFactory.password()
        val single = TestCertificateFactory.validRsa()
        val duplicateLeaf = ByteArrayOutputStream().use { output ->
            val source = KeyStore.getInstance("PKCS12").apply { load(ByteArrayInputStream(single), password) }
            val alias = source.aliases().toList().single { source.isKeyEntry(it) }
            val key = source.getKey(alias, password)
            val chain = source.getCertificateChain(alias)
            val store = KeyStore.getInstance("PKCS12").apply { load(null, password) }
            store.setKeyEntry("dup-b", key, password, chain)
            store.setKeyEntry("dup-a", key, password, chain)
            store.store(output, password)
            output.toByteArray()
        }
        try {
            val access = validAccess().apply { content = duplicateLeaf }
            val plain = StoredCertificateReference(
                Uri.parse("content://documents/dup"), "dup.p12", "application/x-pkcs12", null, null,
            )
            val store = FakeReferenceStore().apply { reference = plain }
            val repo = repository(access, store)

            val choices = repo.certificateChoices(password)
            assertEquals(1, choices.size)
            val chosen = repo.unlockChosen(password, choices.single().certificateSha256)
            assertTrue(chosen is CertificateLoadResult.Success)
            val reopened = repo.unlock(password)
            assertTrue(reopened is CertificateLoadResult.Success)
        } finally {
            password.fill('\u0000')
            single.fill(0)
            duplicateLeaf.fill(0)
        }
    }

    @Test
    fun forgetClearsReferenceEvenWhenPermissionReleaseFails() = runTest {
        val uri = Uri.parse("content://documents/forget")
        val access = validAccess().apply { releaseFailure = true }
        val store = FakeReferenceStore().apply {
            reference = StoredCertificateReference(
                uri,
                "forget.p12",
                "application/x-pkcs12",
                100,
                null,
            )
        }

        repository(access, store).forget()

        assertNull(store.reference)
        assertEquals(listOf(uri), access.released)
    }

    @Test
    fun cancelledAfterCommitReleasesFormerGrantForBothReplacementAndForget() = runTest {
        checkInterruptedGrantChange(0, forget = false, committed = true)
        checkInterruptedGrantChange(1, forget = true, committed = true)
    }

    @Test
    fun seededCancelledMutationsKeepExactlyTheDurablyReferencedGrant() = runTest {
        val random = Random(0x534146)
        repeat(40) {
            checkInterruptedGrantChange(random.nextInt(), random.nextBoolean(), random.nextBoolean())
        }
    }

    private suspend fun checkInterruptedGrantChange(id: Int, forget: Boolean, committed: Boolean) {
        val old = Uri.parse("content://documents/old/$id")
        val next = Uri.parse("content://documents/new/$id")
        val access = validAccess()
        val store = FakeReferenceStore().apply {
            reference = StoredCertificateReference(old, "old.p12", "application/pkcs12", 10L, null)
            cancelAfterCommit = committed
        }
        val repo = repository(access, store)
        val failure = runCatching { if (forget) repo.forget() else repo.select(next) }.exceptionOrNull()
        assertTrue(failure is CancellationException)
        val expected = when {
            !committed -> old
            forget -> null
            else -> next
        }
        assertEquals(expected, store.reference?.uri)
        val allGrants = setOf(old) + access.persisted
        assertEquals(setOfNotNull(expected), allGrants - access.released.toSet())
    }

    @Test
    fun concurrentReplacementWaitsForCancelledCommittedSelectionAndReconcilesActualOwner() = runTest {
        checkConcurrentSelection(1, true)
        checkConcurrentSelection(2, false)
    }

    @Test
    fun seededOverlappingSelectionsPreserveExactlyTheCommittedGrant() = runTest {
        val random = Random(906)
        repeat(24) { checkConcurrentSelection(random.nextInt(), random.nextBoolean()) }
    }

    private suspend fun kotlinx.coroutines.test.TestScope.checkConcurrentSelection(id: Int, commitFirst: Boolean) {
        val old = Uri.parse("content://documents/old/$id")
        val first = Uri.parse("content://documents/first/$id")
        val next = Uri.parse("content://documents/next/$id")
        val original = StoredCertificateReference(old, "old.p12", "application/pkcs12", 100, null)
        val store = OverlappingReferenceStore(original, commitFirst)
        val access = validAccess()
        val repo = CertificateRepository(access, store, Pkcs12Loader(), UnconfinedTestDispatcher(testScheduler))
        val selection = async { repo.select(first) }
        store.firstWrite.await()
        val replacement = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { repo.select(next) }
        // A competing operation cannot acquire a grant before the first transition reconciles.
        assertEquals(listOf(first), access.persisted)
        assertFalse(replacement.isCompleted)
        selection.cancelAndJoin()
        assertTrue(replacement.await() is CertificateSelectionResult.Success)
        assertEquals(next, store.read()?.uri)
        assertEquals(setOf(next), (setOf(old) + access.persisted) - access.released.toSet())
    }

    @Test
    fun cancelledCatalogueReplacementAndConcurrentInactiveSaveKeepEveryReferencedGrant() = runBlocking {
        checkCatalogueOverlap(true, 0)
        checkCatalogueOverlap(false, 1)
    }

    @Test
    fun seededCatalogueOwnershipIncludesInactiveEntriesDuringCancellation() = runBlocking {
        val random = Random(907)
        repeat(12) { checkCatalogueOverlap(random.nextBoolean(), it + 2) }
    }

    private suspend fun kotlinx.coroutines.CoroutineScope.checkCatalogueOverlap(commit: Boolean, id: Int) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scopes += it }
        val catalog = PreferencesCertificateReferenceStore(PreferenceDataStoreFactory.create(scope = scope) {
            File(temporaryFolder.root, "ownership-$id.preferences_pb")
        })
        val old = Uri.parse("content://documents/old/$id")
        val next = Uri.parse("content://documents/next/$id")
        val inactive = Uri.parse("content://documents/inactive/$id")
        val original = StoredCertificateReference(old, "old.p12", "application/pkcs12", 100, null)
        catalog.write(original)
        catalog.add(original.copy(uri = inactive))
        val started = CompletableDeferred<Unit>()
        val store = object : CertificateReferenceCatalogStore by catalog {
            override suspend fun write(reference: StoredCertificateReference) {
                if (commit) catalog.write(reference)
                started.complete(Unit)
                kotlinx.coroutines.awaitCancellation()
            }
        }
        val events = mutableListOf<String>()
        val access = validAccess(events)
        val repo = CertificateRepository(access, store, Pkcs12Loader(), Dispatchers.Unconfined)
        val selection = async { repo.select(next) }
        started.await()
        val save = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { repo.saveInactive(old) }
        assertEquals(listOf(next), access.persisted)
        selection.cancelAndJoin()
        val result = save.await()
        if (commit) assertTrue(result is CertificateSelectionResult.Success)
        else assertSelectionFailure(CertificateSelectionErrorCode.ALREADY_SAVED, result)
        val grants = mutableSetOf(old.toString(), inactive.toString())
        events.forEach { event ->
            if (event.startsWith("persist:")) grants += event.removePrefix("persist:")
            if (event.startsWith("release:")) grants -= event.removePrefix("release:")
        }
        assertEquals(catalog.readCatalog().entries.mapNotNull { it.reference?.uri?.toString() }.toSet(), grants)
        assertEquals(if (commit) next else old, catalog.read()?.uri)
        assertFalse(inactive in access.released)
    }

    private class OverlappingReferenceStore(
        private var current: StoredCertificateReference?,
        private val commitFirst: Boolean,
    ) : CertificateReferenceStore {
        val firstWrite = CompletableDeferred<Unit>()
        override suspend fun read() = current

        override suspend fun write(reference: StoredCertificateReference) {
            if (!firstWrite.isCompleted) {
                if (commitFirst) current = reference
                firstWrite.complete(Unit)
                kotlinx.coroutines.awaitCancellation()
            }
            current = reference
        }

        override suspend fun clear() { current = null }
    }

    private fun repository(
        access: FakeDocumentAccess,
        store: FakeReferenceStore = FakeReferenceStore(),
    ): CertificateRepository = CertificateRepository(
        documentAccess = access,
        referenceStore = store,
        loader = Pkcs12Loader(
            clock = Clock.fixed(TestCertificateFactory.now, ZoneOffset.UTC),
        ),
        ioDispatcher = UnconfinedTestDispatcher(),
    )

    private fun validAccess(events: MutableList<String> = mutableListOf()) =
        FakeDocumentAccess(events).apply {
            metadata = CertificateDocumentMetadata(
                "identity.p12",
                "application/x-pkcs12",
                1024,
            )
        }

    private fun assertSelectionFailure(
        expected: CertificateSelectionErrorCode,
        result: CertificateSelectionResult,
    ) {
        assertEquals(expected, (result as CertificateSelectionResult.Failure).code)
    }

    private fun assertFailure(
        expected: CertificateErrorCode,
        result: CertificateLoadResult,
    ) {
        assertEquals(expected, (result as CertificateLoadResult.Failure).code)
    }

    private class FakeDocumentAccess(
        private val events: MutableList<String> = mutableListOf(),
    ) : CertificateDocumentAccess {
        var metadata = CertificateDocumentMetadata(
            "identity.p12",
            "application/x-pkcs12",
            100,
        )
        var content: ByteArray = byteArrayOf(1)
        var metadataFailure = false
        var persistFailure = false
        var releaseFailure = false
        var openFailure = false
        var openOverride: InputStream? = null
        var metadataCalls = 0
        val persisted = mutableListOf<Uri>()
        val released = mutableListOf<Uri>()
        val opened = mutableListOf<Uri>()

        override fun queryMetadata(uri: Uri): CertificateDocumentMetadata {
            metadataCalls += 1
            if (metadataFailure) throw SecurityException("metadata canary")
            return metadata
        }

        override fun takePersistableReadPermission(uri: Uri) {
            if (persistFailure) throw SecurityException("permission canary")
            persisted += uri
            events += "persist:$uri"
        }

        override fun releasePersistableReadPermission(uri: Uri) {
            released += uri
            events += "release:$uri"
            if (releaseFailure) throw SecurityException("release canary")
        }

        override fun open(uri: Uri): InputStream {
            opened += uri
            if (openFailure) throw SecurityException("open canary")
            return openOverride ?: ByteArrayInputStream(content)
        }
    }

    private class BlockingInputStream(
        bytes: ByteArray,
        private val readStarted: CountDownLatch,
        private val allowRead: CountDownLatch,
    ) : InputStream() {
        private val delegate = ByteArrayInputStream(bytes)
        private var blocked = false

        override fun read(): Int {
            blockOnce()
            return delegate.read()
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            blockOnce()
            return delegate.read(buffer, offset, length)
        }

        override fun close() = delegate.close()

        private fun blockOnce() {
            if (blocked) return
            blocked = true
            readStarted.countDown()
            check(allowRead.await(5, TimeUnit.SECONDS))
        }
    }

    private class RecordingReferenceStore(
        initial: StoredCertificateReference,
    ) : CertificateReferenceStore {
        var reference: StoredCertificateReference? = initial
        val writes = mutableListOf<StoredCertificateReference>()

        override suspend fun read(): StoredCertificateReference? = reference

        override suspend fun write(reference: StoredCertificateReference) {
            writes += reference
            this.reference = reference
        }

        override suspend fun clear() {
            reference = null
        }
    }

    private class BlockingReferenceStore : CertificateReferenceStore {
        val writeStarted = CompletableDeferred<Unit>()
        private val finishWrite = CompletableDeferred<Unit>()
        var reference: StoredCertificateReference? = null

        override suspend fun read(): StoredCertificateReference? = reference

        override suspend fun write(reference: StoredCertificateReference) {
            writeStarted.complete(Unit)
            finishWrite.await()
            this.reference = reference
        }

        override suspend fun clear() {
            reference = null
        }
    }

    private class FakeReferenceStore(
        private val events: MutableList<String> = mutableListOf(),
    ) : CertificateReferenceStore {
        var reference: StoredCertificateReference? = null
        var writeFailure = false
        var cancelAfterCommit: Boolean? = null

        override suspend fun read(): StoredCertificateReference? = reference

        override suspend fun write(reference: StoredCertificateReference) {
            if (writeFailure) throw IllegalStateException("store canary")
            interruptibleUpdate {
                this.reference = reference
                events += "store:${reference.uri}"
            }
        }

        override suspend fun clear() = interruptibleUpdate { reference = null }

        private fun interruptibleUpdate(change: () -> Unit) {
            if (cancelAfterCommit == false) throw CancellationException("before commit")
            change()
            if (cancelAfterCommit == true) throw CancellationException("after commit")
        }
    }
}
