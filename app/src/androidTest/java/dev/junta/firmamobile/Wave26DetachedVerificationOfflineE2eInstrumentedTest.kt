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
import dev.junta.firmamobile.history.OperationJournalJson
import dev.junta.firmamobile.history.OperationKind
import java.io.Closeable
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.Hashtable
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

/** The real home, SAF reader, CMS verifier and session journal; only DocumentsUI is stubbed. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave26DetachedVerificationOfflineE2eInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val picker = hasAction(Intent.ACTION_OPEN_DOCUMENT)

    @Test
    fun detachedMismatchAndRecoveryAtNormalAndLargeSystemFontScales() {
        val context = instrumentation.targetContext
        val initial = shell("settings get system font_scale").trim()
        val initialScale = context.resources.configuration.fontScale
        check(initial == "null" || initial.toFloatOrNull()?.isFinite() == true)
        try {
            for (scale in listOf(1f, 2f)) {
                shell("settings put system font_scale $scale")
                assertEquals(scale, shell("settings get system font_scale").trim().toFloat(), 0f)
                rule.waitUntil(timeoutMillis = TIMEOUT) {
                    context.resources.configuration.fontScale == scale
                }
                exercise(scale)
            }
        } finally {
            shell(
                if (initial == "null") "settings delete system font_scale"
                else "settings put system font_scale $initial",
            )
            val restored = shell("settings get system font_scale").trim()
            if (initial == "null") assertEquals("null", restored)
            else assertEquals(initial.toFloat(), restored.toFloat(), 0f)
            rule.waitUntil(timeoutMillis = TIMEOUT) {
                context.resources.configuration.fontScale == initialScale
            }
        }
    }

    private fun exercise(scale: Float) {
        val original = ORIGINAL.toByteArray(Charsets.UTF_8)
        val wrong = WRONG.toByteArray(Charsets.UTF_8)
        assertEquals(original.size, wrong.size)
        Documents(instrumentation.targetContext).use { documents ->
            val signature = detachedCms(original)
            val cms = documents.create("wave26-private-signature.csig", "application/octet-stream", signature)
            val mismatch = documents.create("wave26-private-wrong.bin", "application/octet-stream", wrong)
            val correct = documents.create("wave26-private-original.bin", "application/octet-stream", original)
            Intents.init()
            try {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    lateinit var resources: Resources
                    lateinit var journal: InMemoryOperationJournal
                    rule.waitUntil(timeoutMillis = TIMEOUT) {
                        var matches = false
                        scenario.onActivity { matches = it.resources.configuration.fontScale == scale }
                        matches
                    }
                    scenario.onActivity { activity ->
                        resources = activity.resources
                        // Read the real Activity-owned journal, never replace it or mutate its entries.
                        val field = MainActivity::class.java.getDeclaredField("verificationJournal")
                        field.isAccessible = true
                        journal = field.get(activity) as InMemoryOperationJournal
                    }
                    awaitTag("shell-tab-Documents")
                    rule.onNodeWithTag("shell-tab-Documents").performClick()
                    awaitTag("open-offline-verification")
                    rule.onNodeWithTag("open-offline-verification")
                        .performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
                    offline("verify").assertIsNotEnabled()
                    assertTrue(journal.snapshot().entries.isEmpty())
                    journey(resources, journal, cms, mismatch, correct)
                    inspectJournal(resources, journal)
                }
            } finally {
                Intents.release()
            }
        }
    }

    private fun journey(
        resources: Resources,
        journal: InMemoryOperationJournal,
        cms: Uri,
        mismatch: Uri,
        correct: Uri,
    ) {
        pick("pick-cms", cms, 1)
        awaitStage(resources, R.string.wave20_offline_ready)
        offline("verify").assertIsEnabled().performClick()
        awaitVerdict(resources, R.string.offline_verification_detached_required)
        awaitStage(resources, R.string.wave20_offline_need_original)
        assertOutcomes(journal, LocalOutcome.FAILED)

        pick("pick-original", mismatch, 2)
        awaitStage(resources, R.string.wave20_offline_ready)
        offline("result").assertDoesNotExist()
        assertOutcomes(journal, LocalOutcome.FAILED)
        offline("verify").assertIsEnabled().performClick()
        awaitVerdict(resources, R.string.signature_verification_invalid)
        rule.onNodeWithText(resources.getString(R.string.offline_verification_verified)).assertDoesNotExist()
        rule.onNodeWithText(resources.getString(R.string.offline_verification_signer_count, 1)).assertDoesNotExist()
        assertOutcomes(journal, LocalOutcome.FAILED, LocalOutcome.FAILED)

        pick("pick-original", correct, 3)
        awaitStage(resources, R.string.wave20_offline_ready)
        offline("result").assertDoesNotExist()
        assertOutcomes(journal, LocalOutcome.FAILED, LocalOutcome.FAILED)
        offline("verify").assertIsEnabled().performClick()
        awaitVerdict(resources, R.string.offline_verification_verified)
        rule.onNodeWithText(resources.getString(R.string.offline_verification_signer_count, 1))
            .performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(resources.getString(R.string.signature_verification_scope)).assertExists()
        rule.onNodeWithText(resources.getString(R.string.signature_verification_invalid)).assertDoesNotExist()
        assertOutcomes(journal, LocalOutcome.FAILED, LocalOutcome.FAILED, LocalOutcome.COMPLETED)
        offline("close").assertIsDisplayed().performClick()
        offline("dialog").assertDoesNotExist()
        assertEquals(3, Intents.getIntents().count(picker::matches))
    }

    private fun pick(suffix: String, uri: Uri, count: Int) {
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

    private fun awaitStage(resources: Resources, label: Int) {
        val text = resources.getString(label)
        rule.waitUntil(timeoutMillis = TIMEOUT) {
            rule.onAllNodes(hasTestTag("offline-verification-stage") and hasText(text))
                .fetchSemanticsNodes().isNotEmpty()
        }
        offline("stage").performScrollTo().assertTextEquals(text)
    }

    private fun awaitVerdict(resources: Resources, label: Int) {
        val text = resources.getString(label)
        rule.waitUntil(timeoutMillis = TIMEOUT) {
            rule.onAllNodes(hasTestTag("offline-verification-result") and hasText(text))
                .fetchSemanticsNodes().isNotEmpty()
        }
        offline("result").performScrollTo().assertIsDisplayed().assertTextEquals(text)
    }

    private fun assertOutcomes(journal: InMemoryOperationJournal, vararg expected: LocalOutcome) {
        rule.waitForIdle()
        val entries = journal.snapshot().entries
        assertEquals(expected.toList(), entries.map { it.outcome })
        assertEquals(expected.indices.map { it + 1L }, entries.map { it.sequence })
        assertTrue(entries.all { it.kind == OperationKind.VERIFY })
    }

    private fun inspectJournal(resources: Resources, journal: InMemoryOperationJournal) {
        val expected = listOf(LocalOutcome.FAILED, LocalOutcome.FAILED, LocalOutcome.COMPLETED)
        assertOutcomes(journal, *expected.toTypedArray())
        rule.onNodeWithTag("open-verification-journal")
            .performScrollTo().assertIsDisplayed().performClick()
        awaitTag("verification-journal-dialog")
        rule.onNodeWithTag("verification-journal-count").performScrollTo()
            .assertTextEquals(resources.getString(R.string.verification_journal_count, 3, 3))
        expected.forEachIndexed { index, outcome ->
            val tag = "verification-journal-row-${index + 1}"
            val label = if (outcome == LocalOutcome.COMPLETED) R.string.verification_journal_completed
            else R.string.verification_journal_failed
            rule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
            rule.onNode(hasText(resources.getString(label)) and hasAnyAncestor(hasTestTag(tag)))
                .performScrollTo().assertIsDisplayed()
        }
        rule.onNodeWithTag("verification-journal-row-4").assertDoesNotExist()
        listOf("wave26-private", ORIGINAL, WRONG, PASSPHRASE, "content://").forEach { canary ->
            rule.onNodeWithText(canary, substring = true, useUnmergedTree = true).assertDoesNotExist()
        }
        // Exact wire allowlist, independently assembled; no filenames, URI, digest, key or payload fields.
        val snapshot = journal.snapshot()
        val wireEntries = snapshot.entries.mapIndexed { index, entry ->
            """{"sequence":${index + 1},"occurredAt":"${entry.occurredAt}","kind":"VERIFY",""" +
                """"outcome":"${expected[index]}"}"""
        }.joinToString(",")
        val wire = """{"schemaVersion":1,"entries":[$wireEntries]}""" + "\n"
        assertEquals(wire, OperationJournalJson.toUtf8(snapshot).toString(Charsets.UTF_8))
        rule.onNodeWithTag("verification-journal-close").assertIsDisplayed().performClick()
        rule.onNodeWithTag("verification-journal-dialog").assertDoesNotExist()
        assertOutcomes(journal, *expected.toTypedArray())
    }

    private fun awaitTag(tag: String) = rule.waitUntil(timeoutMillis = TIMEOUT) {
        rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }

    private fun offline(suffix: String) = rule.onNodeWithTag("offline-verification-$suffix")

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command),
    ).bufferedReader().use { it.readText() }

    private class Documents(context: Context) : Closeable {
        private val resolver = context.contentResolver
        private val owned = mutableListOf<Uri>()

        fun create(name: String, mime: String, bytes: ByteArray): Uri {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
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
                val error = IllegalStateException("Failed to remove owned Wave26 documents")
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
        const val ORIGINAL = "wave26-private-payload-A"
        const val WRONG = "wave26-private-payload-B"
        const val PASSPHRASE = "test-password-123"
    }
}
