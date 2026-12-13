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
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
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
import dev.junta.firmamobile.history.OperationKind
import dev.junta.firmamobile.ui.history.JOURNAL_EXPORT_FILENAME
import java.io.Closeable
import java.time.Instant
import java.util.UUID
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real Home, journal controller and ContentResolver writer; only the DocumentsUI result is stubbed. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave28JournalExportRecoveryOfflineE2eInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val picker = hasAction(Intent.ACTION_CREATE_DOCUMENT)

    @Test
    fun nonEmptyTargetRefusalCancellationAndRetryAtBothSystemFontScales() {
        val context = instrumentation.targetContext
        val original = shell("settings get system font_scale").trim()
        val originalScale = context.resources.configuration.fontScale
        check(original == "null" || original.toFloatOrNull()?.isFinite() == true)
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
                if (original == "null") "settings delete system font_scale"
                else "settings put system font_scale $original",
            )
            assertEquals(original, shell("settings get system font_scale").trim())
            rule.waitUntil(timeoutMillis = TIMEOUT) {
                context.resources.configuration.fontScale == originalScale
            }
        }
    }

    private fun exercise(scale: Float) {
        Documents(instrumentation.targetContext).use { documents ->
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
                        val field = MainActivity::class.java.getDeclaredField("verificationJournal")
                        field.isAccessible = true
                        journal = field.get(activity) as InMemoryOperationJournal
                    }
                    try {
                        scenario.onActivity { seed(journal) }
                        rule.waitUntil(timeoutMillis = TIMEOUT) {
                            rule.onAllNodesWithTag("shell-tab-Documents").fetchSemanticsNodes().size == 1
                        }
                        rule.onNodeWithTag("shell-tab-Documents").performClick()
                        openJournal()
                        journey(resources, journal, documents)
                    } finally {
                        scenario.onActivity { journal.clear() }
                    }
                }
            } finally {
                Intents.release()
            }
        }
    }

    private fun seed(journal: InMemoryOperationJournal) {
        assertTrue(journal.snapshot().entries.isEmpty())
        journal.append(OperationKind.VERIFY, LocalOutcome.FAILED, Instant.parse("2026-10-25T08:00:00Z"))
        journal.append(OperationKind.SIGN, LocalOutcome.COMPLETED, Instant.parse("2026-10-25T08:01:00Z"))
        journal.append(OperationKind.COUNTERSIGN, LocalOutcome.COMPLETED, Instant.parse("2026-10-25T08:02:00Z"))
    }

    private fun openJournal() {
        val tag = "open-verification-journal"
        rule.waitUntil(timeoutMillis = TIMEOUT) {
            rule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        node("dialog").assertIsDisplayed()
        node("export-status").assertDoesNotExist()
    }

    private fun journey(resources: Resources, journal: InMemoryOperationJournal, documents: Documents) {
        val existing = documents.create("occupied", SENTINEL.toByteArray(Charsets.UTF_8))
        val empty = documents.create("retry", byteArrayOf())
        val before = journal.snapshot().entries
        val sentinel = documents.read(existing)
        assertArrayEquals(SENTINEL.toByteArray(Charsets.UTF_8), sentinel)
        assertArrayEquals(byteArrayOf(), documents.read(empty))
        assertJournal(resources)

        pick(existing, 1)
        awaitStatus(resources, R.string.verification_journal_export_failed)
        assertArrayEquals(sentinel, documents.read(existing))
        assertArrayEquals(byteArrayOf(), documents.read(empty))
        assertEquals(before, journal.snapshot().entries)
        assertJournal(resources)

        pick(null, 2)
        awaitStatus(resources, R.string.verification_journal_export_cancelled)
        assertArrayEquals(sentinel, documents.read(existing))
        assertArrayEquals(byteArrayOf(), documents.read(empty))
        assertEquals(before, journal.snapshot().entries)
        assertJournal(resources)

        pick(empty, 3)
        awaitStatus(resources, R.string.verification_journal_exported)
        assertArrayEquals(sentinel, documents.read(existing))
        val actual = documents.read(empty)
        assertArrayEquals(EXPECTED.toByteArray(Charsets.UTF_8), actual)
        val parsed = JSONObject(actual.toString(Charsets.UTF_8))
        assertEquals(1, parsed.getInt("schemaVersion"))
        assertEquals(3, parsed.getJSONArray("entries").length())
        assertEquals(before, journal.snapshot().entries)
        assertJournal(resources)

        node("close").assertIsDisplayed().assertIsEnabled().performClick()
        node("dialog").assertDoesNotExist()
        openJournal()
        assertJournal(resources)
        node("export").performScrollTo().assertIsDisplayed().assertIsEnabled()
        node("close").assertIsDisplayed().performClick()
        node("dialog").assertDoesNotExist()
        assertEquals(before, journal.snapshot().entries)
        assertEquals(3, Intents.getIntents().count(picker::matches))
    }

    private fun pick(uri: Uri?, count: Int) {
        val result = if (uri == null) {
            ActivityResult(Activity.RESULT_CANCELED, null)
        } else {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            ActivityResult(Activity.RESULT_OK, Intent().setData(uri).addFlags(flags))
        }
        Intents.intending(picker).respondWith(result)
        node("export").performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        rule.waitUntil(timeoutMillis = TIMEOUT) { Intents.getIntents().count(picker::matches) >= count }
        val requests = Intents.getIntents().filter(picker::matches)
        assertEquals(count, requests.size)
        val request = requests.last()
        assertEquals("application/json", request.type)
        assertEquals(JOURNAL_EXPORT_FILENAME, request.getStringExtra(Intent.EXTRA_TITLE))
        assertTrue(request.hasCategory(Intent.CATEGORY_OPENABLE))
        assertTrue(request.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
    }

    private fun awaitStatus(resources: Resources, label: Int) {
        val expected = resources.getString(label)
        val matcher = hasTestTag("verification-journal-export-status") and hasText(expected)
        rule.waitUntil(timeoutMillis = TIMEOUT) {
            rule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
        }
        node("export-status").performScrollTo().assertIsDisplayed().assertTextEquals(expected)
        node("export").performScrollTo().assertIsDisplayed().assertIsEnabled()
        node("clear").performScrollTo().assertIsEnabled()
        listOf(
            R.string.verification_journal_choosing,
            R.string.verification_journal_writing,
            R.string.verification_journal_export_failed,
            R.string.verification_journal_export_cancelled,
            R.string.verification_journal_exported,
        ).filter { it != label }.forEach {
            rule.onNodeWithText(resources.getString(it), useUnmergedTree = true).assertDoesNotExist()
        }
    }

    private fun assertJournal(resources: Resources) {
        node("count").performScrollTo().assertIsDisplayed()
            .assertTextEquals(resources.getString(R.string.verification_journal_count, 3, 3))
        val labels = listOf(
            R.string.wave25_journal_kind_verify,
            R.string.wave25_journal_kind_sign,
            R.string.wave25_journal_kind_countersign,
        )
        labels.forEachIndexed { index, label ->
            rule.onNodeWithTag("verification-journal-row-kind-${index + 1}", useUnmergedTree = true)
                .performScrollTo().assertIsDisplayed()
                .assertTextEquals(resources.getString(label))
        }
        node("row-4").assertDoesNotExist()
    }

    private fun node(suffix: String) = rule.onNodeWithTag("verification-journal-$suffix")

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command),
    ).bufferedReader().use { it.readText() }

    private class Documents(context: Context) : Closeable {
        private val resolver = context.contentResolver
        private val owned = mutableListOf<Uri>()

        fun create(label: String, bytes: ByteArray): Uri {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "wave28-$label-${UUID.randomUUID()}.json")
                put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = checkNotNull(resolver.insert(collection, values))
            owned.add(uri)
            checkNotNull(resolver.openOutputStream(uri, "w")).use { it.write(bytes) }
            return uri
        }

        fun read(uri: Uri): ByteArray = checkNotNull(resolver.openInputStream(uri)).use { it.readBytes() }

        override fun close() {
            val failures = owned.mapNotNull { uri ->
                runCatching {
                    val args = Bundle().apply {
                        putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                    }
                    when (resolver.delete(uri, args)) {
                        0 -> checkNotNull(
                            resolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), args, null),
                        ).use { cursor -> check(!cursor.moveToFirst()) { "Temporary fixture still exists" } }
                        1 -> Unit
                        else -> error("Unexpected deletion count")
                    }
                }.exceptionOrNull()
            }
            if (failures.isNotEmpty()) {
                val error = IllegalStateException("Failed to remove owned Wave28 documents")
                failures.forEach { error.addSuppressed(it) }
                throw error
            }
        }
    }

    private companion object {
        const val TIMEOUT = 30_000L
        const val SENTINEL = "wave28-existing-content-must-not-change"
        const val EXPECTED = "{\"schemaVersion\":1,\"entries\":[" +
            "{\"sequence\":1,\"occurredAt\":\"2026-10-25T08:00:00Z\",\"kind\":\"VERIFY\",\"outcome\":\"FAILED\"}," +
            "{\"sequence\":2,\"occurredAt\":\"2026-10-25T08:01:00Z\",\"kind\":\"SIGN\",\"outcome\":\"COMPLETED\"}," +
            "{\"sequence\":3,\"occurredAt\":\"2026-10-25T08:02:00Z\",\"kind\":\"COUNTERSIGN\"," +
            "\"outcome\":\"COMPLETED\"}]}\n"
    }
}
