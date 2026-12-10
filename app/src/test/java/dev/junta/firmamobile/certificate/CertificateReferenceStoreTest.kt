package dev.junta.firmamobile.certificate

import android.net.Uri
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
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
class CertificateReferenceStoreTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun roundTripContainsOnlyUriAndSafeMetadata() = runTest {
        val dataStore = dataStore(temporaryFolder.newFile("certificate.preferences_pb"))
        val store = PreferencesCertificateReferenceStore(dataStore)
        val reference = StoredCertificateReference(
            uri = Uri.parse("content://documents/synthetic-certificate"),
            displayName = "synthetic.p12",
            mimeType = "application/x-pkcs12",
            size = 4096,
            summary = CertificateSummary(
                ownerName = "Persona Sintética",
                issuerName = "CA Sintética",
                validFrom = Instant.parse("2030-01-01T00:00:00Z"),
                validUntil = Instant.parse("2031-01-01T00:00:00Z"),
            ),
        )

        store.write(reference)

        assertEquals(reference, store.read())
        val raw = dataStore.data.first()
        assertEquals(
            setOf("catalog"),
            raw.asMap().keys.map { it.name }.toSet(),
        )
        val serializedValues = raw.asMap().values.joinToString("|")
        assertFalse(serializedValues.contains("PASSWORD_CANARY"))
        assertFalse(serializedValues.contains("PKCS12_BYTES_CANARY"))
    }

    @Test
    fun stripsBidiControlsFromLegacyPersistedDisplayName() = runTest {
        val dataStore = dataStore(temporaryFolder.newFile("legacy-bidi.preferences_pb"))
        val uri = Uri.parse("content://documents/legacy-bidi")
        dataStore.edit { preferences ->
            preferences[stringPreferencesKey("uri")] = uri.toString()
            preferences[stringPreferencesKey("display_name")] = "cert\u202Eevil\u2066.p12"
            preferences[stringPreferencesKey("mime_type")] = "application/x-pkcs12"
        }
        val store = PreferencesCertificateReferenceStore(dataStore)

        val restored = checkNotNull(store.read())

        assertEquals(uri, restored.uri)
        assertEquals("certevil.p12", restored.displayName)
        assertEquals("application/x-pkcs12", restored.mimeType)
    }

    @Test
    fun clearRemovesReference() = runTest {
        val dataStore = dataStore(temporaryFolder.newFile("clear.preferences_pb"))
        val store = PreferencesCertificateReferenceStore(dataStore)
        store.write(
            StoredCertificateReference(
                Uri.parse("content://documents/clear"),
                "clear.p12",
                "application/x-pkcs12",
                null,
                null,
            ),
        )

        store.clear()

        assertEquals(null, store.read())
        assertTrue(store.readCatalog().entries.isEmpty())
        assertEquals(setOf("catalog"), dataStore.data.first().asMap().keys.map { it.name }.toSet())
    }

    @Test
    fun rejectsForeignLegacyUriWithoutLosingIt() = runTest {
        val dataStore = dataStore(temporaryFolder.newFile("foreign.preferences_pb"))
        dataStore.edit {
            it[stringPreferencesKey("uri")] = "https://example.invalid/cert.p12"
            it[stringPreferencesKey("display_name")] = "cert.p12"
            it[stringPreferencesKey("mime_type")] = "application/x-pkcs12"
        }
        val failure = runCatching { PreferencesCertificateReferenceStore(dataStore).read() }.exceptionOrNull()
        assertTrue("Foreign URI must fail closed", failure is IllegalArgumentException)
        assertEquals("https://example.invalid/cert.p12", dataStore.data.first()[stringPreferencesKey("uri")])
    }

    @Test
    fun concurrentLegacyReadAndAppendKeepOneMigrationIdentityOnRealDataStore() = runTest {
        scope.cancel()
        scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        val dataStore = dataStore(temporaryFolder.newFile("legacy-race.preferences_pb"))
        dataStore.edit {
            it[stringPreferencesKey("uri")] = "content://documents/legacy-race"
            it[stringPreferencesKey("display_name")] = "legacy.p12"
            it[stringPreferencesKey("mime_type")] = "application/x-pkcs12"
        }
        val worker = StandardTestDispatcher(testScheduler)
        val reader = PreferencesCertificateReferenceStore(dataStore, worker)
        val writer = PreferencesCertificateReferenceStore(dataStore, worker)
        val migration = async { reader.readCatalog() }
        val append = async {
            writer.add(StoredCertificateReference(
                Uri.parse("content://documents/added"),
                "added.p12",
                "application/x-pkcs12",
                null,
                null,
            ))
        }
        val observed = migration.await()
        val added = append.await()
        val final = writer.readCatalog()
        assertEquals(2, final.entries.size)
        assertEquals(observed.active, final.active)
        assertEquals(1L, final.active?.revision)
        assertTrue(added in final.entries)
        assertTrue(observed.entries.all { it in final.entries })
        assertEquals(setOf("catalog"), dataStore.data.first().asMap().keys.map { it.name }.toSet())
    }

    @Test
    fun corruptedDataStoreRecoversToEmptyCatalogAndAllowsWrites() = runTest {
        val file = temporaryFolder.newFile("corrupt.preferences_pb")
        file.writeBytes(byteArrayOf(0xFF.toByte(), 0x00, 0xFE.toByte(), 0x7F))
        val dataStore = PreferenceDataStoreFactory.create(
            corruptionHandler = certificateReferenceCorruptionHandler(),
            scope = scope,
            produceFile = { file },
        )
        val store = PreferencesCertificateReferenceStore(dataStore)

        assertEquals(StoredCertificateCatalog(emptyList(), null), store.readCatalog())

        val reference = StoredCertificateReference(
            uri = Uri.parse("content://documents/recovered"),
            displayName = "recovered.p12",
            mimeType = "application/x-pkcs12",
            size = 1024,
            summary = null,
        )
        store.write(reference)
        assertEquals(reference, store.read())
    }

    private fun dataStore(file: File) = PreferenceDataStoreFactory.create(
        scope = scope,
        produceFile = { file },
    )
}
