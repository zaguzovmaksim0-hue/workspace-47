package dev.junta.firmamobile.certificate

import android.net.Uri
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class CertificateSelectionErrorCode {
    INVALID_URI,
    DOCUMENT_UNAVAILABLE,
    UNSUPPORTED_FILE,
    FILE_TOO_LARGE,
    PERMISSION_DENIED,
    CATALOG_FULL,
    ALREADY_SAVED,
    STORAGE_FAILURE,
}

sealed interface CertificateSelectionResult {
    data class Success(val reference: StoredCertificateReference) : CertificateSelectionResult

    data class Failure(val code: CertificateSelectionErrorCode) : CertificateSelectionResult
}

interface CertificateGateway : CertificateEntryChooser, CertificateKeystoreGateway {
    suspend fun currentReference(): StoredCertificateReference?

    suspend fun select(uri: Uri): CertificateSelectionResult

    suspend fun unlock(password: CharArray): CertificateLoadResult

    suspend fun forget()

    /** Saves [uri] beside the selection without selecting, unlocking or scheduling it. */
    suspend fun saveInactive(uri: Uri): CertificateSelectionResult =
        CertificateSelectionResult.Failure(CertificateSelectionErrorCode.STORAGE_FAILURE)

    /** Removes an inactive file entry and its grant; the active entry leaves only through [forget]. */
    suspend fun removeInactive(entry: StoredCertificateEntry): Unit = error("No certificate catalogue")

    /** Makes an unchanged file [entry] active. Callers revoke the saved unlock first, as for [select]. */
    suspend fun activate(entry: StoredCertificateEntry): CertificateSelectionResult =
        CertificateSelectionResult.Failure(CertificateSelectionErrorCode.STORAGE_FAILURE)
}

// All file-grant ownership transitions share this process-wide lock, including inactive entries.
internal val certificateGrantOwnership = Mutex()

class CertificateRepository(
    private val documentAccess: CertificateDocumentAccess,
    private val referenceStore: CertificateReferenceStore,
    private val loader: Pkcs12Loader,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val keyCatalog: CertificateKeystoreCatalog? = null,
) : CertificateGateway,
    CertificateKeystoreGateway by RepositoryKeystoreCertificates(
        referenceStore as? CertificateReferenceCatalogStore, keyCatalog, ioDispatcher,
    ),
    CertificateEntryChooser by FileCertificateEntryChooser(documentAccess, referenceStore, loader, ioDispatcher) {
    private val catalogStore = referenceStore as? CertificateReferenceCatalogStore
    private val fileCatalog = catalogStore?.let { CertificateFileCatalog(documentAccess, it, ioDispatcher) }

    override suspend fun currentReference(): StoredCertificateReference? = withContext(ioDispatcher) {
        try {
            keyCatalog?.finishPendingDeletions()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (expected: Exception) {
            // The durable tombstone is shown as pending; unrelated certificates remain usable.
        }
        referenceStore.read()
    }

    override suspend fun select(uri: Uri): CertificateSelectionResult = withContext(ioDispatcher) {
        certificateGrantOwnership.withLock { selectOnIo(uri) }
    }

    override suspend fun unlock(password: CharArray): CertificateLoadResult =
        referenceStore.unlockSaved(ioDispatcher, documentAccess, loader, password) { it }


    override suspend fun forget(): Unit = withContext(ioDispatcher) {
        certificateGrantOwnership.withLock {
            val entry = if (catalogStore != null) {
                catalogStore.readCatalog().active
            } else referenceStore.selectedFileEntry()
            if (entry == null) return@withLock
            check(entry.signingKey == null) { "Confirm the specific key entry before deletion" }
            // Never delete an entry that ceased to be active while waiting for the storage transaction.
            try {
                check(referenceStore.updateSelectedFile(entry, null)) { "Stale certificate selection" }
            } finally {
                documentAccess.reconcileFormerGrant(entry.reference?.uri, referenceStore)
            }
        }
    }

    override suspend fun savedCertificateSnapshot(): SavedCertificateCatalogSnapshot = withContext(ioDispatcher) {
        val catalog = catalogStore?.readCatalog()
        SavedCertificateCatalogSnapshot(
            catalog?.entries.orEmpty(),
            catalog?.tombstones?.isNotEmpty() == true,
            catalog?.active?.takeIf { it.signingKey != null },
        )
    }

    override suspend fun saveInactive(uri: Uri): CertificateSelectionResult =
        fileCatalog?.add(uri) ?: super.saveInactive(uri)

    override suspend fun removeInactive(entry: StoredCertificateEntry) {
        if (entry.signingKey == null) {
            checkNotNull(fileCatalog) { "No certificate catalogue" }.remove(entry)
        } else withContext(ioDispatcher) {
            checkNotNull(keyCatalog) { "No keystore catalogue" }.remove(entry, onlyIfInactive = true)
        }
    }

    override suspend fun activate(entry: StoredCertificateEntry): CertificateSelectionResult =
        withContext(ioDispatcher) { certificateGrantOwnership.withLock { activateFileEntry(catalogStore, entry) } }

    private suspend fun selectOnIo(uri: Uri): CertificateSelectionResult {
        val inspected = documentAccess.inspectCertificate(uri)
        if (inspected !is CertificateSelectionResult.Success) return inspected
        val previous = try {
            if (currentKeyEntry() != null) return selectBesideKey(inspected.reference)
            referenceStore.read()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            return CertificateSelectionResult.Failure(CertificateSelectionErrorCode.STORAGE_FAILURE)
        }
        return try {
            val error = documentAccess.grantAndPersist(uri, referenceStore) {
                referenceStore.write(inspected.reference)
            }
            error?.let(CertificateSelectionResult::Failure) ?: inspected
        } finally {
            documentAccess.reconcileFormerGrant(previous?.uri?.takeUnless { it == uri }, referenceStore)
        }
    }

    private suspend fun selectBesideKey(reference: StoredCertificateReference): CertificateSelectionResult {
        val store = checkNotNull(catalogStore)
        var added: StoredCertificateEntry? = null
        val failure = documentAccess.grantAndPersist(reference.uri, referenceStore) {
            added = store.add(reference)
        }
        return if (failure == null) {
            activateFileEntry(store, checkNotNull(added))
        } else CertificateSelectionResult.Failure(failure)
    }

    companion object {
        const val DEFAULT_DISPLAY_NAME = CertificateDisplayNamePolicy.DEFAULT_DISPLAY_NAME
        const val MIME_X_PKCS12 = "application/x-pkcs12"
        const val MIME_PKCS12 = "application/pkcs12"
        const val MIME_OCTET_STREAM = "application/octet-stream"
    }
}

// Caller holds certificateGrantOwnership; never reacquire it from selectBesideKey.
private suspend fun activateFileEntry(
    store: CertificateReferenceCatalogStore?,
    entry: StoredCertificateEntry,
): CertificateSelectionResult {
    val reference = entry.reference
    val selected = reference != null && entry.signingKey == null &&
        store?.selectEntry(entry.id, entry.revision) == true
    return if (selected) CertificateSelectionResult.Success(checkNotNull(reference))
    else CertificateSelectionResult.Failure(CertificateSelectionErrorCode.STORAGE_FAILURE)
}

/** SAF checks shared by selection and the catalogue; a successful result holds no grant yet. */
internal fun CertificateDocumentAccess.inspectCertificate(uri: Uri): CertificateSelectionResult {
    val metadata = try {
        if (isValidContentUri(uri)) queryMetadata(uri) else null
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        return CertificateSelectionResult.Failure(CertificateSelectionErrorCode.DOCUMENT_UNAVAILABLE)
    }
    val normalizedMime = metadata?.mimeType
        ?.substringBefore(';')
        ?.trim()
        ?.lowercase(Locale.ROOT)
    val rawDisplayName = metadata?.displayName?.trim()
    val supported = when (normalizedMime) {
        CertificateRepository.MIME_PKCS12, CertificateRepository.MIME_X_PKCS12 -> true
        CertificateRepository.MIME_OCTET_STREAM -> rawDisplayName?.let(::hasPkcs12Extension) == true
        else -> false
    }
    val failure = when {
        metadata == null -> CertificateSelectionErrorCode.INVALID_URI
        !supported -> CertificateSelectionErrorCode.UNSUPPORTED_FILE
        metadata.size != null && metadata.size > Pkcs12Loader.MAX_INPUT_BYTES ->
            CertificateSelectionErrorCode.FILE_TOO_LARGE
        else -> null
    }
    return failure?.let(CertificateSelectionResult::Failure) ?: CertificateSelectionResult.Success(
        StoredCertificateReference(
            uri = uri,
            displayName = CertificateDisplayNamePolicy.selectedFileLabel(rawDisplayName),
            mimeType = checkNotNull(normalizedMime),
            size = metadata.size?.takeIf { it >= 0 },
            summary = null,
        ),
    )
}

/** Loads [reference]'s file. A bound reference reopens exactly its chosen entry; a file without it fails
 * instead of falling back to another key. */
internal suspend fun CertificateDocumentAccess.loadReferenced(
    loader: Pkcs12Loader,
    reference: StoredCertificateReference,
    password: CharArray,
): CertificateLoadResult {
    val bound = reference.selectedCertificateSha256
        ?: return open(reference.uri).use { loader.load(it, reference.size, password) }
    return when (val inspected = open(reference.uri).use { loader.inspect(it, reference.size, password) }) {
        is Pkcs12InspectionResult.Failure -> CertificateLoadResult.Failure(inspected.code)
        // A null candidate consumes the selection and fails closed inside loadSelected.
        is Pkcs12InspectionResult.Success -> inspected.selection.use { selection ->
            val candidate = selection.candidates.singleOrNull { it.certificateSha256 == bound }
            open(reference.uri).use { loader.loadSelected(it, reference.size, password, selection, candidate) }
        }
    }
}

/** Takes [uri]'s read grant, then runs [persist]. A failed or cancelled [persist] releases the grant unless a
 * reference saved in [owners] still needs it. Returns the failure, or null once persisted. */
internal suspend fun CertificateDocumentAccess.grantAndPersist(
    uri: Uri,
    owners: CertificateReferenceStore,
    persist: suspend () -> Unit,
): CertificateSelectionErrorCode? {
    try {
        takePersistableReadPermission(uri)
    } catch (cancellation: CancellationException) {
        withContext(NonCancellable) { releaseUnlessReferenced(uri, owners) }
        throw cancellation
    } catch (_: Exception) {
        return CertificateSelectionErrorCode.PERMISSION_DENIED
    }
    return try {
        persist()
        null
    } catch (cancellation: CancellationException) {
        withContext(NonCancellable) { releaseUnlessReferenced(uri, owners) }
        throw cancellation
    } catch (failure: CertificateCatalogException) {
        withContext(NonCancellable) { releaseUnlessReferenced(uri, owners) }
        failure.code
    } catch (_: Exception) {
        withContext(NonCancellable) { releaseUnlessReferenced(uri, owners) }
        CertificateSelectionErrorCode.STORAGE_FAILURE
    }
}

// DataStore may commit even when cancellation prevents delivery of its result.
private suspend fun CertificateDocumentAccess.reconcileFormerGrant(uri: Uri?, owners: CertificateReferenceStore) {
    if (uri != null) withContext(NonCancellable) { releaseUnlessReferenced(uri, owners) }
}

// Another saved entry, or a write that committed before cancellation, may still need this grant.
internal suspend fun CertificateDocumentAccess.releaseUnlessReferenced(uri: Uri, owners: CertificateReferenceStore) {
    val referenced = try {
        owners.references(uri)
    } catch (_: Exception) {
        true // Unknown ownership keeps the grant; a stale grant is non-secret state.
    }
    if (!referenced) releaseQuietly(uri)
}

internal fun CertificateDocumentAccess.releaseQuietly(uri: Uri) {
    try {
        releasePersistableReadPermission(uri)
    } catch (_: Exception) {
        // Best effort; persisted app state never points at this URI after rollback/replace.
    }
}

internal fun isValidContentUri(uri: Uri): Boolean =
    uri.scheme.equals("content", ignoreCase = true) &&
        !uri.authority.isNullOrBlank() &&
        uri.fragment == null &&
        uri.toString().length <= MAX_URI_LENGTH

private fun hasPkcs12Extension(displayName: String): Boolean {
    val normalized = displayName.lowercase(Locale.ROOT)
    return normalized.endsWith(".p12") || normalized.endsWith(".pfx")
}

private const val MAX_URI_LENGTH = 4096
