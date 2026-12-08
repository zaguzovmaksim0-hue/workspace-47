package dev.junta.firmamobile

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.certificate.AtomicCertificateUnlockRecordStorage
import dev.junta.firmamobile.certificate.CertificateUnlockBootTime
import dev.junta.firmamobile.certificate.EncryptedCertificateUnlockCache
import dev.junta.firmamobile.certificate.StoredCertificateReference
import dev.junta.firmamobile.network.BundledIntermediates
import dev.junta.firmamobile.network.ChainCompletingTrustManager
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.security.DiagnosticEventCode
import dev.junta.firmamobile.security.SanitizedLogger
import java.net.URI
import java.security.KeyStore
import java.security.cert.CertificateException
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509ExtendedTrustManager
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/** Offline: packaged resources and Android providers, never a portal, user URI or device key. */
@RunWith(AndroidJUnit4::class)
class SpainPortalResilienceInstrumentedTest {
    @get:Rule
    val temp = TemporaryFolder(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir.apply { mkdirs() })

    @Test
    fun packagedProfilesRoundTripOnAndroidAndUnknownOriginsStayUnknown() {
        val registry = BuiltInSiteProfiles.qaRegistry
        val entries = BuiltInSiteProfiles.catalog.profiles
        assertTrue(entries.isNotEmpty())
        for (profile in entries.shuffled(Random(SEED))) {
            assertEquals(profile, registry.profileMetadata(profile.profileId))
        }
        val junta = checkNotNull(registry.profile(ProfileId("junta-andalucia")))
        assertEquals(junta, registry.resolveForProfile(junta.profileId, junta.startUrl)?.profile)
        assertNull(registry.resolve(URI("https://not-a-portal.invalid/")))
    }

    @Test
    fun bundledIssuersParseOnAndroidButDoNotBecomeRoots() {
        val issuers = BundledIntermediates.certificates
        assertTrue("The packaged intermediate must be parseable by Android", issuers.isNotEmpty())
        val roots = KeyStore.getInstance("PKCS12").apply { load(null, null) }
        val provider = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(roots) }
        val delegate = provider.trustManagers.filterIsInstance<X509ExtendedTrustManager>().single()
        val manager = ChainCompletingTrustManager(delegate, issuers, fixedClock)
        assertTrue(manager.acceptedIssuers.isEmpty())
        for (issuer in issuers) {
            assertTrue(issuer.basicConstraints >= 0)
            val failure = runCatching { manager.checkServerTrusted(arrayOf(issuer), issuer.publicKey.algorithm) }
                .exceptionOrNull()
            assertTrue("An intermediate alone must not establish trust: $failure", failure is CertificateException)
        }
    }

    @Test
    fun navigationDiagnosticsRetainEventsButNotSyntheticReceiptOrSessionValues() {
        val logger = SanitizedLogger(clock = fixedClock, capacity = SAMPLES)
        val random = Random(SEED)
        val tokens = List(SAMPLES) { "synthetic-private-${random.nextInt(Int.MAX_VALUE)}" }
        for (token in tokens) {
            logger.recordNavigationEvent(
                DiagnosticEventCode.NETWORK_REQUEST,
                "https://portal.invalid/receipts/$token?ticket=$token",
                isMainFrame = true,
                method = "GET",
            )
        }
        val records = logger.snapshot()
        assertEquals(tokens.size, records.size)
        assertTrue(records.all { "event=NETWORK_REQUEST" in it })
        val exported = logger.exportText()
        assertFalse(tokens.any { it in exported })
        logger.clear()
        assertTrue(logger.snapshot().isEmpty())
    }

    @Test
    fun clearingAnEncryptedUnlockRemovesTheAndroidAtomicFileAndDeniesFreshInstances() = runBlocking {
        val file = temp.root.resolve("synthetic-unlock.bin")
        val storage = AtomicCertificateUnlockRecordStorage(file)
        val cache = newCache(storage)
        val reference = StoredCertificateReference(
            Uri.parse("content://fixture.invalid/synthetic"), "fixture.p12", "application/x-pkcs12", null, null,
        )
        val now = fixedClock.instant()
        val password = "ficticia-ñ".toCharArray()
        try {
            assertTrue(cache.store(reference, password, now, now.plusSeconds(RETENTION_SECONDS), 0L))
            assertTrue(file.isFile)
            val restored = checkNotNull(cache.restore(reference, now))
            restored.use { assertArrayEquals(password, it.password) }
            assertTrue(restored.password.all { it == '\u0000' })
            assertTrue(cache.clearAndReport())
            assertFalse(file.exists())
            assertNull(storage.read())
            assertNull(newCache(storage).restore(reference, now))
        } finally {
            password.fill('\u0000')
            cache.clear()
        }
    }

    private fun newCache(storage: AtomicCertificateUnlockRecordStorage): EncryptedCertificateUnlockCache {
        val key = SecretKeySpec(ByteArray(AES_KEY_BYTES) { it.toByte() }, "AES")
        return EncryptedCertificateUnlockCache(
            storage = storage,
            keyProvider = { key },
            bootTimeSource = { CertificateUnlockBootTime(1, 0L) },
            sessionMonotonicNanos = { 0L },
        )
    }

    private companion object {
        const val SEED = 47036
        const val SAMPLES = 12
        const val AES_KEY_BYTES = 16
        const val RETENTION_SECONDS = 60L
        val fixedClock: Clock = Clock.fixed(Instant.parse("2026-03-16T12:00:00Z"), ZoneOffset.UTC)
    }
}
