package dev.junta.firmamobile.ui

import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.CachedCertificateUnlock
import dev.junta.firmamobile.certificate.CertificateErrorCode
import dev.junta.firmamobile.certificate.CertificateGateway
import dev.junta.firmamobile.certificate.CertificateLoadResult
import dev.junta.firmamobile.certificate.CertificateSelectionErrorCode
import dev.junta.firmamobile.certificate.CertificateSelectionResult
import dev.junta.firmamobile.certificate.CertificateSession
import dev.junta.firmamobile.certificate.CertificateUnlockCache
import dev.junta.firmamobile.certificate.KeystoreSigningKeyImporter
import dev.junta.firmamobile.certificate.StoredCertificateEntry
import dev.junta.firmamobile.certificate.StoredCertificateReference
import dev.junta.firmamobile.certificate.StoredKeystoreLevel
import dev.junta.firmamobile.certificate.StoredSigningKeyReference
import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@OptIn(ExperimentalCoroutinesApi::class)
class UiStateRaceHardeningTest {
    @get:Rule val rule = createComposeRule()
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun overlappingSelectionChangePreservesPreviousReferenceWhenSecondFails() = runTest(dispatcher) {
        val active = entry("active")
        val cache = SuspendingRevokeCache()
        val firstSelectGate = CompletableDeferred<Unit>()
        val gateway = RaceGateway(active).apply {
            onSelect = { target -> if (target == uri("first")) firstSelectGate.await() }
        }
        val viewModel = viewModel(gateway, cache)
        advanceUntilIdle()
        assertEquals(CertificateUiState.Locked(active.reference!!, null, null), viewModel.state.value)

        viewModel.onCertificateSelected(uri("first"))
        assertEquals(CertificateUiState.LoadingReference, viewModel.state.value)
        runCurrent()

        cache.verified = false
        viewModel.onCertificateSelected(uri("second"))
        assertEquals(CertificateUiState.LoadingReference, viewModel.state.value)
        firstSelectGate.complete(Unit)
        advanceUntilIdle()

        assertEquals(
            CertificateUiState.Locked(active.reference!!, null, CertificateUiError.STORAGE_FAILURE),
            viewModel.state.value,
        )
    }

    @Test
    fun overlappingSelectionThenForgetPreservesPreviousReferenceOnFailure() = runTest(dispatcher) {
        val active = entry("active")
        val cache = SuspendingRevokeCache()
        val firstSelectGate = CompletableDeferred<Unit>()
        val gateway = RaceGateway(active).apply {
            onSelect = { target -> if (target == uri("first")) firstSelectGate.await() }
        }
        val viewModel = viewModel(gateway, cache)
        advanceUntilIdle()

        viewModel.onCertificateSelected(uri("first"))
        runCurrent()

        cache.verified = false
        viewModel.forget()
        firstSelectGate.complete(Unit)
        advanceUntilIdle()

        assertEquals(
            CertificateUiState.Locked(active.reference!!, null, CertificateUiError.STORAGE_FAILURE),
            viewModel.state.value,
        )
    }

    @Test
    fun savedCertificateUseButtonIsDisabledWhileSelectionIsInFlight() {
        val first = entry("first")
        val second = entry("second")
        val uiState = mutableStateOf<CertificateUiState>(CertificateUiState.LoadingReference)
        rule.setContent {
            val actions = SavedCertificatesActions(
                state = SavedCertificatesUiState(entries = listOf(first, second)),
                onAdd = {},
                onSwitch = {},
                onRemove = {},
            )
            CompositionLocalProvider(LocalSavedCertificates provides actions) {
                JuntaFirmaTheme {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        savedCertificatesSection(uiState.value)
                    }
                }
            }
        }

        val useDescription = RuntimeEnvironment.getApplication()
            .getString(R.string.saved_certificate_use_named, "first.p12")
        rule.onNodeWithContentDescription(useDescription).assertIsNotEnabled()

        rule.runOnIdle { uiState.value = CertificateUiState.NoCertificate() }
        rule.onNodeWithContentDescription(useDescription).assertIsEnabled()
    }

    @Test
    fun doubleTapRemoveInactiveEntryDoesNotEmitSpuriousStorageFailure() = runTest(dispatcher) {
        val active = entry("active")
        val saved = entry("saved")
        val cache = SuspendingRevokeCache()
        val removeGate = CompletableDeferred<Unit>()
        val gateway = RaceGateway(active, listOf(active, saved)).apply {
            onRemoveInactive = { removeGate.await() }
        }
        val viewModel = viewModel(gateway, cache)
        advanceUntilIdle()

        viewModel.removeSavedCertificate(saved)
        viewModel.removeSavedCertificate(saved)
        runCurrent()
        removeGate.complete(Unit)
        advanceUntilIdle()

        assertEquals(1, gateway.removeInactiveCalls)
        assertNull(viewModel.savedCertificates.value.error)
        assertEquals(listOf(active), viewModel.savedCertificates.value.entries)
    }

    @Test
    fun activeKeyRemovalAwaitsForgetSelectionBeforeRefreshingCatalog() = runTest(dispatcher) {
        val key = keyedEntry("key")
        val cache = SuspendingRevokeCache()
        val forgetGate = CompletableDeferred<Unit>()
        val gateway = RaceGateway(null, listOf(key), activeKey = key).apply {
            onForgetEntry = { forgetGate.await() }
        }
        val viewModel = viewModel(gateway, cache)
        advanceUntilIdle()
        val baselineSnapshots = gateway.snapshotCalls

        viewModel.removeSavedCertificate(key)
        runCurrent()
        assertEquals(baselineSnapshots, gateway.snapshotCalls)

        forgetGate.complete(Unit)
        advanceUntilIdle()

        assertEquals(baselineSnapshots + 1, gateway.snapshotCalls)
        assertEquals(emptyList<StoredCertificateEntry>(), viewModel.savedCertificates.value.entries)
        assertEquals(CertificateUiState.NoCertificate(), viewModel.state.value)
    }

    @Test
    fun threeOverlappingSelectionsWithDelayedCommitReconcilesToFirstCommittedReference() = runTest(dispatcher) {
        val active = entry("active")
        val committed = entry("committed").reference!!
        val cache = SuspendingRevokeCache()
        val firstGate = CompletableDeferred<Unit>()
        var committedAfterCancel = false
        val gateway = RaceGateway(active).apply {
            onSelect = { target ->
                if (target == uri("first")) {
                    withContext(NonCancellable) {
                        firstGate.await()
                        current = committed
                        committedAfterCancel = true
                    }
                }
            }
        }
        val viewModel = viewModel(gateway, cache)
        advanceUntilIdle()

        viewModel.onCertificateSelected(uri("first"))
        runCurrent()
        viewModel.onCertificateSelected(uri("second"))
        runCurrent()
        cache.verified = false
        viewModel.onCertificateSelected(uri("third"))
        runCurrent()
        assertFalse(committedAfterCancel)

        firstGate.complete(Unit)
        advanceUntilIdle()

        assertTrue(committedAfterCancel)
        assertEquals(
            CertificateUiState.Locked(committed, null, CertificateUiError.STORAGE_FAILURE),
            viewModel.state.value,
        )
    }

    @Test
    fun doubleLockDuringLoadingWithDelayedCommitReconcilesAndRefreshesCatalog() = runTest(dispatcher) {
        val committedEntry = entry("committed")
        val cache = SuspendingRevokeCache()
        val selectGate = CompletableDeferred<Unit>()
        var committedAfterCancel = false
        val gateway = RaceGateway(null).apply {
            onSelect = {
                withContext(NonCancellable) {
                    selectGate.await()
                    current = committedEntry.reference
                    entries = listOf(committedEntry)
                    committedAfterCancel = true
                }
            }
        }
        val viewModel = viewModel(gateway, cache)
        advanceUntilIdle()

        viewModel.onCertificateSelected(uri("first"))
        runCurrent()
        viewModel.lock()
        runCurrent()
        viewModel.lock()
        runCurrent()
        assertFalse(committedAfterCancel)

        selectGate.complete(Unit)
        advanceUntilIdle()

        assertTrue(committedAfterCancel)
        assertEquals(CertificateUiState.Locked(committedEntry.reference!!, null, null), viewModel.state.value)
        assertEquals(listOf(committedEntry), viewModel.savedCertificates.value.entries)
    }

    @Test
    fun lockDuringLoadingFollowedBySelectionBeforeRevocationCompletesDoesNotDeadlock() = runTest(dispatcher) {
        val active = entry("active")
        val revokeStarted = CountDownLatch(1)
        val allowRevoke = CountDownLatch(1)
        val revokeFinished = CountDownLatch(1)
        val cache = object : SuspendingRevokeCache() {
            override fun clearAndReport(): Boolean {
                revokeStarted.countDown()
                allowRevoke.await(5, TimeUnit.SECONDS)
                return verified.also { revokeFinished.countDown() }
            }
        }
        val selectGate = CompletableDeferred<Unit>()
        val gateway = RaceGateway(active).apply {
            onSelect = { target -> if (target == uri("first")) selectGate.await() }
        }
        val ioExecutor = Executors.newSingleThreadExecutor()
        try {
            val viewModel = viewModel(gateway, cache, ioExecutor.asCoroutineDispatcher())
            advanceUntilIdle()

            viewModel.onCertificateSelected(uri("first"))
            runCurrent()
            viewModel.lock()
            runCurrent()
            assertTrue(revokeStarted.await(5, TimeUnit.SECONDS))

            viewModel.onCertificateSelected(uri("second"))
            runCurrent()
            allowRevoke.countDown()
            selectGate.complete(Unit)
            assertTrue(revokeFinished.await(5, TimeUnit.SECONDS))
            val deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (viewModel.state.value is CertificateUiState.LoadingReference &&
                System.nanoTime() < deadlineNanos
            ) {
                advanceUntilIdle()
                Thread.sleep(10)
            }
            advanceUntilIdle()

            assertEquals(
                CertificateUiState.Locked(active.reference!!, null, CertificateUiError.DOCUMENT_UNAVAILABLE),
                viewModel.state.value,
            )
        } finally {
            allowRevoke.countDown()
            ioExecutor.shutdownNow()
        }
    }

    @Test
    fun lockDuringLoadingWithDelayedCommitAndNewFailingSelectionKeepsCommittedReference() = runTest(dispatcher) {
        val active = entry("active")
        val committed = entry("committed").reference!!
        val firstEntered = CompletableDeferred<Unit>()
        val firstGate = CompletableDeferred<Unit>()
        val secondEntered = CompletableDeferred<Unit>()
        val secondGate = CompletableDeferred<Unit>()
        val revokeStarted = CountDownLatch(1)
        val allowRevoke = CountDownLatch(1)
        var revokeCalls = 0
        val cache = object : SuspendingRevokeCache() {
            override fun clearAndReport(): Boolean {
                if (++revokeCalls == 2) {
                    revokeStarted.countDown()
                    allowRevoke.await(5, TimeUnit.SECONDS)
                }
                return verified
            }
        }
        var committedAfterCancel = false
        val gateway = RaceGateway(active).apply {
            onSelect = { target ->
                if (target == uri("first")) {
                    withContext(NonCancellable) {
                        firstEntered.complete(Unit)
                        firstGate.await()
                        current = committed
                        committedAfterCancel = true
                    }
                } else if (target == uri("second")) {
                    secondEntered.complete(Unit)
                    secondGate.await()
                }
            }
        }
        val ioExecutor = Executors.newSingleThreadExecutor()
        try {
            val viewModel = viewModel(gateway, cache, ioExecutor.asCoroutineDispatcher())
            advanceUntilIdle()

            viewModel.onCertificateSelected(uri("first"))
            val enterDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (!firstEntered.isCompleted && System.nanoTime() < enterDeadline) {
                runCurrent()
                Thread.sleep(5)
            }
            assertTrue(firstEntered.isCompleted)

            viewModel.lock()
            runCurrent()
            assertTrue(revokeStarted.await(5, TimeUnit.SECONDS))

            viewModel.onCertificateSelected(uri("second"))
            assertEquals(CertificateUiState.LoadingReference, viewModel.state.value)
            runCurrent()
            assertFalse(committedAfterCancel)

            firstGate.complete(Unit)
            allowRevoke.countDown()
            val secondDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (!secondEntered.isCompleted && System.nanoTime() < secondDeadline) {
                runCurrent()
                Thread.sleep(5)
            }
            assertTrue(secondEntered.isCompleted)
            assertEquals(CertificateUiState.LoadingReference, viewModel.state.value)

            secondGate.complete(Unit)
            advanceUntilIdle()

            assertTrue(committedAfterCancel)
            assertEquals(committed, gateway.currentReference())
            assertEquals(
                CertificateUiState.Locked(committed, null, CertificateUiError.DOCUMENT_UNAVAILABLE),
                viewModel.state.value,
            )
        } finally {
            firstGate.complete(Unit)
            allowRevoke.countDown()
            secondGate.complete(Unit)
            ioExecutor.shutdownNow()
        }
    }

    @Test
    fun activeKeyRemovalPropagatesRevocationRefusalError() = runTest(dispatcher) {
        val key = keyedEntry("key")
        val cache = SuspendingRevokeCache().apply { verified = false }
        val gateway = RaceGateway(null, listOf(key), activeKey = key)
        val viewModel = viewModel(gateway, cache)
        advanceUntilIdle()

        viewModel.removeSavedCertificate(key)
        advanceUntilIdle()

        assertEquals(CertificateUiError.STORAGE_FAILURE, viewModel.savedCertificates.value.error)
        assertEquals(CertificateUiState.NoCertificate(CertificateUiError.STORAGE_FAILURE), viewModel.state.value)
        assertEquals(listOf(key), viewModel.savedCertificates.value.entries)
    }

    @Test
    fun activeKeyRemovalPropagatesForgetExceptionError() = runTest(dispatcher) {
        val key = keyedEntry("key")
        val cache = SuspendingRevokeCache()
        val gateway = RaceGateway(null, listOf(key), activeKey = key).apply {
            onForgetEntry = { throw IllegalStateException("disk error") }
        }
        val viewModel = viewModel(gateway, cache)
        advanceUntilIdle()

        viewModel.removeSavedCertificate(key)
        advanceUntilIdle()

        assertEquals(CertificateUiError.STORAGE_FAILURE, viewModel.savedCertificates.value.error)
        assertEquals(CertificateUiState.NoCertificate(CertificateUiError.STORAGE_FAILURE), viewModel.state.value)
    }

    @Test
    fun cancelledSelectionThatAlreadyCommittedReconcilesToCommittedReference() = runTest(dispatcher) {
        val active = entry("active")
        val committed = entry("committed").reference!!
        val cache = SuspendingRevokeCache()
        val selectGate = CompletableDeferred<Unit>()
        val gateway = RaceGateway(active).apply {
            onSelect = { target ->
                if (target == uri("first")) {
                    current = committed
                    selectGate.await()
                }
            }
        }
        val viewModel = viewModel(gateway, cache)
        advanceUntilIdle()

        viewModel.onCertificateSelected(uri("first"))
        runCurrent()

        cache.verified = false
        viewModel.onCertificateSelected(uri("second"))
        selectGate.complete(Unit)
        advanceUntilIdle()

        assertEquals(
            CertificateUiState.Locked(committed, null, CertificateUiError.STORAGE_FAILURE),
            viewModel.state.value,
        )
    }

    @Test
    fun lockDuringLoadingReferenceFromNoCertificateResolvesToNoCertificate() = runTest(dispatcher) {
        val cache = SuspendingRevokeCache()
        val selectGate = CompletableDeferred<Unit>()
        val gateway = RaceGateway(null).apply {
            onSelect = { selectGate.await() }
        }
        val viewModel = viewModel(gateway, cache)
        advanceUntilIdle()
        assertEquals(CertificateUiState.NoCertificate(), viewModel.state.value)

        viewModel.onCertificateSelected(uri("first"))
        assertEquals(CertificateUiState.LoadingReference, viewModel.state.value)
        runCurrent()

        viewModel.lock()
        selectGate.complete(Unit)
        advanceUntilIdle()

        assertEquals(CertificateUiState.NoCertificate(), viewModel.state.value)
    }

    @Test
    fun activeKeyRemovalSupersededBySwitchDoesNotEmitFalseSuccess() = runTest(dispatcher) {
        val key = keyedEntry("key")
        val saved = entry("saved")
        val cache = SuspendingRevokeCache()
        val forgetGate = CompletableDeferred<Unit>()
        val gateway = RaceGateway(null, listOf(key, saved), activeKey = key).apply {
            onForgetEntry = { forgetGate.await() }
        }
        val viewModel = viewModel(gateway, cache)
        advanceUntilIdle()

        viewModel.removeSavedCertificate(key)
        runCurrent()

        viewModel.switchToSavedCertificate(saved)
        forgetGate.complete(Unit)
        advanceUntilIdle()

        assertEquals(
            CertificateUiState.Locked(saved.reference!!, null, null),
            viewModel.state.value,
        )
        assertNull(viewModel.savedCertificates.value.error)
    }

    @Test
    fun browserClearStateInvalidationResetsBusyFlagsAndRejectsLateCallbacks() {
        val clearState = BrowserClearState(initialClientAuthPreparing = true)
        val profile = ProfileId("test-profile")
        val sessionReq = clearState.sessionDataClearLease.begin(profile)
        val clientAuthReq = clearState.clientAuthSessionPrepareLease.begin(profile)
        val globalReq = clearState.globalDataClearLease.begin(Any())
        val siteReq = clearState.siteDataClearLease.begin(Unit)
        clearState.sessionExitInProgress = true
        clearState.globalClearInProgress = true
        clearState.siteClearInProgress = true

        clearState.invalidateAll()

        assertFalse(clearState.sessionExitInProgress)
        assertFalse(clearState.globalClearInProgress)
        assertFalse(clearState.siteClearInProgress)
        assertFalse(clearState.clientAuthPreparing)
        assertFalse(clearState.sessionDataClearLease.consume(sessionReq))
        assertFalse(clearState.clientAuthSessionPrepareLease.consume(clientAuthReq))
        assertFalse(clearState.globalDataClearLease.consume(globalReq))
        assertFalse(clearState.siteDataClearLease.consume(siteReq))
    }

    @Test
    fun browserClearStateSupportsPerLeaseInvalidationAndDoubleSubmitGuard() {
        val clearState = BrowserClearState(initialClientAuthPreparing = true)
        val profile = ProfileId("test-profile")
        val clientAuthReq = clearState.clientAuthSessionPrepareLease.begin(profile)
        val sessionReq = clearState.tryBeginSessionClear(profile)
        assertTrue(sessionReq != null)
        assertTrue(clearState.sessionExitInProgress)
        assertNull(clearState.tryBeginSessionClear(profile))

        val globalReq = clearState.globalDataClearLease.begin(Any())
        clearState.globalClearInProgress = true
        val siteReq = clearState.siteDataClearLease.begin(Unit)
        clearState.siteClearInProgress = true

        clearState.invalidateSessionClear()
        assertFalse(clearState.sessionExitInProgress)
        assertFalse(clearState.sessionDataClearLease.consume(sessionReq!!))
        assertTrue(clearState.clientAuthPreparing)
        assertTrue(clearState.globalClearInProgress)
        assertTrue(clearState.siteClearInProgress)

        clearState.invalidateGlobalClear()
        assertFalse(clearState.globalClearInProgress)
        assertFalse(clearState.globalDataClearLease.consume(globalReq))

        clearState.invalidateSiteClear()
        assertFalse(clearState.siteClearInProgress)
        assertFalse(clearState.siteDataClearLease.consume(siteReq))

        assertTrue(clearState.clientAuthSessionPrepareLease.consume(clientAuthReq))
    }

    @Test
    fun browserClearStateKeepsSessionExitAndClientAuthPreparationLeasesIndependent() {
        val clearState = BrowserClearState(initialClientAuthPreparing = true)
        val profile = ProfileId("test-profile")
        val clientAuthReq = clearState.clientAuthSessionPrepareLease.begin(profile)

        clearState.invalidateClientAuthPreparation()
        clearState.sessionExitInProgress = true
        val sessionReq = clearState.sessionDataClearLease.begin(profile)

        assertFalse(clearState.clientAuthPreparing)
        assertFalse(clearState.clientAuthSessionPrepareLease.consume(clientAuthReq))
        assertTrue(clearState.sessionExitInProgress)
        assertTrue(clearState.sessionDataClearLease.consume(sessionReq))
    }

    private fun viewModel(
        gateway: CertificateGateway,
        cache: CertificateUnlockCache,
        io: CoroutineDispatcher = dispatcher,
    ) = CertificateViewModel(
        gateway = gateway,
        session = CertificateSession(),
        unlockCache = cache,
        unlockDuration = Duration.ofHours(1),
        ioDispatcher = io,
    )

    private fun uri(name: String) = Uri.parse("content://documents/$name")

    private fun entry(name: String) = StoredCertificateEntry(
        id = name,
        revision = 1,
        reference = StoredCertificateReference(uri(name), "$name.p12", "application/x-pkcs12", 100, null),
    )

    private fun keyedEntry(name: String) = StoredCertificateEntry(
        id = name,
        revision = 1,
        reference = null,
        signingKey = StoredSigningKeyReference(
            1,
            KeystoreSigningKeyImporter.ALIAS_PREFIX + "a".repeat(32),
            StoredKeystoreLevel.TEE,
            "b".repeat(64),
            "$name.p12",
        ),
    )

    private open class SuspendingRevokeCache : CertificateUnlockCache {
        var verified = true
        override val requiresExplicitRestore = true

        override suspend fun store(
            reference: StoredCertificateReference,
            password: CharArray,
            issuedAt: Instant,
            expiresAt: Instant,
            observedAtMonotonicNanos: Long,
        ) = true

        override suspend fun restore(reference: StoredCertificateReference, now: Instant): CachedCertificateUnlock? =
            null

        override fun clear() = Unit

        override fun clearAndReport(): Boolean = verified
    }

    private class RaceGateway(
        initial: StoredCertificateEntry?,
        initialEntries: List<StoredCertificateEntry> = listOfNotNull(initial),
        var activeKey: StoredCertificateEntry? = null,
    ) : CertificateGateway {
        var current: StoredCertificateReference? = initial?.reference
        var entries: List<StoredCertificateEntry> = initialEntries
        var removeInactiveCalls = 0
        var snapshotCalls = 0
        var onSelect: suspend (Uri) -> Unit = {}
        var onRemoveInactive: suspend () -> Unit = {}
        var onForgetEntry: suspend () -> Unit = {}

        override suspend fun currentReference() = current

        override suspend fun currentKeyEntry() = activeKey

        override suspend fun savedEntries(): List<StoredCertificateEntry> {
            snapshotCalls++
            return entries
        }

        override suspend fun select(uri: Uri): CertificateSelectionResult {
            onSelect(uri)
            return CertificateSelectionResult.Failure(CertificateSelectionErrorCode.DOCUMENT_UNAVAILABLE)
        }

        override suspend fun unlock(password: CharArray): CertificateLoadResult =
            CertificateLoadResult.Failure(CertificateErrorCode.NO_CERTIFICATE_SELECTED)

        override suspend fun forget() {
            current = null
        }

        override suspend fun forget(entry: StoredCertificateEntry) {
            onForgetEntry()
            check(entry == activeKey)
            entries = entries - entry
            activeKey = null
        }

        override suspend fun saveInactive(uri: Uri): CertificateSelectionResult =
            CertificateSelectionResult.Failure(CertificateSelectionErrorCode.STORAGE_FAILURE)

        override suspend fun removeInactive(entry: StoredCertificateEntry) {
            removeInactiveCalls++
            onRemoveInactive()
            check(entries.any { it.id == entry.id }) { "Stale certificate entry" }
            entries = entries - entry
        }

        override suspend fun activate(entry: StoredCertificateEntry): CertificateSelectionResult {
            if (entry !in entries) {
                return CertificateSelectionResult.Failure(CertificateSelectionErrorCode.DOCUMENT_UNAVAILABLE)
            }
            current = entry.reference
            activeKey = null
            return CertificateSelectionResult.Success(checkNotNull(entry.reference))
        }
    }
}
