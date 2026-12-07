package dev.junta.firmamobile.ui

import android.net.Uri
import dev.junta.firmamobile.certificate.CertificateEntryChoice
import dev.junta.firmamobile.certificate.CertificateUnlockBootTime
import dev.junta.firmamobile.certificate.CertificateUnlockBootTimeSource
import dev.junta.firmamobile.certificate.CertificateUnlockCache
import dev.junta.firmamobile.certificate.CertificateUnlockKeyProvider
import dev.junta.firmamobile.certificate.CertificateUnlockRecordStorage
import dev.junta.firmamobile.certificate.EncryptedCertificateUnlockCache
import dev.junta.firmamobile.certificate.NoOpCertificateUnlockCache
import dev.junta.firmamobile.certificate.CertificateErrorCode
import dev.junta.firmamobile.certificate.CertificateGateway
import dev.junta.firmamobile.certificate.CertificateLoadResult
import dev.junta.firmamobile.certificate.CertificateSelectionResult
import dev.junta.firmamobile.certificate.CertificateSession
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.StoredCertificateReference
import dev.junta.firmamobile.signing.syntheticIdentity
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import javax.crypto.KeyGenerator
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Before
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
@OptIn(ExperimentalCoroutinesApi::class)
class CertificateViewModelEntryChoiceTest {
    private val dispatcher = StandardTestDispatcher()
    private val reference = StoredCertificateReference(
        Uri.parse("content://documents/several"), "several.p12", "application/x-pkcs12", 100, null,
    )
    private val choices = listOf(choice(1, "a"), choice(2, "b"))
    private val identity = syntheticIdentity()
    private val clock = Clock.fixed(identity.certificate.notBefore.toInstant().plusSeconds(60), ZoneOffset.UTC)

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun multipleKeysOfferTheEntriesAndTheChosenOneUnlocksWithTheTypedPassword() = runTest(dispatcher) {
        val gateway = ChoiceGateway()
        val viewModel = choosing(gateway)
        assertEquals(choices, (viewModel.state.value as CertificateUiState.Locked).choices)
        assertEquals(null, (viewModel.state.value as CertificateUiState.Locked).error)

        viewModel.chooseCertificate(choices[1])
        runCurrent()

        assertEquals(listOf("b" to "secret"), gateway.chosen)
        assertTrue(viewModel.state.value is CertificateUiState.Unlocked)
        assertTrue("The held password copy must be cleared", gateway.chosenPassword!!.all { it == '\u0000' })
    }

    @Test
    fun everyExitDropsTheChoiceSoNoEntryCanBeUnlockedLater() = runTest(dispatcher) {
        val exits: List<Pair<String, (CertificateViewModel) -> Unit>> = listOf(
            "cancel" to { it.cancelCertificateChoice() },
            "lock" to { it.lock() },
            "new file" to { it.prepareForCertificateSelection() },
            "background" to { it.onAppBackgrounded() },
            "memory pressure" to { it.onMemoryPressure() },
            "foreign choice" to { it.chooseCertificate(choice(3, "c")) },
        )
        for ((name, exit) in exits) {
            val gateway = ChoiceGateway()
            val viewModel = choosing(gateway)
            assertEquals(name, choices, (viewModel.state.value as CertificateUiState.Locked).choices)
            exit(viewModel)
            runCurrent()
            assertEquals(name, emptyList<CertificateEntryChoice>(), (viewModel.state.value as CertificateUiState.Locked).choices)
            viewModel.chooseCertificate(choices[0])
            runCurrent()
            assertEquals(name, emptyList<Pair<String, String>>(), gateway.chosen)
        }
    }

    @Test
    fun theChoiceExpires() = runTest(dispatcher) {
        val gateway = ChoiceGateway()
        val viewModel = choosing(gateway)
        assertEquals(choices, (viewModel.state.value as CertificateUiState.Locked).choices)
        advanceTimeBy(119_000)
        runCurrent()
        assertEquals(choices, (viewModel.state.value as CertificateUiState.Locked).choices)
        advanceTimeBy(2_000)
        advanceUntilIdle()
        assertEquals(emptyList<CertificateEntryChoice>(), (viewModel.state.value as CertificateUiState.Locked).choices)
        viewModel.chooseCertificate(choices[0])
        advanceUntilIdle()
        assertTrue(gateway.chosen.isEmpty())
    }

    @Test
    fun unlistableFileKeepsTheMultipleKeysError() = runTest(dispatcher) {
        val gateway = ChoiceGateway().apply { listed = emptyList() }
        val viewModel = viewModel(gateway)
        advanceUntilIdle()
        viewModel.unlock("secret".toCharArray())
        advanceUntilIdle()
        assertEquals(
            CertificateUiState.Locked(reference, null, CertificateUiError.MULTIPLE_PRIVATE_KEYS),
            viewModel.state.value,
        )
    }

    @Test
    fun firstChoicePersistsTheBoundReferenceAndRestoresAfterRestart() = runTest(dispatcher) {
        val gateway = ChoiceGateway()
        val fixture = CacheFixture()
        val model = choosing(gateway, fixture.fresh())
        model.chooseCertificate(choices[1])
        runCurrent()

        val bound = gateway.currentReference()
        assertEquals("b", bound.selectedCertificateSha256)
        assertEquals(bound, (model.state.value as CertificateUiState.Unlocked).reference)
        val restarted = viewModel(gateway, fixture.fresh())
        runCurrent()
        assertEquals(bound, (restarted.state.value as CertificateUiState.Unlocked).reference)
    }

    @Test
    fun reselectionRejectsOldBindingAndRestoresNewBinding() = runTest(dispatcher) {
        val a = reference.copy(selectedCertificateSha256 = "a")
        val b = reference.copy(selectedCertificateSha256 = "b")
        val gateway = ChoiceGateway().apply { committed = a; forceChoices = true }
        val fixture = CacheFixture()
        assertTrue(fixture.fresh().store(a, "secret".toCharArray(), clock.instant(),
            clock.instant().plusSeconds(3600), MONOTONIC_NANOS))
        assertNull(fixture.fresh().restore(b, clock.instant()))

        val model = choosing(gateway, fixture.fresh())
        model.chooseCertificate(choices[1])
        runCurrent()
        val bound = gateway.currentReference()
        assertEquals("b", bound.selectedCertificateSha256)
        assertEquals(bound, (model.state.value as CertificateUiState.Unlocked).reference)
        val restarted = viewModel(gateway, fixture.fresh())
        runCurrent()
        assertEquals(bound, (restarted.state.value as CertificateUiState.Unlocked).reference)
    }

    @Test
    fun mismatchedCommittedReferenceNeverUnlocksOrPersists() = runTest(dispatcher) {
        val expected = reference.copy(selectedCertificateSha256 = "b")
        val mismatches = listOf(
            expected.copy(selectedCertificateSha256 = "a"),
            expected.copy(selectedCertificateSha256 = null),
            expected.copy(uri = Uri.parse("content://documents/other")),
            expected.copy(displayName = "other.p12"),
            expected.copy(mimeType = "application/octet-stream"),
            expected.copy(size = 101),
        )
        for (mismatch in mismatches) {
            val gateway = ChoiceGateway().apply { choiceOverride = mismatch }
            val fixture = CacheFixture()
            val model = choosing(gateway, fixture.fresh())
            model.chooseCertificate(choices[1])
            runCurrent()
            assertEquals(CertificateUiError.STORAGE_FAILURE, (model.state.value as CertificateUiState.Locked).error)
            assertNull(fixture.bytes)
            assertNull(fixture.fresh().restore(mismatch, clock.instant()))
            assertNull(fixture.fresh().restore(expected, clock.instant()))
        }
    }

    @Test
    fun lockDuringCommittedReferenceReadDoesNotPublishOrPersistTheChosenUnlock() = runTest(dispatcher) {
        val gateway = ChoiceGateway()
        val fixture = CacheFixture()
        val model = choosing(gateway, fixture.fresh())
        val readStarted = CompletableDeferred<Unit>()
        val finishRead = CompletableDeferred<Unit>()
        gateway.beforeRead = {
            readStarted.complete(Unit)
            withContext(NonCancellable) { finishRead.await() }
        }

        model.chooseCertificate(choices[1])
        runCurrent()
        assertTrue(readStarted.isCompleted)
        model.lock()
        finishRead.complete(Unit)
        runCurrent()

        assertTrue(model.state.value is CertificateUiState.Locked)
        assertNull(fixture.bytes)
        assertTrue(gateway.chosenPassword!!.all { it == '\u0000' })
    }

    private fun TestScope.choosing(
        gateway: ChoiceGateway,
        cache: CertificateUnlockCache = NoOpCertificateUnlockCache,
    ): CertificateViewModel {
        val viewModel = viewModel(gateway, cache)
        runCurrent()
        viewModel.unlock("secret".toCharArray())
        runCurrent()
        return viewModel
    }

    private fun viewModel(
        gateway: CertificateGateway,
        cache: CertificateUnlockCache = NoOpCertificateUnlockCache,
    ) = CertificateViewModel(
        gateway = gateway,
        session = CertificateSession(clock, Duration.ofHours(24), monotonicNanos = { MONOTONIC_NANOS }),
        unlockCache = cache,
        clock = clock,
        unlockDuration = Duration.ofHours(1),
        ioDispatcher = dispatcher,
    )

    private fun choice(number: Int, hash: String) = CertificateEntryChoice(
        number,
        CertificateSummary("Owner $number", "Issuer", Instant.EPOCH, Instant.EPOCH.plusSeconds(1)),
        hash,
    )

    private inner class CacheFixture : CertificateUnlockRecordStorage {
        var bytes: ByteArray? = null
            private set
        private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

        override fun read(): ByteArray? = bytes?.copyOf()

        override fun write(record: ByteArray): Boolean {
            bytes = record.copyOf()
            return true
        }

        override fun clear(): Boolean {
            bytes = null
            return true
        }

        fun fresh() = EncryptedCertificateUnlockCache(
            storage = this,
            keyProvider = CertificateUnlockKeyProvider { key },
            bootTimeSource = CertificateUnlockBootTimeSource { CertificateUnlockBootTime(1, MONOTONIC_NANOS) },
            sessionMonotonicNanos = { MONOTONIC_NANOS },
            ioDispatcher = dispatcher,
        )
    }

    private inner class ChoiceGateway : CertificateGateway {
        var listed = choices
        val chosen = mutableListOf<Pair<String, String>>()
        var chosenPassword: CharArray? = null

        var committed = reference
        var choiceOverride: StoredCertificateReference? = null
        var forceChoices = false

        var beforeRead: suspend () -> Unit = {}

        override suspend fun currentReference(): StoredCertificateReference {
            beforeRead()
            return committed
        }

        override suspend fun select(uri: Uri): CertificateSelectionResult = error("Not used")

        override suspend fun unlock(password: CharArray): CertificateLoadResult =
            if (forceChoices || committed.selectedCertificateSha256 == null) {
                CertificateLoadResult.Failure(CertificateErrorCode.MULTIPLE_PRIVATE_KEYS)
            } else CertificateLoadResult.Success(identity)

        override suspend fun forget() = error("Not used")

        override suspend fun certificateChoices(password: CharArray) = listed

        override suspend fun unlockChosen(password: CharArray, certificateSha256: String): CertificateLoadResult {
            chosen += certificateSha256 to String(password)
            chosenPassword = password
            committed = choiceOverride ?: committed.copy(
                selectedCertificateSha256 = certificateSha256, summary = identity.summary,
            )
            forceChoices = false
            return CertificateLoadResult.Success(identity)
        }
    }

    private companion object {
        const val MONOTONIC_NANOS = 1_000_000_000L
    }
}
