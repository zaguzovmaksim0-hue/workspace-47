package dev.junta.firmamobile.certificate

import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.InputStream
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
class Wave24SavedCertificateSnapshotTest {
    private val data = MemoryPreferences()
    private val store = CountingStore(PreferencesCertificateReferenceStore(data))
    private val repository = CertificateRepository(
        object : CertificateDocumentAccess {
            override fun queryMetadata(uri: Uri): CertificateDocumentMetadata = error("Metadata only")
            override fun takePersistableReadPermission(uri: Uri) = error("Metadata only")
            override fun releasePersistableReadPermission(uri: Uri) = error("Metadata only")
            override fun open(uri: Uri): InputStream = error("Metadata only")
        },
        store,
        Pkcs12Loader(),
        Dispatchers.Unconfined,
    )

    @Test
    fun emptyFileAndKeySelectionsEachReadExactlyOnce() = runBlocking {
        assertSnapshot(StoredCertificateCatalog(emptyList(), null))
        val file = store.add(reference(1))
        val source = store.add(reference(2))
        val key = source.copy(revision = source.revision + 1, signingKey = keyReference(2))
        store.replace(source, key)
        assertTrue(store.selectEntry(file.id, file.revision))
        assertSnapshot(StoredCertificateCatalog(listOf(file, key), file.id))
        assertTrue(store.selectKeyEntry(key))
        assertSnapshot(StoredCertificateCatalog(listOf(file, key), key.id))
        store.remove(key)
        val pending = StoredCertificateCatalog(listOf(file), null, setOf(checkNotNull(key.signingKey).alias))
        assertSnapshot(pending)
        store.acknowledgeKeyDeletion(checkNotNull(key.signingKey).alias)
        assertSnapshot(pending.copy(tombstones = emptySet()))
    }

    @Test
    fun legacyMigrationKeepsStableEntryAndCostsOneCatalogueReadPerSnapshot() = runBlocking {
        val ref = reference(3)
        data.edit {
            it[stringPreferencesKey("uri")] = ref.uri.toString()
            it[stringPreferencesKey("display_name")] = ref.displayName
            it[stringPreferencesKey("mime_type")] = ref.mimeType
        }
        val first = snapshotOnce()
        assertEquals(ref, first.savedEntries.single().reference)
        assertNull(first.currentKeyEntry)
        assertFalse(first.hasPendingKeyDeletion)
        assertFalse(stringPreferencesKey("uri") in data.data.value)
        assertTrue(stringPreferencesKey("catalog") in data.data.value)
        assertEquals(first, snapshotOnce())
    }

    @Test
    fun defaultGatewayDelegatesToAllThreeLegacyMethods() = runBlocking {
        val key = StoredCertificateEntry("key", 1, null, keyReference(4))
        val calls = mutableListOf<String>()
        val legacy = object : CertificateKeystoreGateway {
            override suspend fun savedEntries(): List<StoredCertificateEntry> {
                calls += "entries"
                return listOf(key)
            }

            override suspend fun hasPendingKeyDeletion(): Boolean {
                calls += "pending"
                return true
            }

            override suspend fun currentKeyEntry(): StoredCertificateEntry {
                calls += "active"
                return key
            }
        }
        assertEquals(SavedCertificateCatalogSnapshot(listOf(key), true, key), legacy.savedCertificateSnapshot())
        assertEquals(listOf("entries", "pending", "active"), calls)
    }

    @Test
    fun seededCatalogueMutationsKeepEverySnapshotConsistent() = runBlocking {
        val random = Random(2403)
        repeat(80) { iteration ->
            val entries = List(random.nextInt(0, 9)) { index ->
                val id = iteration * 10 + index + 1
                val key = if (random.nextBoolean()) keyReference(id) else null
                val ref = if (key == null || random.nextBoolean()) reference(id) else null
                StoredCertificateEntry(UUID(0L, id.toLong()).toString(), random.nextLong(1, 20), ref, key)
            }
            val active = (entries + listOf(null)).random(random)
            val tombstones = if (random.nextBoolean()) setOf(keyReference(9999).alias) else emptySet()
            val catalog = StoredCertificateCatalog(entries, active?.id, tombstones)
            data.edit { it[stringPreferencesKey("catalog")] = CertificateReferenceCatalogCodec.encode(catalog) }
            assertSnapshot(catalog)
            if (active != null) {
                store.remove(active)
                val retired = listOfNotNull(active.signingKey?.alias)
                assertSnapshot(catalog.copy(entries = entries - active, activeId = null,
                    tombstones = tombstones + retired))
            }
        }
    }

    private suspend fun assertSnapshot(catalog: StoredCertificateCatalog) {
        assertEquals(
            SavedCertificateCatalogSnapshot(
                catalog.entries, catalog.tombstones.isNotEmpty(), catalog.active?.takeIf { it.signingKey != null },
            ),
            snapshotOnce(),
        )
    }

    private suspend fun snapshotOnce(): SavedCertificateCatalogSnapshot {
        val before = store.reads
        val result = repository.savedCertificateSnapshot()
        assertEquals(before + 1, store.reads)
        return result
    }

    private fun reference(id: Int) = StoredCertificateReference(
        Uri.parse("content://documents/$id"), "$id.p12", CertificateRepository.MIME_X_PKCS12, null, null,
    )

    private fun keyReference(id: Int) = StoredSigningKeyReference(
        1, KeystoreSigningKeyImporter.ALIAS_PREFIX + id.toString(16).padStart(32, '0'),
        StoredKeystoreLevel.TEE, "a".repeat(64), "$id.p12",
    )

    private class CountingStore(
        private val delegate: CertificateReferenceCatalogStore,
    ) : CertificateReferenceCatalogStore by delegate {
        var reads = 0
        override suspend fun readCatalog(): StoredCertificateCatalog {
            reads++
            return delegate.readCatalog()
        }
    }

    private class MemoryPreferences : DataStore<Preferences> {
        override val data = MutableStateFlow(emptyPreferences())
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
            val updated = transform(data.value)
            data.value = updated
            return updated
        }
    }
}
