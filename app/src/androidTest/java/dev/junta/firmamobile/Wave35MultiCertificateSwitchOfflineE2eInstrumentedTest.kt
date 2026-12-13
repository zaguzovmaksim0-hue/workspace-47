package dev.junta.firmamobile

import android.app.Activity
import android.app.Instrumentation.ActivityResult
import android.content.Intent
import android.content.res.Resources
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.AnnotatedString
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.certificate.CertificateDocumentAccess
import dev.junta.firmamobile.certificate.CertificateDocumentMetadata
import dev.junta.firmamobile.certificate.CertificateRepository
import dev.junta.firmamobile.certificate.CertificateSession
import dev.junta.firmamobile.certificate.CertificateSessionState
import dev.junta.firmamobile.certificate.CertificateUnlockCache
import dev.junta.firmamobile.certificate.NoOpCertificateUnlockCache
import dev.junta.firmamobile.certificate.Pkcs12Loader
import dev.junta.firmamobile.certificate.PreferencesCertificateReferenceStore
import dev.junta.firmamobile.certificate.StoredCertificateCatalog
import dev.junta.firmamobile.certificate.StoredCertificateReference
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.time.Instant
import java.util.Date
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.security.auth.x500.X500Principal
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real home screen, isolated disk catalogue and synthetic, single-key PKCS#12 files. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave35MultiCertificateSwitchOfflineE2eInstrumentedTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val picker = hasAction(Intent.ACTION_OPEN_DOCUMENT)

    @Test
    fun switchingSavedFilesRevokesPreviousIdentityAtBothSystemFontScales() {
        val context = instrumentation.targetContext
        val original = shell("settings get system font_scale")
        val originalScale = context.resources.configuration.fontScale
        check(original == "null" || original.toFloatOrNull()?.let { it.isFinite() && it > 0 } == true)
        withCleanup({
            shell(if (original == "null") "settings delete system font_scale"
                else "settings put system font_scale $original")
            assertEquals(original, shell("settings get system font_scale"))
            rule.waitUntil(timeoutMillis = TIMEOUT) {
                context.resources.configuration.fontScale == originalScale
            }
        }) {
            for (scale in listOf(1f, 2f)) {
                shell("settings put system font_scale $scale")
                assertEquals(scale, shell("settings get system font_scale").toFloat(), 0f)
                rule.waitUntil(timeoutMillis = TIMEOUT) {
                    context.resources.configuration.fontScale == scale
                }
                exercise(scale)
            }
        }
    }

    private fun exercise(scale: Float) {
        val a = syntheticIdentity("Synthetic Personal", 3501L, "wave35-personal-password", "personal.p12")
        withCleanup({ a.bytes.fill(0) }) {
            val b = syntheticIdentity("Synthetic Representative", 3502L, "wave35-agent-password", "agent.p12")
            withCleanup({ b.bytes.fill(0) }) {
                val directory = File(instrumentation.targetContext.cacheDir, "wave35-${UUID.randomUUID()}")
                check(directory.mkdir())
                val job = SupervisorJob()
                withCleanup({
                    runBlocking { withTimeout(TIMEOUT) { job.cancelAndJoin() } }
                    check(directory.deleteRecursively()) { "Could not delete isolated certificate catalogue" }
                }) {
                    val dataStore = PreferenceDataStoreFactory.create(scope = CoroutineScope(job + Dispatchers.IO)) {
                        File(directory, "certificate.preferences_pb")
                    }
                    val store = PreferencesCertificateReferenceStore(dataStore)
                    val session = CertificateSession()
                    val cache = CancellingUnlockCache()
                    val repository = CertificateRepository(SyntheticDocuments(a, b), store, Pkcs12Loader())
                    TestCertificateDependencies.install(repository, session, cache).use {
                        Intents.init()
                        withCleanup({ Intents.release() }) {
                            stubPicker(a)
                            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                                lateinit var strings: Resources
                                scenario.onActivity {
                                    strings = it.resources
                                    assertEquals(scale, strings.configuration.fontScale, 0f)
                                }
                                Journey(strings, store, session, cache, a, b).run(scenario, scale)
                            }
                        }
                    }
                }
            }
        }
    }

    private inner class Journey(
        private val strings: Resources,
        private val store: PreferencesCertificateReferenceStore,
        private val session: CertificateSession,
        private val cache: CancellingUnlockCache,
        private val a: SyntheticIdentity,
        private val b: SyntheticIdentity,
    ) {
        fun run(scenario: ActivityScenario<MainActivity>, scale: Float) {
            assertTrue(catalog().entries.isEmpty())
            val select = strings.getString(R.string.select_certificate)
            waitForText(select)
            rule.onNodeWithText(select).performScrollTo().assertIsEnabled().performClick()
            assertLocked(scale)
            val idA = assertActive(a, 1)
            submit(a)
            assertUnlocked(a, scale)
            checkNotNull(session.signingSnapshot()).use { oldA ->
                val idB = addInactive(idA, scale)
                assertTrue(session.identityForSigning(oldA) != null)
                switchTo(b, idB, idA, b.fileName, scale)
                assertNull(session.identityForSigning(oldA))
                submit(b)
                assertUnlocked(b, scale)
                checkNotNull(session.signingSnapshot()).use { oldB ->
                    switchTo(a, idA, idB, a.owner, scale)
                    assertNull(session.identityForSigning(oldB))
                    cancelUnlock(scenario, scale)
                    submit(a)
                    assertUnlocked(a, scale)
                    assertNull(session.identityForSigning(oldA))
                    assertNull(session.identityForSigning(oldB))
                }
            }
            assertEquals(idA, assertActive(a, 2))
            assertEquals(2, Intents.getIntents().count(picker::matches))
        }

        private fun addInactive(idA: String, scale: Float): String {
            stubPicker(b)
            rule.onNodeWithTag("shell-saved-certificates").performScrollTo().performClick()
            rule.onNodeWithTag("add-saved-certificate").performScrollTo().assertIsEnabled().performClick()
            rule.waitUntil(timeoutMillis = TIMEOUT) { catalog().entries.size == 2 }
            val idB = catalog().entries.single { it.reference?.uri == b.uri }.id
            assertRows(idA, idB)
            assertEquals(idA, assertActive(a, 2))
            assertUnlocked(a, scale)
            return idB
        }

        private fun switchTo(
            target: SyntheticIdentity,
            targetId: String,
            previousId: String,
            label: String,
            scale: Float,
        ) {
            ensureShelf(targetId)
            rule.onNodeWithContentDescription(strings.getString(R.string.saved_certificate_use_named, label))
                .performScrollTo().assertIsEnabled().performClick()
            assertLocked(scale)
            assertRows(targetId, previousId)
            assertEquals(targetId, assertActive(target, 2))
        }

        private fun ensureShelf(inactiveId: String) {
            if (rule.onAllNodes(hasTestTag("saved-certificate-$inactiveId")).fetchSemanticsNodes().isEmpty()) {
                rule.onNodeWithTag("shell-saved-certificates").performScrollTo().performClick()
            }
        }

        private fun assertRows(activeId: String, inactiveId: String) {
            ensureShelf(inactiveId)
            val currentTag = "current-saved-certificate-$activeId"
            val inactiveTag = "saved-certificate-$inactiveId"
            rule.waitUntil(timeoutMillis = TIMEOUT) {
                rule.onAllNodes(hasTestTag(currentTag)).fetchSemanticsNodes().size == 1 &&
                    rule.onAllNodes(hasTestTag(inactiveTag)).fetchSemanticsNodes().size == 1
            }
            rule.onNodeWithTag(currentTag).assertExists()
            rule.onNodeWithTag(inactiveTag).assertExists()
            rule.onNodeWithTag("current-saved-certificate-$inactiveId").assertDoesNotExist()
        }

        private fun assertActive(identity: SyntheticIdentity, count: Int): String {
            val snapshot = catalog()
            assertEquals(count, snapshot.entries.size)
            val active = checkNotNull(snapshot.active)
            assertEquals(identity.uri, active.reference?.uri)
            return active.id
        }

        private fun catalog(): StoredCertificateCatalog =
            runBlocking { withTimeout(TIMEOUT) { store.readCatalog() } }

        private fun assertLocked(scale: Float) {
            assertStatus(R.string.home_status_locked, scale)
            passwordField().performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("certificate-password-next").performScrollTo().assertIsNotEnabled()
            unlockButton().assertDoesNotExist()
            // Selection forgets the previous summary as well as its key: the UI is Locked,
            // while the lower-level session is Empty (not Locked(previousSummary)).
            assertEquals(CertificateSessionState.Empty, session.state())
            assertNull(session.identityForSigning())
            session.signingSnapshot().use { assertNull(it) }
        }

        private fun assertUnlocked(identity: SyntheticIdentity, scale: Float) {
            assertStatus(R.string.home_status_ready, scale)
            passwordField().assertDoesNotExist()
            val state = session.state() as CertificateSessionState.Unlocked
            assertEquals(identity.owner, state.summary.ownerName)
            val active = checkNotNull(session.identityForSigning())
            assertEquals(identity.serial, active.certificate.serialNumber)
            assertEquals(X500Principal("CN=${identity.owner}"), active.certificate.subjectX500Principal)
            assertEquals(identity.uri, catalog().active?.reference?.uri)
        }

        private fun assertStatus(resource: Int, scale: Float) {
            val text = strings.getString(resource)
            waitForText(text)
            val node = rule.onNodeWithText(text).assertIsDisplayed()
            assertEquals(scale, node.fetchSemanticsNode().layoutInfo.density.fontScale, 0f)
        }

        private fun passwordField() =
            rule.onNodeWithContentDescription(strings.getString(R.string.certificate_password))

        private fun unlockButton() = rule.onNodeWithText(strings.getString(R.string.unlock_certificate))

        private fun submit(identity: SyntheticIdentity) {
            passwordField().performScrollTo().assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString(identity.password)) }
            rule.onNodeWithTag("certificate-password-next").performScrollTo().performClick()
            unlockButton().performScrollTo().assertIsEnabled().performClick()
        }

        private fun cancelUnlock(scenario: ActivityScenario<MainActivity>, scale: Float) {
            // Suspend AFTER the real repository successfully opens A, but BEFORE the ViewModel
            // can authorize the key. Moving the real Activity to CREATED cancels this operation.
            cache.pauseNext.set(true)
            submit(a)
            assertTrue("Unlock never reached the cancellable seam", cache.entered.await(TIMEOUT, TimeUnit.MILLISECONDS))
            assertStatus(R.string.home_status_unlocking, scale)
            assertNull(session.identityForSigning())
            scenario.moveToState(Lifecycle.State.CREATED)
            assertTrue("Unlock was not cancelled", cache.exited.await(TIMEOUT, TimeUnit.MILLISECONDS))
            scenario.moveToState(Lifecycle.State.RESUMED)
            assertLocked(scale)
            assertActive(a, 2)
        }
    }

    private fun waitForText(text: String) {
        rule.waitUntil(timeoutMillis = TIMEOUT) {
            rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun stubPicker(identity: SyntheticIdentity) {
        val result = Intent().setData(identity.uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        Intents.intending(picker).respondWith(ActivityResult(Activity.RESULT_OK, result))
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .bufferedReader().use { it.readText().trimEnd('\r', '\n') }

    private fun <T> withCleanup(cleanup: () -> Unit, block: () -> T): T {
        var primary: Throwable? = null
        try {
            return block()
        } catch (failure: Throwable) {
            primary = failure
            throw failure
        } finally {
            try {
                cleanup()
            } catch (failure: Throwable) {
                if (primary == null) throw failure
                if (primary !== failure) primary.addSuppressed(failure)
            }
        }
    }

    private data class SyntheticIdentity(
        val owner: String,
        val serial: BigInteger,
        val password: String,
        val fileName: String,
        val bytes: ByteArray,
    ) {
        val uri: Uri = Uri.parse("content://dev.junta.firmamobile.tests/wave35/$fileName")
    }

    private fun syntheticIdentity(owner: String, serial: Long, password: String, fileName: String): SyntheticIdentity {
        val provider = BouncyCastleProvider()
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val name = X500Principal("CN=$owner")
        val now = Instant.now()
        val number = BigInteger.valueOf(serial)
        val holder = JcaX509v3CertificateBuilder(
            name, number, Date.from(now.minusSeconds(3600)), Date.from(now.plusSeconds(31536000)), name, pair.public,
        ).build(JcaContentSignerBuilder("SHA256withRSA").setProvider(provider).build(pair.private))
        val certificate = JcaX509CertificateConverter().setProvider(provider).getCertificate(holder)
        val chars = password.toCharArray()
        val bytes = withCleanup({ chars.fill('\u0000') }) {
            val store = KeyStore.getInstance("PKCS12").apply {
                load(null, chars)
                setKeyEntry("synthetic", pair.private, chars, arrayOf(certificate))
            }
            WipingOutput().use { output ->
                store.store(output, chars)
                output.toByteArray()
            }
        }
        return SyntheticIdentity(owner, number, password, fileName, bytes)
    }

    private class WipingOutput : ByteArrayOutputStream(16 * 1024) {
        override fun close() {
            buf.fill(0)
            reset()
        }
    }

    private class SyntheticDocuments(vararg identities: SyntheticIdentity) : CertificateDocumentAccess {
        private val files = identities.associateBy { it.uri }

        override fun queryMetadata(uri: Uri): CertificateDocumentMetadata {
            val file = files.getValue(uri)
            return CertificateDocumentMetadata(
                file.fileName, CertificateRepository.MIME_X_PKCS12, file.bytes.size.toLong(),
            )
        }

        override fun takePersistableReadPermission(uri: Uri) { files.getValue(uri) }
        override fun releasePersistableReadPermission(uri: Uri) { files.getValue(uri) }
        override fun open(uri: Uri): InputStream = ByteArrayInputStream(files.getValue(uri).bytes)
    }

    /** No password or durable cache is retained. Only one attempt can suspend, until cancelled. */
    private class CancellingUnlockCache : CertificateUnlockCache by NoOpCertificateUnlockCache {
        val pauseNext = AtomicBoolean(false)
        val entered = CountDownLatch(1)
        val exited = CountDownLatch(1)

        override suspend fun store(
            reference: StoredCertificateReference,
            password: CharArray,
            issuedAt: Instant,
            expiresAt: Instant,
            observedAtMonotonicNanos: Long,
        ): Boolean {
            if (pauseNext.compareAndSet(true, false)) {
                entered.countDown()
                try {
                    CompletableDeferred<Unit>().await()
                } finally {
                    exited.countDown()
                }
            }
            return false
        }
    }

    private companion object {
        const val TIMEOUT = 25_000L
    }
}
