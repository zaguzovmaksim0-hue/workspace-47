package dev.junta.firmamobile.certificate

import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import java.util.UUID
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
@OptIn(ExperimentalCoroutinesApi::class)
class Wave27ReferenceStoreDispatcherTest {
    @Test
    fun catalogReadsAndInvalidEditsWaitForWorkerInsteadOfDecodingOnMain() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val worker = DelayedDispatcher()
            val expected = catalog(1)
            val data = MemoryPreferences(serialized(expected))
            val store = PreferencesCertificateReferenceStore(data, worker)
            val read = async(Dispatchers.Main) { store.readCatalog() }
            runCurrent()
            assertFalse(read.isCompleted)
            assertEquals(1, worker.pending)
            worker.drain()
            runCurrent()
            assertEquals(expected, read.await())
            assertEquals(0, data.edits)

            val invalid = preferencesOf(CATALOG to "not base64!")
            data.data.value = invalid
            val badRead = async(Dispatchers.Main) { runCatching { store.readCatalog() } }
            val badEdit = async(Dispatchers.Main) { runCatching { store.clear() } }
            runCurrent()
            assertFalse(badRead.isCompleted)
            assertFalse(badEdit.isCompleted)
            assertEquals(2, worker.pending)
            worker.drain()
            runCurrent()
            assertTrue(badRead.await().isFailure)
            assertTrue(badEdit.await().isFailure)
            assertEquals(invalid, data.data.value)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun cancellationOfQueuedReadAndEditDoesNotPublishOrSwallowCancellation() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val worker = DelayedDispatcher()
            val initial = serialized(catalog(2))
            val data = MemoryPreferences(initial)
            val store = PreferencesCertificateReferenceStore(data, worker)
            val read = async(Dispatchers.Main) { store.readCatalog() }
            val edit = async(Dispatchers.Main) { store.clear() }
            runCurrent()
            assertEquals(2, worker.pending)
            read.cancel()
            edit.cancel()
            worker.drain()
            runCurrent()
            assertTrue(read.isCancelled && read.isCompleted)
            assertTrue(edit.isCancelled && edit.isCompleted)
            assertEquals(initial, data.data.value)
            assertEquals(0, data.edits)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun legacyMigrationDecodesItsCommittedResultOnWorkerAndPropagatesCancellation() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val worker = DelayedDispatcher()
            val data = MemoryPreferences(legacy("legacy"))
            val store = PreferencesCertificateReferenceStore(data, worker)
            val migrating = async(Dispatchers.Main) { store.readCatalog() }
            runCurrent()
            assertEquals(1, worker.pending)
            assertEquals(0, data.edits)
            worker.drain()
            runCurrent()
            assertEquals(1, data.edits)
            assertEquals(1, worker.pending)
            assertFalse(migrating.isCompleted)
            val committed = data.data.value
            migrating.cancel()
            worker.drain()
            runCurrent()
            assertTrue(migrating.isCancelled && migrating.isCompleted)
            assertEquals(committed, data.data.value)
            val reopened = PreferencesCertificateReferenceStore(data, StandardTestDispatcher(testScheduler))
            assertEquals(reference("legacy"), reopened.read())
            assertEquals(1L, reopened.readCatalog().active?.revision)
            assertEquals(1, data.edits)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun migrationRacingWithWriterUsesLatestAtomicSnapshotAndStableIdentity() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val data = MemoryPreferences(legacy("legacy")) {
                if (started.complete(Unit)) release.await()
            }
            val worker = DelayedDispatcher()
            val reader = PreferencesCertificateReferenceStore(data, worker)
            val writer = PreferencesCertificateReferenceStore(data, StandardTestDispatcher(testScheduler))
            val migrating = async(Dispatchers.Main) { reader.readCatalog() }
            runCurrent()
            assertTrue(started.isCompleted)
            assertEquals(0, worker.pending)
            val added = writer.add(reference("new"))
            val before = writer.readCatalog()
            val active = checkNotNull(before.active)
            assertTrue(writer.updateSelectedFile(active, reference("legacy").copy(displayName = "changed.p12")))
            val authoritative = writer.readCatalog()
            assertEquals(active.id, authoritative.activeId)
            assertEquals(active.revision + 1, authoritative.active?.revision)
            assertTrue(added in authoritative.entries)

            release.complete(Unit)
            runCurrent()
            assertEquals(1, worker.pending)
            worker.drain()
            runCurrent()
            assertFalse(migrating.isCompleted)
            worker.drain()
            runCurrent()
            assertEquals(authoritative, migrating.await())
            assertEquals(authoritative, writer.readCatalog())
            assertEquals(serialized(authoritative), data.data.value)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun seed2703CatalogAndConcurrentEditSequences() = runTest {
        val random = Random(2703)
        repeat(300) { index ->
            when (random.nextInt(6)) {
                0 -> concurrentAppend(index)
                1 -> invalidSnapshot(legacy("bad").toMutablePreferences().apply { set(CATALOG, "!$index") })
                2 -> concurrentMigration(index)
                3 -> concurrentInitialWrite(index)
                4 -> invalidSnapshot(preferencesOf(URI to "content://documents/incomplete-$index"))
                else -> concurrentCas(index)
            }
        }
    }

    private suspend fun TestScope.concurrentAppend(index: Int) {
        val initial = catalog(index)
        val data = MemoryPreferences(serialized(initial))
        val store = PreferencesCertificateReferenceStore(data, StandardTestDispatcher(testScheduler))
        val read = async { store.readCatalog() }
        val write = async { store.add(reference("added-$index")) }
        val added = write.await()
        val final = initial.copy(entries = initial.entries + added)
        assertTrue(read.await() in listOf(initial, final))
        assertEquals(final, store.readCatalog())
    }

    private suspend fun TestScope.invalidSnapshot(initial: Preferences) {
        val data = MemoryPreferences(initial)
        val store = PreferencesCertificateReferenceStore(data, StandardTestDispatcher(testScheduler))
        val read = async { runCatching { store.readCatalog() } }
        val edit = async { runCatching { store.clear() } }
        assertTrue(read.await().isFailure && edit.await().isFailure)
        assertEquals(initial, data.data.value)
        assertEquals(0, data.edits)
    }

    private suspend fun TestScope.concurrentMigration(index: Int) {
        val data = MemoryPreferences(legacy("legacy-$index"))
        val store = PreferencesCertificateReferenceStore(data, StandardTestDispatcher(testScheduler))
        val first = async { store.readCatalog() }
        val second = async { store.readCatalog() }
        val added = async { store.add(reference("new-$index")) }.await()
        val final = store.readCatalog()
        assertEquals(2, final.entries.size)
        assertTrue(added in final.entries)
        assertEquals(reference("legacy-$index"), final.active?.reference)
        for (snapshot in listOf(first.await(), second.await())) {
            assertEquals(final.active, snapshot.active)
            assertTrue(snapshot.entries.all { it in final.entries })
        }
        assertEquals(serialized(final), data.data.value)
    }

    private suspend fun TestScope.concurrentInitialWrite(index: Int) {
        val data = MemoryPreferences(emptyPreferences())
        val store = PreferencesCertificateReferenceStore(data, StandardTestDispatcher(testScheduler))
        val read = async { store.readCatalog() }
        val write = async { store.write(reference("initial-$index")) }
        write.await()
        val final = store.readCatalog()
        assertEquals(reference("initial-$index"), final.active?.reference)
        assertEquals(1L, final.active?.revision)
        assertTrue(read.await() in listOf(StoredCertificateCatalog(emptyList(), null), final))
    }

    private suspend fun TestScope.concurrentCas(index: Int) {
        val initial = catalog(index)
        val data = MemoryPreferences(serialized(initial))
        val store = PreferencesCertificateReferenceStore(data, StandardTestDispatcher(testScheduler))
        val expected = checkNotNull(initial.active)
        val reference = checkNotNull(expected.reference)
        val first = async { store.updateSelectedFile(expected, reference.copy(displayName = "first.p12")) }
        val second = async { store.updateSelectedFile(expected, reference.copy(displayName = "second.p12")) }
        assertEquals(1, listOf(first.await(), second.await()).count { it })
        val final = store.readCatalog()
        assertEquals(expected.id, final.activeId)
        assertEquals(expected.revision + 1, final.active?.revision)
        assertEquals(initial.tombstones, final.tombstones)
    }

    private class DelayedDispatcher : CoroutineDispatcher() {
        private val queue = ArrayDeque<Runnable>()
        val pending: Int get() = queue.size

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            queue.addLast(block)
        }

        fun drain() {
            while (queue.isNotEmpty()) queue.removeFirst().run()
        }
    }

    private class MemoryPreferences(
        initial: Preferences,
        private val beforeEdit: suspend () -> Unit = {},
    ) : DataStore<Preferences> {
        private val mutex = Mutex()
        override val data = MutableStateFlow(initial)
        var edits = 0
            private set

        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
            beforeEdit()
            return mutex.withLock {
                transform(data.value).also {
                    data.value = it
                    edits++
                }
            }
        }
    }

    private fun catalog(index: Int): StoredCertificateCatalog {
        val entry = StoredCertificateEntry(UUID(0, index.toLong() + 1).toString(), 1L, reference("saved-$index"))
        val tombstone = KeystoreSigningKeyImporter.ALIAS_PREFIX + "a".repeat(32)
        return StoredCertificateCatalog(listOf(entry), entry.id, setOf(tombstone))
    }

    private fun reference(name: String) = StoredCertificateReference(
        Uri.parse("content://documents/$name"), "$name.p12", "application/x-pkcs12", 123L, null,
    )

    private fun serialized(catalog: StoredCertificateCatalog) =
        preferencesOf(CATALOG to CertificateReferenceCatalogCodec.encode(catalog))

    private fun legacy(name: String) = preferencesOf(
        URI to "content://documents/$name",
        stringPreferencesKey("display_name") to "$name.p12",
        stringPreferencesKey("mime_type") to "application/x-pkcs12",
        longPreferencesKey("size") to 123L,
    )

    private companion object {
        val CATALOG = stringPreferencesKey("catalog")
        val URI = stringPreferencesKey("uri")
    }
}
