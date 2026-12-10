package dev.junta.firmamobile.certificate

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

data class StoredCertificateReference(
    val uri: Uri,
    val displayName: String,
    val mimeType: String,
    val size: Long?,
    val summary: CertificateSummary?,
    /** Lowercase hex SHA-256 of the chosen entry's certificate when the file holds several keys. */
    val selectedCertificateSha256: String? = null,
)

interface CertificateReferenceStore {
    suspend fun read(): StoredCertificateReference?

    suspend fun write(reference: StoredCertificateReference)

    suspend fun clear()

    /** Single-entry compatibility facade. Persistent stores compare owner and revision inside one edit. */
    suspend fun updateSelectedFile(expected: StoredCertificateEntry, update: StoredCertificateReference?): Boolean {
        require(update == null || update.uri == expected.reference?.uri)
        if (expected.signingKey != null || expected != selectedFileEntry()) return false
        if (update == null) clear() else write(update)
        return true
    }

    /** Whether a saved reference still needs [uri]'s read grant; a single-reference store needs only its own. */
    suspend fun references(uri: Uri): Boolean = read()?.uri == uri
}

/** A file selection includes its catalogue identity, not just its potentially reusable SAF URI. */
internal suspend fun CertificateReferenceStore.selectedFileEntry(): StoredCertificateEntry? =
    if (this is CertificateReferenceCatalogStore) {
        readCatalog().active?.takeIf { it.reference != null && it.signingKey == null }
    } else {
        read()?.let { StoredCertificateEntry("single-reference", 0L, it) }
    }

internal fun certificateReferenceCorruptionHandler(): ReplaceFileCorruptionHandler<Preferences> =
    ReplaceFileCorruptionHandler { emptyPreferences() }

val Context.certificateReferenceDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "certificate_reference",
    corruptionHandler = certificateReferenceCorruptionHandler(),
)

class PreferencesCertificateReferenceStore(
    private val dataStore: DataStore<Preferences>,
    private val workerDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : CertificateReferenceCatalogStore {
    override suspend fun readCatalog(): StoredCertificateCatalog {
        val preferences = dataStore.data.first()
        if (Keys.CATALOG in preferences || Keys.LEGACY.none { it in preferences }) {
            return withContext(workerDispatcher) { readSnapshot(preferences) }
        }
        // A writer may have migrated the legacy data since first(). Reuse only the exact decoded
        // bytes of this transaction's returned snapshot, never a catalog from an earlier read.
        var decoded: Pair<String, StoredCertificateCatalog>? = null
        val migrated = dataStore.editOnWorker(workerDispatcher) { current ->
            val raw = current[Keys.CATALOG]
            val catalog = readSnapshot(current)
            persist(current, catalog)
            decoded = raw?.let { it to catalog }
        }
        return withContext(workerDispatcher) {
            val raw = checkNotNull(migrated[Keys.CATALOG])
            decoded?.takeIf { it.first == raw }?.second ?: CertificateReferenceCatalogCodec.decode(raw)
        }
    }

    override suspend fun add(reference: StoredCertificateReference): StoredCertificateEntry {
        val entry = CertificateReferenceCatalogCodec.entry(reference)
        dataStore.editOnWorker(workerDispatcher) { preferences ->
            val catalog = readSnapshot(preferences)
            if (catalog.entries.any { it.reference?.uri == reference.uri }) {
                throw CertificateCatalogException(CertificateSelectionErrorCode.ALREADY_SAVED)
            }
            if (catalog.entries.size >= CertificateReferenceCatalogCodec.MAX_ENTRIES) {
                throw CertificateCatalogException(CertificateSelectionErrorCode.CATALOG_FULL)
            }
            persist(preferences, catalog.copy(entries = catalog.entries + entry))
        }
        return entry
    }

    override suspend fun selectEntry(id: String, revision: Long): Boolean {
        var selected = false
        dataStore.editOnWorker(workerDispatcher) { preferences ->
            val catalog = readSnapshot(preferences)
            selected = catalog.entries.any { it.id == id && it.revision == revision && it.reference != null }
            if (selected) persist(preferences, catalog.copy(activeId = id))
        }
        return selected
    }

    override suspend fun selectKeyEntry(expected: StoredCertificateEntry): Boolean {
        var selected = false
        dataStore.editOnWorker(workerDispatcher) { preferences ->
            val catalog = readSnapshot(preferences)
            selected = expected.signingKey != null && catalog.entries.singleOrNull { it.id == expected.id } == expected
            if (selected) persist(preferences, catalog.copy(activeId = expected.id))
        }
        return selected
    }

    override suspend fun write(reference: StoredCertificateReference) {
        dataStore.editOnWorker(workerDispatcher) { preferences ->
            val catalog = readSnapshot(preferences)
            persist(preferences, catalog.withFile(reference))
        }
    }

    override suspend fun updateSelectedFile(
        expected: StoredCertificateEntry,
        update: StoredCertificateReference?,
    ): Boolean {
        require(update == null || update.uri == expected.reference?.uri)
        var changed = false
        dataStore.editOnWorker(workerDispatcher) { preferences ->
            val catalog = readSnapshot(preferences)
            if (expected.reference != null && expected.signingKey == null && catalog.active == expected) {
                val next = if (update == null) catalog.withoutActive() else catalog.withFile(update)
                persist(preferences, next)
                changed = true
            }
        }
        return changed
    }

    override suspend fun clear() {
        dataStore.editOnWorker(workerDispatcher) { preferences ->
            persist(preferences, readSnapshot(preferences).withoutActive())
        }
    }

    override suspend fun replace(expected: StoredCertificateEntry, replacement: StoredCertificateEntry) {
        require(replacement.id == expected.id && replacement.revision == Math.addExact(expected.revision, 1))
        dataStore.editOnWorker(workerDispatcher) { preferences ->
            val catalog = readSnapshot(preferences)
            check(catalog.entries.singleOrNull { it.id == expected.id } == expected) { "Stale certificate entry" }
            val retired = listOfNotNull(expected.signingKey?.alias).filterNot { it == replacement.signingKey?.alias }
            persist(preferences, catalog.copy(
                entries = catalog.entries.map { if (it.id == expected.id) replacement else it },
                tombstones = catalog.tombstones + retired,
            ))
        }
    }

    override suspend fun remove(expected: StoredCertificateEntry, onlyIfInactive: Boolean) {
        dataStore.editOnWorker(workerDispatcher) { preferences ->
            val catalog = readSnapshot(preferences)
            check(catalog.entries.singleOrNull { it.id == expected.id } == expected) { "Stale certificate entry" }
            check(!onlyIfInactive || catalog.activeId != expected.id) { "Active certificate entry" }
            persist(preferences, catalog.copy(
                entries = catalog.entries.filterNot { it.id == expected.id },
                activeId = catalog.activeId.takeUnless { it == expected.id },
                tombstones = catalog.tombstones + listOfNotNull(expected.signingKey?.alias),
            ))
        }
    }

    override suspend fun acknowledgeKeyDeletion(alias: String) {
        dataStore.editOnWorker(workerDispatcher) { preferences ->
            val catalog = readSnapshot(preferences)
            persist(preferences, catalog.copy(tombstones = catalog.tombstones - alias))
        }
    }

    private companion object {
        fun readSnapshot(preferences: Preferences): StoredCertificateCatalog {
            return when {
                Keys.CATALOG in preferences -> {
                    CertificateReferenceCatalogCodec.decode(checkNotNull(preferences[Keys.CATALOG]))
                }
                Keys.LEGACY.none { it in preferences } -> StoredCertificateCatalog(emptyList(), null)
                else -> {
                    val reference = StoredCertificateReference(
                        uri = requireNotNull(preferences[Keys.URI]).toUri(),
                        displayName = CertificateDisplayNamePolicy.sanitize(
                            requireNotNull(preferences[Keys.DISPLAY_NAME]),
                        ),
                        mimeType = requireNotNull(preferences[Keys.MIME_TYPE]),
                        size = preferences[Keys.SIZE],
                        summary = Keys.readSummary(preferences),
                    )
                    CertificateReferenceCatalogCodec.validateReference(reference)
                    val entry = CertificateReferenceCatalogCodec.entry(reference)
                    StoredCertificateCatalog(listOf(entry), entry.id)
                }
            }
        }

        fun persist(preferences: MutablePreferences, catalog: StoredCertificateCatalog) {
            preferences[Keys.CATALOG] = CertificateReferenceCatalogCodec.encode(catalog)
            Keys.LEGACY.forEach { preferences.remove(it) }
        }
    }

    private object Keys {
        val CATALOG = stringPreferencesKey("catalog")
        val URI = stringPreferencesKey("uri")
        val DISPLAY_NAME = stringPreferencesKey("display_name")
        val MIME_TYPE = stringPreferencesKey("mime_type")
        val SIZE = longPreferencesKey("size")
        val OWNER = stringPreferencesKey("summary_owner")
        val ISSUER = stringPreferencesKey("summary_issuer")
        val VALID_FROM = longPreferencesKey("summary_valid_from")
        val VALID_UNTIL = longPreferencesKey("summary_valid_until")
        val SUMMARY = listOf(OWNER, ISSUER, VALID_FROM, VALID_UNTIL)
        val LEGACY = listOf(URI, DISPLAY_NAME, MIME_TYPE, SIZE) + SUMMARY

        fun readSummary(preferences: Preferences): CertificateSummary? {
            val owner = preferences[OWNER]
            val issuer = preferences[ISSUER]
            val validFrom = preferences[VALID_FROM]
            val validUntil = preferences[VALID_UNTIL]
            if (SUMMARY.none { it in preferences }) return null
            return CertificateSummary(
                ownerName = requireNotNull(owner),
                issuerName = requireNotNull(issuer),
                validFrom = Instant.ofEpochMilli(requireNotNull(validFrom)),
                validUntil = Instant.ofEpochMilli(requireNotNull(validUntil)),
            )
        }
    }
}

// DataStore executes its transform in the caller's context. Keep the entire read/modify/write
// transformation inside edit while moving codec work away from the caller's Main dispatcher.
private suspend fun DataStore<Preferences>.editOnWorker(
    workerDispatcher: CoroutineDispatcher,
    transform: (MutablePreferences) -> Unit,
): Preferences = edit { preferences -> withContext(workerDispatcher) { transform(preferences) } }

private fun StoredCertificateCatalog.withFile(reference: StoredCertificateReference): StoredCertificateCatalog {
    val previous = active
    if (entries.any { it.id != previous?.id && it.reference?.uri == reference.uri }) {
        throw CertificateCatalogException(CertificateSelectionErrorCode.ALREADY_SAVED)
    }
    if (previous == null && entries.size >= CertificateReferenceCatalogCodec.MAX_ENTRIES) {
        throw CertificateCatalogException(CertificateSelectionErrorCode.CATALOG_FULL)
    }
    val entry = if (previous != null) {
        val changed = previous.reference?.copy(summary = null) != reference.copy(summary = null)
        previous.copy(
            reference = reference,
            signingKey = previous.signingKey.takeUnless { changed },
            revision = if (changed) Math.addExact(previous.revision, 1) else previous.revision,
        )
    } else {
        CertificateReferenceCatalogCodec.entry(reference)
    }
    return copy(
        entries = if (previous == null) entries + entry else entries.map {
            if (it.id == previous.id) entry else it
        },
        activeId = entry.id,
        tombstones = tombstones + listOfNotNull(previous?.signingKey?.alias)
            .filterNot { it == entry.signingKey?.alias },
    )
}

private fun StoredCertificateCatalog.withoutActive() = copy(
    entries = entries.filterNot { it.id == activeId },
    activeId = null,
    tombstones = tombstones + listOfNotNull(active?.signingKey?.alias),
)
