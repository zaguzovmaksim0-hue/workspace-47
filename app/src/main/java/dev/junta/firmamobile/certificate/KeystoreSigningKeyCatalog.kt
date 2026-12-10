package dev.junta.firmamobile.certificate

import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.ProviderException
import java.security.cert.X509Certificate
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Only confirmed placements are published; UNKNOWN_SECURE cannot be labelled TEE or StrongBox. */
enum class StoredKeystoreLevel { STRONGBOX, TEE }

data class StoredSigningKeyReference(
    val version: Int,
    val alias: String,
    val level: StoredKeystoreLevel,
    val certificateSha256: String,
    val displayName: String,
) {
    internal fun validate() {
        require(version == 1 && isOwnedAlias(alias))
        require(certificateSha256.matches(Regex("[0-9a-f]{64}")))
        require(displayName.isNotEmpty() && displayName == CertificateDisplayNamePolicy.sanitize(displayName))
    }

    internal val placement: KeystorePlacement
        get() = if (level == StoredKeystoreLevel.STRONGBOX) KeystorePlacement.STRONGBOX else KeystorePlacement.DEFAULT

    companion object {
        internal fun isOwnedAlias(alias: String): Boolean =
            alias.startsWith(KeystoreSigningKeyImporter.ALIAS_PREFIX) &&
                alias.removePrefix(KeystoreSigningKeyImporter.ALIAS_PREFIX).matches(Regex("[0-9a-f]{32}"))
    }
}

/** Import and unlock remain gated; the repository exposes catalogue management only. */
internal class KeystoreSigningKeyCatalog(
    private val store: CertificateReferenceCatalogStore,
    private val backend: SigningKeyStoreBackend,
    private val documentAccess: CertificateDocumentAccess,
    private val loader: Pkcs12Loader = Pkcs12Loader(),
    private val enabled: Boolean = false,
) : CertificateKeystoreCatalog {
    suspend fun migrate(
        expected: StoredCertificateEntry,
        password: CharArray,
        acknowledgeKeyLoss: Boolean,
        allowTrustedEnvironment: Boolean,
    ): SigningKeyImportResult {
        try {
            return mutex.withLock {
                check(enabled && acknowledgeKeyLoss && expected.signingKey == null)
                check(store.readCatalog().entries.singleOrNull { it.id == expected.id } == expected) {
                    "Stale certificate entry"
                }
                val source = checkNotNull(expected.reference)
                val loaded = documentAccess.loadReferenced(loader, source, password)
                check(loaded is CertificateLoadResult.Success) { "Source certificate unlock failed" }
                importAndPublish(expected, loaded.identity, allowTrustedEnvironment)
            }
        } finally {
            password.fill('\u0000')
        }
    }

    private suspend fun importAndPublish(
        expected: StoredCertificateEntry,
        identity: UnlockedIdentity,
        allowTrustedEnvironment: Boolean,
    ): SigningKeyImportResult {
        // Cancellation cannot split a successful DataStore commit from alias ownership.
        return withContext(NonCancellable) {
            val result = KeystoreSigningKeyImporter(backend).importIdentity(identity, allowTrustedEnvironment)
            if (result !is SigningKeyImportResult.Imported) return@withContext result
            runCatching {
                val level = when (result.securityLevel) {
                    KeystoreSecurityLevel.STRONGBOX -> StoredKeystoreLevel.STRONGBOX
                    KeystoreSecurityLevel.TRUSTED_ENVIRONMENT -> StoredKeystoreLevel.TEE
                    else -> {
                        backend.delete(result.alias)
                        return@withContext SigningKeyImportResult.Failed(SigningKeyImportFailure.NOT_HARDWARE_BACKED)
                    }
                }
                val key = StoredSigningKeyReference(
                    1, result.alias, level, fingerprint(identity.certificate),
                    checkNotNull(expected.reference).displayName,
                )
                store.replace(expected, expected.copy(
                    revision = Math.addExact(expected.revision, 1), signingKey = key,
                ))
            }.onFailure {
                // If persistence outcome is unreadable, leave the alias for a later safe sweep.
                val published = runCatching {
                    store.readCatalog().entries.any { it.signingKey?.alias == result.alias }
                }.getOrDefault(true)
                if (!published) backend.delete(result.alias)
            }.getOrThrow()
            result
        }
    }

    /** A separate, optional commit: forget the app's reference, never delete the user's backup file. */
    suspend fun forgetSource(expected: StoredCertificateEntry) = mutex.withLock {
        check(enabled && expected.signingKey != null && expected.reference != null)
        withContext(NonCancellable) {
            try {
                store.replace(expected, expected.copy(revision = Math.addExact(expected.revision, 1), reference = null))
            } finally {
                // A failed call may still have committed; release only on authoritative absence.
                documentAccess.releaseUnlessReferenced(expected.reference.uri, store)
            }
        }
    }

    override suspend fun remove(
        expected: StoredCertificateEntry,
        onlyIfInactive: Boolean,
    ): Unit = mutex.withLock {
        check(enabled)
        withContext(NonCancellable) {
            try {
                store.remove(expected, onlyIfInactive) // Durable tombstone before touching AndroidKeyStore.
                expected.signingKey?.let { deleteTombstone(it.alias) }
            } finally {
                expected.reference?.let { documentAccess.releaseUnlessReferenced(it.uri, store) }
            }
        }
    }

    override suspend fun finishPendingDeletions() = mutex.withLock {
        check(enabled)
        withContext(NonCancellable) {
            val catalog = store.readCatalog().also(CertificateReferenceCatalogCodec::validate)
            deleteAliases(catalog.tombstones, ::deleteTombstone)
        }
    }

    suspend fun sweepOrphans() = mutex.withLock {
        check(enabled)
        withContext(NonCancellable) {
            val catalog = store.readCatalog().also(CertificateReferenceCatalogCodec::validate)
            val live = catalog.entries.mapNotNull { it.signingKey?.alias }.toSet()
            val orphaned = backend.aliases().filter {
                StoredSigningKeyReference.isOwnedAlias(it) && it !in live
            }
            deleteAliases((orphaned + catalog.tombstones).toSet(), ::deleteTombstone)
        }
    }

    /** Called only by the explicit app-level authentication flow; never restores a password cache. */
    suspend fun unlock(
        expected: StoredCertificateEntry,
        session: CertificateSession,
        authenticate: suspend () -> Boolean,
    ): Boolean {
        check(enabled)
        val generation = mutex.withLock {
            val lockedGeneration = synchronized(session) { session.lock(); session.currentGeneration() }
            checkActive(expected)
            lockedGeneration
        }
        return if (!authenticate() || session.currentGeneration() != generation) {
            false
        } else {
            mutex.withLock {
                checkActive(expected)
                val identity = if (session.currentGeneration() == generation) {
                    verifiedIdentity(checkNotNull(expected.signingKey), session)
                } else {
                    null
                }
                if (identity == null) {
                    false
                } else {
                    checkActive(expected)
                    synchronized(session) {
                        (session.currentGeneration() == generation).also { current ->
                            if (current) session.unlock(identity)
                        }
                    }
                }
            }
        }
    }

    private fun verifiedIdentity(
        record: StoredSigningKeyReference,
        session: CertificateSession,
    ): UnlockedIdentity? {
        record.validate()
        val chain = readKeystoreOrNull { backend.certificateChain(record.alias) }.orEmpty()
        if (chain.isEmpty()) return null
        check(chain.size <= MAX_CHAIN_LENGTH)
        val certificate = chain.first()
        check(fingerprint(certificate) == record.certificateSha256)
        val privateKey = if (session.isCertificateValidNow(certificate)) {
            readKeystoreOrNull { backend.privateKey(record.alias) }
        } else {
            null
        }
        val expectedLevel = if (record.level == StoredKeystoreLevel.STRONGBOX) {
            KeystoreSecurityLevel.STRONGBOX
        } else KeystoreSecurityLevel.TRUSTED_ENVIRONMENT
        val verified = privateKey?.let { key ->
            readKeystoreOrNull {
                KeystoreSigningKeyImporter(backend).verify(record.alias, certificate, record.placement, key)
            }
        }
        return if (privateKey != null && verified == SigningKeyImportResult.Imported(record.alias, expectedLevel)) {
            UnlockedIdentity(
                privateKey, certificate, chain, certificateSummary(certificate),
                keystorePlacement = record.placement,
            )
        } else {
            null
        }
    }

    private inline fun <T> readKeystoreOrNull(block: () -> T): T? = try {
        block()
    } catch (_: GeneralSecurityException) {
        null
    } catch (_: ProviderException) {
        null
    }

    private suspend fun checkActive(expected: StoredCertificateEntry) {
        check(expected.signingKey != null && store.readCatalog().active == expected) { "Stale certificate selection" }
    }

    private suspend fun deleteTombstone(alias: String) {
        check(StoredSigningKeyReference.isOwnedAlias(alias))
        backend.delete(alias)
        store.acknowledgeKeyDeletion(alias)
    }

    private companion object {
        // Shared across instances: a sweep must never delete an import waiting for its catalogue commit.
        val mutex = certificateGrantOwnership
        const val MAX_CHAIN_LENGTH = 16
    }
}

/** A single stuck key must not starve other confirmed deletions. Failed tombstones remain for retry. */
private suspend fun deleteAliases(aliases: Set<String>, delete: suspend (String) -> Unit) {
    var complete = true
    for (alias in aliases) {
        try {
            delete(alias)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            complete = false
        }
    }
    check(complete) { "Certificate key cleanup incomplete" }
}

private fun fingerprint(certificate: X509Certificate): String =
    MessageDigest.getInstance("SHA-256").digest(certificate.encoded).joinToString("") { "%02x".format(it) }
