package dev.junta.firmamobile.certificate

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.content.res.AssetFileDescriptor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.IOException
import java.security.PrivateKey
import javax.crypto.Cipher
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], manifest = Config.NONE)
@OptIn(ExperimentalCoroutinesApi::class)
class KeystoreAndCatalogBoundaryPropertyTest {
    @Test fun orphanSweepDeletesOnlyGeneratedAliasesAndNeverALiveRecordOrSimilarPrefix() = runBlocking {
        val f = CatalogFixture()
        val random = Random(6904471)
        val keep = mutableSetOf(f.record().signingKey!!.alias)
        val remove = mutableSetOf<String>()
        repeat(64) {
            val suffix = buildString { repeat(32) { append("0123456789abcdef"[random.nextInt(16)]) } }
            remove += PREFIX + suffix
            keep += listOf(PREFIX + suffix.dropLast(1), PREFIX + suffix + "a", PREFIX + "g" + suffix.drop(1))
        }
        val marker = object : PrivateKey {
            override fun getAlgorithm() = "synthetic"
            override fun getFormat(): String? = null
            override fun getEncoded(): ByteArray? = null
        }
        (keep + remove).shuffled(random).forEach { f.backend.keys[it] = marker }
        f.keys().sweepOrphans()
        assertEquals(keep, f.backend.aliases())
        assertEquals(remove, f.backend.deleted.toSet())
    }

    @Test fun cleanupRejectsAnInconsistentSnapshotBeforeTouchingAnyKey() = runBlocking {
        val f = CatalogFixture()
        val entry = f.record()
        val corrupt = object : CertificateReferenceCatalogStore by f.store {
            override suspend fun readCatalog() = StoredCertificateCatalog(
                listOf(entry), entry.id, setOf(PREFIX + "c".repeat(32), checkNotNull(entry.signingKey).alias),
            )
        }
        assertTrue(runCatching { f.keys(corrupt).finishPendingDeletions() }.isFailure)
        assertTrue(runCatching { f.keys(corrupt).sweepOrphans() }.isFailure)
        assertTrue(f.backend.deleted.isEmpty())
    }

    @Test fun oneUnavailableKeyDoesNotStarveOtherConfirmedDeletions() = runBlocking {
        val f = CatalogFixture()
        val a = f.record("a")
        val b = f.record("b")
        f.store.remove(a)
        f.store.remove(b)
        val brokenAlias = checkNotNull(a.signingKey).alias
        val backend = object : SigningKeyStoreBackend by f.backend {
            override fun delete(alias: String) {
                if (alias == brokenAlias) throw IOException()
                f.backend.delete(alias)
            }
        }
        assertTrue(runCatching { f.keys(backend = backend).finishPendingDeletions() }.isFailure)
        assertEquals(setOf(brokenAlias), f.store.readCatalog().tombstones)
        assertEquals(listOf(checkNotNull(b.signingKey).alias), f.backend.deleted)
    }

    @Test fun forgettingSourceReleasesGrantOnlyWhenTheRemovalActuallyCommitted() = runBlocking {
        for (committed in listOf(false, true)) {
            val f = CatalogFixture()
            val old = f.record()
            val failing = object : CertificateReferenceCatalogStore by f.store {
                override suspend fun replace(expected: StoredCertificateEntry, replacement: StoredCertificateEntry) {
                    if (committed) f.store.replace(expected, replacement)
                    throw IOException()
                }
            }
            assertTrue(runCatching { f.keys(failing).forgetSource(old) }.isFailure)
            val uri = checkNotNull(old.reference).uri
            assertEquals(if (committed) listOf(uri) else emptyList<Uri>(), f.released)
            assertEquals(!committed, f.store.references(uri))
            assertEquals(old.signingKey, f.store.readCatalog().active?.signingKey)
        }
    }

    @Test fun promptsCannotAuthorizeInactiveOrSubsequentlyLockedSelections() = runBlocking {
        val f = CatalogFixture()
        val first = f.record("a")
        val second = f.record("b")
        var prompts = 0
        val session = CertificateSession()
        assertTrue(runCatching { f.keys().unlock(first, session) { prompts++; true } }.isFailure)
        assertEquals(0, prompts)
        assertFalse(f.keys().unlock(second, session) { session.lock(); true })
        assertTrue(runCatching {
            f.keys().unlock(second, session) { f.store.selectKeyEntry(first); true }
        }.isFailure)
        assertNull(session.identityForSigning())
    }

    @Test fun directResolverOperationsRejectNonSafAddressesAndProviderDetailsStayPrivate() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val provider = FixtureProvider()
        provider.attachInfo(context, ProviderInfo().apply { authority = AUTHORITY })
        ShadowContentResolver.registerProviderInternal(AUTHORITY, provider)
        val access = ContentResolverCertificateDocumentAccess(context.contentResolver)
        val random = Random(470521)
        repeat(48) {
            val scheme = listOf("file", "http", "android.resource", "ftp").random(random)
            val invalid = Uri.parse("$scheme://$AUTHORITY/id$it")
            assertThrows(IllegalArgumentException::class.java) { access.queryMetadata(invalid) }
            assertThrows(IllegalArgumentException::class.java) { access.open(invalid) }
            assertThrows(IllegalArgumentException::class.java) { access.takePersistableReadPermission(invalid) }
            assertThrows(IllegalArgumentException::class.java) { access.releasePersistableReadPermission(invalid) }
        }
        assertEquals(0, provider.queries)
        val doc = Uri.parse("content://$AUTHORITY/document/Certificado%20de%20Espa%C3%B1a")
        assertTrue(isCertificateProviderDocument(doc))
        assertTrue(isCertificateProviderDocument(Uri.parse("content://10@$AUTHORITY/id")))
        for ((bytes, expected) in listOf(0L to CertificateSelectionErrorCode.DOCUMENT_UNAVAILABLE,
            Pkcs12Loader.MAX_INPUT_BYTES + 1L to CertificateSelectionErrorCode.FILE_TOO_LARGE)) {
            provider.size = bytes
            assertEquals(CertificateSelectionResult.Failure(expected), access.inspectCertificate(doc))
        }
        provider.size = Pkcs12Loader.MAX_INPUT_BYTES.toLong()
        assertTrue(access.inspectCertificate(doc) is CertificateSelectionResult.Success)
        val error = assertThrows(SecurityException::class.java) { access.open(doc) }
        assertFalse(error.message.orEmpty().contains(PRIVATE_DETAIL))
        assertNull(error.cause)
    }

    @Test fun fileDescriptorsAreBoundedIndependentlyOfMetadataAndHandOffTheirBytes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val temp = File.createTempFile("cert-boundary", ".p12", context.cacheDir)
        try {
            val provider = FixtureProvider().apply { file = temp }
            provider.attachInfo(context, ProviderInfo().apply { authority = AUTHORITY })
            ShadowContentResolver.registerProviderInternal(AUTHORITY, provider)
            val access = ContentResolverCertificateDocumentAccess(context.contentResolver)
            val uri = Uri.parse("content://$AUTHORITY/example")
            val payload = byteArrayOf(1, 2, 3, 4)
            temp.writeBytes(payload)
            for (size in listOf(0L, Pkcs12Loader.MAX_INPUT_BYTES + 1L)) {
                provider.size = size
                assertThrows(IOException::class.java) { access.open(uri).use { it.read() } }
            }
            provider.size = payload.size.toLong()
            assertTrue(access.open(uri).use { it.readBytes() }.contentEquals(payload))
        } finally {
            temp.delete()
        }
    }

    @Test fun rebindingRetiresTheOldPromptImmediatelyAndDuplicateCallbacksHaveOneOutcome() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            exerciseRebinding(host.get())
        } finally {
            host.pause().stop().destroy()
            Dispatchers.resetMain()
        }
    }

    @Test fun pausedOrUnavailableHostCannotCompleteAnOldSuccess() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            var reply: (Boolean) -> Unit = {}
            val ctrl = AndroidCertificateUnlockAuthentication { _, _, _, done -> reply = done }
            ctrl.bind(host.get())
            val old = async { ctrl.authenticateCipher(cipher) }
            runCurrent()
            host.pause()
            reply(true)
            runCurrent()
            assertFalse(old.isCompleted)
            ctrl.unbind(host.get())
            assertFalse(old.await())
            host.resume()
            val unavailable = AndroidCertificateUnlockAuthentication { _, _, _, _ -> error("synthetic OEM error") }
            unavailable.bind(host.get())
            assertFalse(unavailable.authenticateCipher(cipher))
            assertFalse(unavailable.isPending)
        } finally {
            host.pause().stop().destroy()
            Dispatchers.resetMain()
        }
    }

    private suspend fun TestScope.exerciseRebinding(host: ComponentActivity) {
        val replies = mutableListOf<(Boolean) -> Unit>()
        val ctrl = AndroidCertificateUnlockAuthentication { _, _, _, finish -> replies.add(finish); Unit }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val random = Random(470522)
        ctrl.bind(host)
        repeat(18) {
            val old = async { ctrl.authenticateCipher(cipher) }
            runCurrent()
            val oldReply = replies.last()
            ctrl.unbind(host)
            ctrl.bind(host)
            val current = async { ctrl.authenticateCipher(cipher) }
            runCurrent()
            oldReply(true)
            val first = random.nextBoolean()
            replies.last()(first)
            repeat(3) { replies.last()(!first) }
            assertFalse(old.await())
            assertEquals(first, current.await())
            assertFalse(ctrl.isPending)
        }
    }

    private class FixtureProvider : ContentProvider() {
        var size = 0L
        var queries = 0
        var file: File? = null
        override fun onCreate() = true
        override fun getType(uri: Uri) = CertificateRepository.MIME_X_PKCS12
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
            selectionArgs: Array<out String>?, sortOrder: String?) =
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
                queries++
                addRow(arrayOf<Any>("España.p12", size))
            }
        override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor {
            val source = file ?: throw SecurityException(PRIVATE_DETAIL)
            check(mode == "r")
            return AssetFileDescriptor(ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY), 0, size)
        }
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }

    private class CatalogFixture {
        val store = PreferencesCertificateReferenceStore(object : DataStore<Preferences> {
            override val data = MutableStateFlow(emptyPreferences())
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                transform(data.value).also { data.value = it }
        })
        val backend = FakeSigningKeyStoreBackend(true)
        val released = mutableListOf<Uri>()
        private val docs = object : CertificateDocumentAccess {
            override fun queryMetadata(uri: Uri) = error("unused")
            override fun takePersistableReadPermission(uri: Uri) = error("unused")
            override fun releasePersistableReadPermission(uri: Uri) { released += uri }
            override fun open(uri: Uri) = error("unused")
        }
        fun keys(catalog: CertificateReferenceCatalogStore = store, backend: SigningKeyStoreBackend = this.backend) =
            KeystoreSigningKeyCatalog(catalog, backend, docs, enabled = true)

        suspend fun record(suffix: String = "a"): StoredCertificateEntry {
            val ref = StoredCertificateReference(Uri.parse("content://fixture/$suffix"), "España.p12",
                CertificateRepository.MIME_X_PKCS12, 12, null)
            val entry = store.add(ref)
            val key = StoredSigningKeyReference(1, PREFIX + suffix.repeat(32), StoredKeystoreLevel.TEE,
                "1".repeat(64), ref.displayName)
            val changed = entry.copy(revision = entry.revision + 1, signingKey = key)
            store.replace(entry, changed)
            check(store.selectKeyEntry(changed))
            return changed
        }
    }

    private companion object {
        const val PREFIX = KeystoreSigningKeyImporter.ALIAS_PREFIX
        const val AUTHORITY = "cert-boundary-fixture"
        const val PRIVATE_DETAIL = "private-fixture-detail"
    }
}
