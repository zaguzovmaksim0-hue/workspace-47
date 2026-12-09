package dev.junta.firmamobile.certificate

import android.net.Uri
import java.text.Normalizer
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock

/** File entries of the catalogue, beside [CertificateRepository] and [KeystoreSigningKeyCatalog]. Selecting an
 * entry stays behind the view model's revocation gate, key-backed entries belong to the keystore catalogue and
 * the active entry leaves only through forget(). Not wired to the UI yet. */
internal class CertificateFileCatalog(
    private val documentAccess: CertificateDocumentAccess,
    private val store: CertificateReferenceCatalogStore,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    /** Saves [uri] as an inactive entry: nothing is selected, unlocked or scheduled. */
    suspend fun add(uri: Uri): CertificateSelectionResult = withContext(ioDispatcher) {
        if (!isCertificateProviderDocument(uri)) {
            return@withContext CertificateSelectionResult.Failure(CertificateSelectionErrorCode.INVALID_URI)
        }
        val inspection = CatalogMetadataCapture(documentAccess)
        val inspected = inspection.inspectCertificate(uri)
        if (inspected !is CertificateSelectionResult.Success) return@withContext inspected
        if (inspected.reference.size == 0L) {
            return@withContext CertificateSelectionResult.Failure(CertificateSelectionErrorCode.DOCUMENT_UNAVAILABLE)
        }
        certificateGrantOwnership.withLock {
            var saved = inspected.reference
            val failure = documentAccess.grantAndPersist(uri, store) {
                val occupied = store.readCatalog().entries.flatMap {
                    listOfNotNull(it.reference?.displayName, it.signingKey?.displayName)
                }
                saved = saved.copy(displayName = catalogFileLabel(inspection.providerName, occupied))
                store.add(saved)
            }
            failure?.let(CertificateSelectionResult::Failure) ?: CertificateSelectionResult.Success(saved)
        }
    }

    /** Removes an inactive file entry, then releases its grant unless another entry still needs it. */
    suspend fun remove(expected: StoredCertificateEntry) {
        check(expected.signingKey == null) { "Key-backed entries belong to the keystore catalogue" }
        // The grant is released only after the removal is durable.
        withContext(ioDispatcher + NonCancellable) {
            certificateGrantOwnership.withLock {
                try {
                    store.remove(expected, onlyIfInactive = true)
                } finally {
                    expected.reference?.let { documentAccess.releaseUnlessReferenced(it.uri, store) }
                }
            }
        }
    }
}

// Retain the provider suffix before the shared legacy inspector caps the display name. Inspect
// unmodified metadata exactly once so MIME/extension admission still sees the provider's real name.
private class CatalogMetadataCapture(
    private val source: CertificateDocumentAccess,
) : CertificateDocumentAccess by source {
    var providerName: String? = null
        private set

    override fun queryMetadata(uri: Uri): CertificateDocumentMetadata =
        source.queryMetadata(uri).also { providerName = it.displayName }
}

/** Catalog labels are local only: never rename a provider document or change its URI or grant. */
internal fun catalogFileLabel(providerName: String?, occupied: List<String>): String {
    val input = providerName.orEmpty().trim()
    val extension = if (input.endsWith(".p12", true) || input.endsWith(".pfx", true)) {
        input.takeLast(PKCS12_EXTENSION_LENGTH)
    } else ""
    val stem = CertificateDisplayNamePolicy.visibleLabel(input.removeSuffix(extension)).trim()
    val used = occupied.mapTo(mutableSetOf()) { labelKey(CertificateDisplayNamePolicy.visibleLabel(it)) }
    val first = boundedLabel(stem, "", extension)
    if (labelKey(first) !in used) return first
    val root = stem.replace(NUMBERED_COPY, "").ifBlank { stem }
    // With N used names, one of the N+1 distinct numbered candidates must be free.
    return (2..used.size + 2).firstNotNullOf { index ->
        boundedLabel(root, " ($index)", extension).takeIf { labelKey(it) !in used }
    }
}

private fun boundedLabel(stem: String, suffix: String, extension: String): String {
    val clipped = stem.take(MAX_CATALOG_LABEL - suffix.length - extension.length)
        .dropLastWhile(Char::isHighSurrogate).trimEnd()
    return clipped + suffix + extension
}

private fun labelKey(label: String): String =
    Normalizer.normalize(label.trim(), Normalizer.Form.NFC).lowercase(Locale.ROOT)

private val NUMBERED_COPY = Regex(""" \([0-9]+\)$""")
private const val PKCS12_EXTENSION_LENGTH = 4
private const val MAX_CATALOG_LABEL = 256
