package dev.junta.firmamobile

import android.app.Activity
import android.app.Instrumentation.ActivityResult
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Base64
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.history.InMemoryOperationJournal
import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.history.OperationJournalEntry
import dev.junta.firmamobile.history.OperationKind
import java.io.Closeable
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.Hashtable
import java.util.UUID
import kotlin.math.abs
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.DERSet
import org.bouncycastle.asn1.cms.Attribute
import org.bouncycastle.asn1.cms.AttributeTable
import org.bouncycastle.asn1.cms.CMSAttributes
import org.bouncycastle.cert.jcajce.JcaCertStore
import org.bouncycastle.cms.CMSAttributeTableGenerator
import org.bouncycastle.cms.CMSProcessableByteArray
import org.bouncycastle.cms.CMSSignedDataGenerator
import org.bouncycastle.cms.jcajce.JcaSignerInfoGeneratorBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real MainActivity, SAF streams, CMS verification and journal; only DocumentsUI is stubbed. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave36JournalClearAndReverifyOfflineE2eInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val picker = hasAction(Intent.ACTION_OPEN_DOCUMENT)

    @Test
    fun clearAndReverifyAtNormalSystemFontScale() = atScale(1f)

    @Test
    fun clearAndReverifyAtDoubleSystemFontScale() = atScale(2f)

    private fun atScale(scale: Float) {
        val context = instrumentation.targetContext
        val initial = shell("settings get system font_scale").trimEnd('\r', '\n')
        val initialScale = context.resources.configuration.fontScale
        check(initial == "null" || initial.toFloatOrNull()?.isFinite() == true)
        withCleanup(
            cleanup = {
                shell(
                    if (initial == "null") "settings delete system font_scale"
                    else "settings put system font_scale $initial",
                )
                assertEquals(initial, shell("settings get system font_scale").trimEnd('\r', '\n'))
                rule.waitUntil(timeoutMillis = TIMEOUT) {
                    abs(context.resources.configuration.fontScale - initialScale) < 0.01f
                }
            },
        ) {
            shell("settings put system font_scale $scale")
            assertEquals(scale, shell("settings get system font_scale").trim().toFloat(), 0f)
            rule.waitUntil(timeoutMillis = TIMEOUT) {
                abs(context.resources.configuration.fontScale - scale) < 0.01f
            }
            exercise(scale)
        }
    }

    private fun exercise(scale: Float) {
        val original = "wave36-original-A".toByteArray(Charsets.UTF_8)
        val wrong = "wave36-original-B".toByteArray(Charsets.UTF_8)
        val fresh = "wave36-fresh-C".toByteArray(Charsets.UTF_8)
        assertEquals(original.size, wrong.size)
        Documents(instrumentation.targetContext).use { documents ->
            val cms = documents.create("initial.csig", "application/octet-stream", detachedCms(original))
            val correct = documents.create("initial.bin", "application/octet-stream", original)
            val mismatch = documents.create("altered.bin", "application/octet-stream", wrong)
            val freshCms = documents.create("fresh.csig", "application/octet-stream", detachedCms(fresh))
            val freshOriginal = documents.create("fresh.bin", "application/octet-stream", fresh)
            Intents.init()
            withCleanup(cleanup = { Intents.release() }) {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    lateinit var resources: Resources
                    lateinit var journal: InMemoryOperationJournal
                    rule.waitUntil(timeoutMillis = TIMEOUT) {
                        var matches = false
                        scenario.onActivity { matches = abs(it.resources.configuration.fontScale - scale) < 0.01f }
                        matches
                    }
                    scenario.onActivity { activity ->
                        resources = activity.resources
                        // Read-only observation of the actual Activity-owned journal.
                        val field = MainActivity::class.java.getDeclaredField("verificationJournal")
                        field.isAccessible = true
                        journal = field.get(activity) as InMemoryOperationJournal
                    }
                    assertEntries(journal)
                    awaitTag("shell-tab-Documents")
                    rule.onNodeWithTag("shell-tab-Documents").performClick()
                    verify(resources, cms, correct, R.string.offline_verification_verified)
                    assertEntries(journal, LocalOutcome.COMPLETED)
                    verify(resources, cms, mismatch, R.string.signature_verification_invalid)
                    val originalEntries = assertEntries(journal, LocalOutcome.COMPLETED, LocalOutcome.FAILED)
                    clearJourney(resources, journal, originalEntries)
                    verify(resources, freshCms, freshOriginal, R.string.offline_verification_verified)
                    assertEntries(journal, LocalOutcome.COMPLETED)
                    openJournal()
                    assertJournalRows(resources, LocalOutcome.COMPLETED)
                    journalNode("export").performScrollTo().assertIsDisplayed().assertIsEnabled()
                    journalNode("clear").performScrollTo().assertIsDisplayed().assertIsEnabled()
                    closeJournal()
                    assertEntries(journal, LocalOutcome.COMPLETED)
                    assertEquals(6, Intents.getIntents().count(picker::matches))
                }
            }
        }
    }

    private fun verify(resources: Resources, cms: Uri, original: Uri, verdict: Int) {
        awaitTag("open-offline-verification")
        rule.onNodeWithTag("open-offline-verification")
            .performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        awaitTag("offline-verification-dialog")
        offline("verify").assertIsNotEnabled()
        pick("pick-cms", cms)
        awaitText("offline-verification-stage", resources.getString(R.string.wave20_offline_ready))
        pick("pick-original", original)
        awaitTag("offline-verification-clear-original")
        offline("result").assertDoesNotExist()
        offline("verify").assertIsDisplayed().assertIsEnabled().performClick()
        awaitText("offline-verification-result", resources.getString(verdict))
        if (verdict == R.string.offline_verification_verified) {
            rule.onNodeWithText(resources.getString(R.string.offline_verification_signer_count, 1))
                .performScrollTo().assertIsDisplayed()
        } else {
            rule.onNodeWithText(resources.getString(R.string.offline_verification_verified)).assertDoesNotExist()
            rule.onNodeWithText(resources.getString(R.string.offline_verification_signer_count, 1))
                .assertDoesNotExist()
        }
        offline("close").assertIsDisplayed().performClick()
        offline("dialog").assertDoesNotExist()
    }

    private fun clearJourney(
        resources: Resources,
        journal: InMemoryOperationJournal,
        originalEntries: List<OperationJournalEntry>,
    ) {
        openJournal()
        assertJournalRows(resources, LocalOutcome.COMPLETED, LocalOutcome.FAILED)
        journalNode("export").performScrollTo().assertIsDisplayed().assertIsEnabled()
        requestClear()
        assertEquals(originalEntries, journal.snapshot().entries)
        journalNode("clear-cancel").performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        journalNode("clear-confirmation").assertDoesNotExist()
        journalNode("clear-confirm").assertDoesNotExist()
        assertJournalRows(resources, LocalOutcome.COMPLETED, LocalOutcome.FAILED)
        assertEquals(originalEntries, journal.snapshot().entries)
        journalNode("export").performScrollTo().assertIsDisplayed().assertIsEnabled()

        requestClear()
        assertEquals(originalEntries, journal.snapshot().entries)
        journalNode("clear-confirm").performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        journalNode("clear-confirmation").assertDoesNotExist()
        assertJournalRows(resources)
        assertEntries(journal)
        rule.onNodeWithText(resources.getString(R.string.verification_journal_empty))
            .performScrollTo().assertIsDisplayed()
        journalNode("clear").performScrollTo().assertIsDisplayed().assertIsNotEnabled()
        // An idle journal can export an empty snapshot.
        journalNode("export").performScrollTo().assertIsDisplayed().assertIsEnabled()
        closeJournal()
        assertEntries(journal)
    }

    private fun requestClear() {
        journalNode("clear").performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        journalNode("clear-confirmation").assertExists()
        journalNode("clear-confirm").performScrollTo().assertIsDisplayed().assertIsEnabled()
        journalNode("clear-cancel").performScrollTo().assertIsDisplayed().assertIsEnabled()
    }

    private fun assertJournalRows(resources: Resources, vararg expected: LocalOutcome) {
        awaitText("verification-journal-count", resources.getString(
            R.string.verification_journal_count, expected.size, expected.size,
        ))
        expected.forEachIndexed { index, outcome ->
            val sequence = index + 1
            val tag = "verification-journal-row-$sequence"
            val label = if (outcome == LocalOutcome.COMPLETED) R.string.verification_journal_completed
            else R.string.verification_journal_failed
            rule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
            journalNode("row-kind-$sequence").performScrollTo().assertIsDisplayed()
                .assert(hasText(resources.getString(R.string.wave25_journal_kind_verify)))
            rule.onNode(hasText(resources.getString(R.string.wave11_journal_entry_title, sequence)) and
                hasAnyAncestor(hasTestTag(tag))).performScrollTo().assertIsDisplayed()
            rule.onNode(hasText(resources.getString(label)) and hasAnyAncestor(hasTestTag(tag)))
                .performScrollTo().assertIsDisplayed()
        }
        journalNode("row-${expected.size + 1}").assertDoesNotExist()
        if (expected.size < 2) journalNode("row-2").assertDoesNotExist()
        if (LocalOutcome.FAILED !in expected) {
            // In English, both the row status and the filter chip use "Failed"; exclude the filter chip.
            rule.onNode(
                hasText(resources.getString(R.string.verification_journal_failed)) and
                    !hasTestTag("verification-journal-filter-FAILED"),
            ).assertDoesNotExist()
        }
    }

    private fun assertEntries(
        journal: InMemoryOperationJournal,
        vararg expected: LocalOutcome,
    ): List<OperationJournalEntry> {
        rule.waitForIdle()
        val entries = journal.snapshot().entries
        assertEquals(expected.toList(), entries.map { it.outcome })
        assertEquals(expected.indices.map { it + 1L }, entries.map { it.sequence })
        assertTrue(entries.all { it.kind == OperationKind.VERIFY })
        return entries
    }

    private fun openJournal() {
        rule.onNodeWithTag("open-verification-journal")
            .performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        awaitTag("verification-journal-dialog")
    }

    private fun closeJournal() {
        journalNode("close").assertIsDisplayed().assertIsEnabled().performClick()
        journalNode("dialog").assertDoesNotExist()
    }

    private fun pick(suffix: String, uri: Uri) {
        val count = Intents.getIntents().count(picker::matches) + 1
        val response = Intent().setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        Intents.intending(picker).respondWith(ActivityResult(Activity.RESULT_OK, response))
        offline(suffix).performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        rule.waitUntil(timeoutMillis = TIMEOUT) { Intents.getIntents().count(picker::matches) >= count }
        val requests = Intents.getIntents().filter(picker::matches)
        assertEquals(count, requests.size)
        val request = requests.last()
        assertTrue(request.hasCategory(Intent.CATEGORY_OPENABLE))
        assertTrue(request.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
        assertEquals(listOf("*/*"), request.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)?.toList())
    }

    private fun awaitTag(tag: String) = rule.waitUntil(timeoutMillis = TIMEOUT) {
        rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }

    private fun awaitText(tag: String, text: String) {
        rule.waitUntil(timeoutMillis = TIMEOUT) {
            rule.onAllNodes(hasTestTag(tag) and hasText(text)).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().assertTextEquals(text)
    }

    private fun offline(suffix: String) = rule.onNodeWithTag("offline-verification-$suffix")
    private fun journalNode(suffix: String) = rule.onNodeWithTag("verification-journal-$suffix")

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command),
    ).bufferedReader().use { it.readText() }

    private fun withCleanup(cleanup: () -> Unit, block: () -> Unit) {
        var primary: Throwable? = null
        try {
            block()
        } catch (failure: Throwable) {
            primary = failure
            throw failure
        } finally {
            try {
                cleanup()
            } catch (failure: Throwable) {
                if (primary == null) throw failure
                primary.addSuppressed(failure)
            }
        }
    }

    private class Documents(context: Context) : Closeable {
        private val resolver = context.contentResolver
        private val owned = mutableListOf<Uri>()

        fun create(name: String, mime: String, bytes: ByteArray): Uri {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "wave36-${UUID.randomUUID()}-$name")
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = checkNotNull(resolver.insert(collection, values))
            owned.add(uri)
            checkNotNull(resolver.openOutputStream(uri, "w")).use { it.write(bytes) }
            return uri
        }

        override fun close() {
            val failures = owned.mapNotNull { uri ->
                runCatching {
                    val args = Bundle().apply {
                        putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                    }
                    when (resolver.delete(uri, args)) {
                        0 -> checkNotNull(
                            resolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), args, null),
                        ) { "Cannot verify cleanup of $uri" }.use { cursor ->
                            check(!cursor.moveToFirst()) { "Temporary document still exists: $uri" }
                        }
                        1 -> Unit
                        else -> error("Unexpected deletion count for $uri")
                    }
                }.exceptionOrNull()
            }
            if (failures.isNotEmpty()) {
                val error = IllegalStateException("Failed to remove owned Wave36 documents")
                failures.forEach { error.addSuppressed(it) }
                throw error
            }
        }
    }

    private fun detachedCms(content: ByteArray): ByteArray {
        val provider = BouncyCastleProvider()
        val bytes = instrumentation.context.assets.open("synthetic-identity.p12.b64")
            .bufferedReader().use { Base64.decode(it.readText(), Base64.DEFAULT) }
        val store = KeyStore.getInstance("PKCS12", provider)
        val password = PASSPHRASE.toCharArray()
        try {
            bytes.inputStream().use { store.load(it, password) }
            val alias = store.aliases().toList().single { store.isKeyEntry(it) }
            val key = store.getKey(alias, password) as PrivateKey
            val certificate = store.getCertificate(alias) as X509Certificate
            val builder = JcaSignerInfoGeneratorBuilder(
                JcaDigestCalculatorProviderBuilder().setProvider(provider).build(),
            ).setSignedAttributeGenerator(CMSAttributeTableGenerator { parameters ->
                val type = parameters[CMSAttributeTableGenerator.CONTENT_TYPE] as ASN1ObjectIdentifier
                val digest = parameters[CMSAttributeTableGenerator.DIGEST] as ByteArray
                val attributes = Hashtable<ASN1ObjectIdentifier, Attribute>()
                attributes[CMSAttributes.contentType] = Attribute(CMSAttributes.contentType, DERSet(type))
                attributes[CMSAttributes.messageDigest] =
                    Attribute(CMSAttributes.messageDigest, DERSet(DEROctetString(digest)))
                AttributeTable(attributes)
            })
            val generator = CMSSignedDataGenerator()
            generator.addSignerInfoGenerator(
                builder.build(JcaContentSignerBuilder("SHA256withRSA").setProvider(provider).build(key), certificate),
            )
            generator.addCertificates(JcaCertStore(listOf(certificate)))
            // Fixed test key, fixed content, only contentType/messageDigest, no current signing time.
            return generator.generate(CMSProcessableByteArray(content), false).getEncoded(ASN1Encoding.DER)
        } finally {
            bytes.fill(0)
            password.fill('\u0000')
        }
    }

    private companion object {
        const val TIMEOUT = 30_000L
        const val PASSPHRASE = "test-password-123"
    }
}
