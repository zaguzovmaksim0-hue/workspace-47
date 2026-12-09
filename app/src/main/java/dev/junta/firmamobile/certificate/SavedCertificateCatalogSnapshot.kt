package dev.junta.firmamobile.certificate

/** One catalogue revision containing references and key metadata, never private keys or passwords. */
data class SavedCertificateCatalogSnapshot(
    val savedEntries: List<StoredCertificateEntry>,
    val hasPendingKeyDeletion: Boolean,
    val currentKeyEntry: StoredCertificateEntry?,
)
