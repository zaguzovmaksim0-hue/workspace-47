package dev.junta.firmamobile.profile

import android.Manifest
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.junta.firmamobile.certificate.CertificateReminderNotifications
import dev.junta.firmamobile.certificate.CertificateReminderReceiver
import dev.junta.firmamobile.certificate.PreferencesCertificateReferenceStore
import dev.junta.firmamobile.certificate.StoredCertificateReference
import dev.junta.firmamobile.certificate.selectedFileEntry
import java.net.URI
import kotlin.random.Random
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

class CertificateRepoAndPinnedContractsPropertyTest {
    private val catalog = BuiltInSiteProfiles.catalog

    @Test
    fun onlyCanonicalOriginAndSourceCombinationsHaveTheDirectOverlapException() {
        val owners = catalog.profiles.filter(SameOriginDirectClientAuthContract::allowsSameOriginDirect)
        assertEquals(8, owners.size)
        val random = Random(621911)
        repeat(96) {
            val owner = owners.random(random)
            val policy = checkNotNull(owner.clientAuthPolicy)
            val foreign = ExactOrigin.parse("https://test-${random.nextInt(10000)}.example")
            val unreviewed = policy.copy(
                requestOrigins = setOf(foreign), sourceUrls = setOf(URI("${foreign.serialized}/")),
            )
            assertFalse(SameOriginDirectClientAuthContract.allowsSameOriginDirect(
                owner.copy(initiatorOrigins = setOf(foreign), clientAuthPolicy = unreviewed),
            ))
            val host = policy.requestOrigins.single().host
            listOf("http://$host/", "https://$host:8443/").forEach { source ->
                assertFalse(SameOriginDirectClientAuthContract.allowsSameOriginDirect(
                    owner.copy(clientAuthPolicy = policy.copy(sourceUrls = setOf(URI(source)))),
                ))
            }
            assertFalse(SameOriginDirectClientAuthContract.allowsSameOriginDirect(
                owner.copy(clientAuthPolicy = policy.copy(sourceUrls = emptySet())),
            ))
        }
    }

    @Test
    fun aKnownIdWithoutItsContractDoesNotEnableALegacyShim() {
        val owner = catalog.profiles.single { it.profileId.value == "aemet-public-solicitud-navigation" }
        val canonical = ShimFeatureResolver(catalog)
        assertEquals(setOf(ShimFeature.AEMET_LOGIN), canonical.resolve(BuiltInSiteProfiles.qaRegistry, owner.profileId))
        val browseOnly = owner.copy(operationPolicies = emptyMap(), capabilities = emptySet())
        val restricted = catalog.copy(profiles = listOf(browseOnly))
        val resolver = ShimFeatureResolver(restricted)
        assertTrue(resolver.resolve(SiteProfileRegistry(restricted, BuildTrustPolicy.QA), owner.profileId).isEmpty())
    }

    @Test
    fun ownTlsReviewedEvidenceCannotSilentlyOverwriteAContradictoryRow() {
        val random = Random(621915)
        for (id in listOf("boe-sede-public-home", "cmt-public-navigation")) {
            val owner = catalog.profiles.single { it.profileId.value == id }
            validateOwnTlsLoginProfile(owner)
            repeat(8) {
                val row = owner.evidence.random(random)
                val conflict = row.copy(reviewedOn = row.reviewedOn.minusDays(random.nextLong(1, 100)))
                val duplicate = owner.copy(evidence = listOf(conflict) + owner.evidence)
                val result = runCatching { validateOwnTlsLoginProfile(duplicate) }
                assertTrue(result.exceptionOrNull() is IllegalArgumentException)
            }
        }
    }

    @Test
    fun laRiojaPinsTheWholeReviewedPolicyIncludingAuthorityPathAndTtl() {
        val profile = catalog.profiles.single { it.profileId.value == "la-rioja-oficina-electronica" }
        val policy = checkNotNull(profile.clientAuthPolicy)
        assertTrue(LaRiojaClientAuthContract.allowsSameOriginRedirect(profile))
        val foreign = setOf(ExactOrigin.parse("https://another.example"))
        assertFalse(LaRiojaClientAuthContract.allowsSameOriginRedirect(
            profile.copy(initiatorOrigins = foreign, clientAuthPolicy = policy.copy(requestOrigins = foreign)),
        ))
        val random = Random(621912)
        repeat(24) {
            val other = policy.copy(
                requestPath = "/test-${random.nextInt()}", grantTtlSeconds = policy.grantTtlSeconds + 1,
            )
            assertFalse(LaRiojaClientAuthContract.allowsSameOriginRedirect(profile.copy(clientAuthPolicy = other)))
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class CertificateRepoAndReminderBoundaryTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun aLateUnlockCannotResurrectOrOverwriteAnotherOwnerEvenWithTheSameUri() = runTest {
        val store = store()
        val random = Random(621913)
        repeat(36) {
            val reference = reference(random.nextInt())
            store.write(reference)
            val captured = checkNotNull(store.selectedFileEntry())
            when (it % 3) {
                0 -> store.clear()
                1 -> {
                    store.clear()
                    store.write(reference)
                    assertNotEquals(captured.id, checkNotNull(store.selectedFileEntry()).id)
                }
                else -> store.write(reference(random.nextInt()))
            }
            val before = store.readCatalog()
            assertFalse(store.updateSelectedFile(captured, reference.copy(selectedCertificateSha256 = "a".repeat(64))))
            assertFalse(store.updateSelectedFile(captured, null))
            assertEquals(before, store.readCatalog())
        }
    }

    @Test
    fun invalidEditDoesNotChangeTheSelectedFileAndCorrectOwnerCanBindThenForget() = runTest {
        val store = store()
        val reference = reference(1)
        store.write(reference)
        val expected = checkNotNull(store.selectedFileEntry())
        val result = runCatching { store.updateSelectedFile(expected, reference.copy(selectedCertificateSha256 = "x")) }
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
        assertEquals(expected, store.selectedFileEntry())
        val bound = reference.copy(selectedCertificateSha256 = "b".repeat(64))
        assertTrue(store.updateSelectedFile(expected, bound))
        assertFalse(store.updateSelectedFile(expected, null))
        assertEquals(bound, store.read())
        assertTrue(store.updateSelectedFile(checkNotNull(store.selectedFileEntry()), null))
        assertTrue(store.readCatalog().entries.isEmpty())
    }

    @Test
    fun onlyTheExplicitPrivateAlarmRequestsDelivery() {
        val app = RuntimeEnvironment.getApplication()
        val alarm = Intent(app, CertificateReminderReceiver::class.java)
            .setAction(CertificateReminderReceiver.ACTION_REMIND)
        assertTrue(CertificateReminderReceiver.accepts(alarm, app.packageName))
        assertTrue(CertificateReminderReceiver.accepts(Intent(Intent.ACTION_BOOT_COMPLETED), app.packageName))
        val implicitAlarm = Intent(CertificateReminderReceiver.ACTION_REMIND)
        assertFalse(CertificateReminderReceiver.accepts(implicitAlarm, app.packageName))
        val random = Random(621914)
        repeat(32) {
            val foreign = "org.example.other${random.nextInt(1000)}"
            assertFalse(CertificateReminderReceiver.accepts(Intent(alarm).setComponent(
                ComponentName(foreign, CertificateReminderReceiver::class.java.name),
            ), app.packageName))
            assertFalse(CertificateReminderReceiver.accepts(Intent(alarm).setAction(foreign), app.packageName))
            val misdirectedBoot = Intent(Intent.ACTION_BOOT_COMPLETED).setPackage(foreign)
            assertFalse(CertificateReminderReceiver.accepts(misdirectedBoot, app.packageName))
        }
    }

    @Test
    fun invalidSavedReminderFlagCannotPostOrCrashTheReceiver() = runTest {
        val app = RuntimeEnvironment.getApplication()
        val preferences = app.getSharedPreferences("certificate_expiry_reminders", Context.MODE_PRIVATE)
        preferences.edit().putString("enabled", "invalid-type").commit()
        CertificateReminderReceiver.refreshIfEnabled(app, deliver = true)
        val manager = app.getSystemService(NotificationManager::class.java)
        assertTrue(shadowOf(manager).allNotifications.isEmpty())
    }

    @Test
    fun missingChannelOrMissingPostPermissionCannotBeReportedAsAvailable() {
        val app = RuntimeEnvironment.getApplication()
        val manager = app.getSystemService(NotificationManager::class.java)
        val notifications = CertificateReminderNotifications(app)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(manager).setNotificationsEnabled(true)
        assertFalse(notifications.available())
        manager.createNotificationChannel(NotificationChannel(
            CertificateReminderNotifications.CHANNEL_ID, "Test", NotificationManager.IMPORTANCE_LOW,
        ))
        assertTrue(notifications.available())
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertFalse(notifications.show(7))
        assertTrue(shadowOf(manager).allNotifications.isEmpty())
    }

    private fun TestScope.store() = PreferencesCertificateReferenceStore(PreferenceDataStoreFactory.create(
        scope = backgroundScope, produceFile = { folder.root.resolve("test.preferences_pb") },
    ))

    private fun reference(id: Int) = StoredCertificateReference(
        Uri.parse("content://documents/test-$id"), "test.p12", "application/x-pkcs12", null, null,
    )
}
