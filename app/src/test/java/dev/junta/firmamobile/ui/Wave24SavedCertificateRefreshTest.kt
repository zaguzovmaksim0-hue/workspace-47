package dev.junta.firmamobile.ui

import android.net.Uri
import dev.junta.firmamobile.certificate.CertificateGateway
import dev.junta.firmamobile.certificate.CertificateLoadResult
import dev.junta.firmamobile.certificate.CertificateSelectionResult
import dev.junta.firmamobile.certificate.CertificateSession
import dev.junta.firmamobile.certificate.SavedCertificateCatalogSnapshot
import dev.junta.firmamobile.certificate.StoredCertificateEntry
import dev.junta.firmamobile.certificate.StoredCertificateReference
import dev.junta.firmamobile.certificate.StoredKeystoreLevel
import dev.junta.firmamobile.certificate.StoredSigningKeyReference
import java.io.IOException
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
class Wave24SavedCertificateRefreshTest {
    private val dispatcher = StandardTestDispatcher()
    private val gateway = SnapshotGateway()
    private val key = StoredCertificateEntry(
        "key", 1, null, StoredSigningKeyReference(1, "metadata", StoredKeystoreLevel.TEE, "a".repeat(64), "key"),
    )

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun startupWaitsForCleanupAndPublishesOneSnapshot() = runTest(dispatcher) {
        val cleanup = CompletableDeferred<Unit>()
        gateway.beforeReference = { cleanup.await() }
        gateway.snapshot = SavedCertificateCatalogSnapshot(listOf(key), true, key)
        val model = model()
        runCurrent()
        assertEquals(0, gateway.reads)
        assertEquals(SavedCertificatesUiState(), model.savedCertificates.value)
        cleanup.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, gateway.reads)
        assertEquals(SavedCertificatesUiState(listOf(key), null, true, key), model.savedCertificates.value)
    }

    @Test
    fun slowerStartupCannotOverwriteNewerMutation() = runTest(dispatcher) {
        gateway.snapshot = SavedCertificateCatalogSnapshot(listOf(key), true, key)
        val pending = CompletableDeferred<Unit>()
        gateway.beforeSnapshot = { if (it == 1) pending.await() }
        val model = model()
        runCurrent()
        model.addSavedCertificate(uri("new"))
        advanceUntilIdle()
        val updated = model.savedCertificates.value
        assertEquals(listOf(key, entry("new")), updated.entries)
        assertEquals(key, updated.activeKey)
        assertTrue(updated.keyDeletionPending)
        pending.complete(Unit)
        advanceUntilIdle()
        assertEquals(updated, model.savedCertificates.value)
        assertEquals(2, gateway.reads)
    }

    @Test
    fun cancellationRejectsEvenNonCooperativeSnapshotCompletion() = runTest(dispatcher) {
        gateway.snapshot = SavedCertificateCatalogSnapshot(listOf(key), true, key)
        var continuation: Continuation<Unit>? = null
        gateway.beforeSnapshot = { suspendCoroutine { continuation = it } }
        val model = model()
        runCurrent()
        model.lock()
        runCurrent()
        checkNotNull(continuation).resume(Unit)
        advanceUntilIdle()
        assertEquals(SavedCertificatesUiState(), model.savedCertificates.value)
    }

    @Test
    fun storageFailurePreservesPreviouslyPublishedMetadata() = runTest(dispatcher) {
        gateway.snapshot = SavedCertificateCatalogSnapshot(listOf(key), true, key)
        val model = model()
        advanceUntilIdle()
        val previous = model.savedCertificates.value
        gateway.beforeSnapshot = { throw IOException("Storage unavailable") }
        model.addSavedCertificate(uri("not-yet-visible"))
        advanceUntilIdle()
        assertEquals(previous.copy(error = CertificateUiError.STORAGE_FAILURE), model.savedCertificates.value)
        gateway.beforeSnapshot = {}
        model.addSavedCertificate(uri("recovered"))
        advanceUntilIdle()
        assertNull(model.savedCertificates.value.error)
        assertEquals(gateway.snapshot.savedEntries, model.savedCertificates.value.entries)
    }

    @Test
    fun concurrentMutationRefreshesIgnoreStaleFailuresAndSuccesses() = runTest(dispatcher) {
        val model = model()
        advanceUntilIdle()
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        gateway.beforeSnapshot = {
            when (it) {
                2 -> { first.await(); throw IOException("Stale failure") }
                3 -> second.await()
                else -> Unit
            }
        }
        model.addSavedCertificate(uri("first"))
        runCurrent()
        model.addSavedCertificate(uri("second"))
        runCurrent()
        model.removeSavedCertificate(entry("first"))
        advanceUntilIdle()
        val latest = model.savedCertificates.value
        assertEquals(listOf(entry("second")), latest.entries)
        second.complete(Unit)
        first.complete(Unit)
        advanceUntilIdle()
        assertEquals(latest, model.savedCertificates.value)
        assertNull(latest.error)
        assertEquals(4, gateway.reads)
    }

    private fun model() = CertificateViewModel(gateway, CertificateSession(), ioDispatcher = dispatcher)

    private class SnapshotGateway : CertificateGateway {
        var snapshot = SavedCertificateCatalogSnapshot(emptyList(), false, null)
        var reads = 0
        var beforeReference: suspend () -> Unit = {}
        var beforeSnapshot: suspend (Int) -> Unit = {}

        override suspend fun currentReference(): StoredCertificateReference? {
            beforeReference()
            return null
        }

        override suspend fun savedCertificateSnapshot(): SavedCertificateCatalogSnapshot {
            val captured = snapshot
            beforeSnapshot(++reads)
            return captured
        }

        override suspend fun savedEntries(): List<StoredCertificateEntry> = error("Use snapshot")
        override suspend fun hasPendingKeyDeletion(): Boolean = error("Use snapshot")
        override suspend fun currentKeyEntry(): StoredCertificateEntry? = error("Use snapshot")
        override suspend fun select(uri: Uri): CertificateSelectionResult = error("Not used")
        override suspend fun unlock(password: CharArray): CertificateLoadResult = error("Not used")
        override suspend fun forget(): Unit = error("Not used")

        override suspend fun saveInactive(uri: Uri): CertificateSelectionResult {
            val added = entry(checkNotNull(uri.lastPathSegment))
            snapshot = snapshot.copy(savedEntries = snapshot.savedEntries + added)
            return CertificateSelectionResult.Success(checkNotNull(added.reference))
        }

        override suspend fun removeInactive(entry: StoredCertificateEntry) {
            snapshot = snapshot.copy(savedEntries = snapshot.savedEntries - entry)
        }
    }

    private companion object {
        fun uri(name: String): Uri = Uri.parse("content://documents/$name")

        fun entry(name: String) = StoredCertificateEntry(
            name, 1, StoredCertificateReference(uri(name), "$name.p12", "application/x-pkcs12", null, null),
        )
    }
}
