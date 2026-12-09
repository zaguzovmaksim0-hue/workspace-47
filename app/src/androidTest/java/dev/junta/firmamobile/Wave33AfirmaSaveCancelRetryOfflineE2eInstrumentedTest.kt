package dev.junta.firmamobile

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.afirma.servlet.AfirmaDeliveryResult
import dev.junta.firmamobile.afirma.servlet.AfirmaResultTransport
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveDetails
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveInvocation
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveOutcome
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveProtocol
import dev.junta.firmamobile.ui.AfirmaSaveDestination
import dev.junta.firmamobile.ui.AfirmaSaveDocumentContract
import dev.junta.firmamobile.ui.ContentResolverSaveDestination
import dev.junta.firmamobile.ui.NativeAfirmaSaveDialog
import dev.junta.firmamobile.ui.NativeAfirmaSaveFlow
import dev.junta.firmamobile.ui.SavePhase
import dev.junta.firmamobile.ui.SavePickerLedger
import java.io.ByteArrayOutputStream
import java.net.URI
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave33AfirmaSaveCancelRetryOfflineE2eInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext

    @Test fun portalSaveCancelThenCleanRetryWritesExactBytesAtBothSystemFontScales() {
        val original = shell("settings get system font_scale").trim()
        val originalScale = context.resources.configuration.fontScale
        check(original == "null" || original.toFloatOrNull()?.isFinite() == true)
        withCleanup({
            shell(if (original == "null") "settings delete system font_scale"
                else "settings put system font_scale $original")
            assertEquals(original, shell("settings get system font_scale").trim())
            waitForFontScale(originalScale)
        }) {
            for (scale in listOf(1f, 2f)) {
                shell("settings put system font_scale $scale")
                assertEquals(scale, shell("settings get system font_scale").trim().toFloat(), 0f)
                waitForFontScale(scale)
                exercise(scale)
            }
        }
    }

    private fun exercise(scale: Float) {
        val expected = fixturePdf()
        val name = "justificante-${UUID.randomUUID()}.pdf"
        val uri = createDestination(name)
        withCleanup({ deleteDestination(uri) }) {
            checkNotNull(context.contentResolver.openOutputStream(uri, "w")).use { }
            assertArrayEquals(byteArrayOf(), readDestination(uri))
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                var fixture: PortalFixture? = null
                withCleanup({
                    withCleanup({ fixture?.awaitClosed() }) {
                        scenario.onActivity { fixture?.close() }
                    }
                }) {
                    scenario.onActivity { activity ->
                        assertEquals(scale, activity.resources.configuration.fontScale, 0f)
                        fixture = PortalFixture(activity, name, expected)
                        checkNotNull(fixture).render(activity)
                    }
                    val portal = checkNotNull(fixture)
                    exerciseCancel(portal, uri)
                    exerciseRetry(portal, uri, expected, name)
                }
            }
        }
    }

    private fun exerciseCancel(portal: PortalFixture, uri: Uri) {
        launchPicker(portal, 1)
        rule.runOnIdle {
            portal.registry.deliver(null)
            assertEquals(SavePhase.WORKING, portal.flow.pending?.phase)
            assertFalse(portal.ledger.outstanding)
            assertTrue(portal.ledger.busy)
            // A duplicate callback while the first request is completing must be ignored.
            portal.ledger.deliver(uri)
            portal.flow.pickerResult(uri)
            assertEquals(0, portal.opens.get())
            assertTrue(portal.replies.isEmpty())
            assertTrue(portal.releasedSessions.isEmpty())
            portal.allowCompletion()
        }
        awaitRelease(portal, 1)
        assertFinished(R.string.afirma_save_cancelled)
        rule.runOnIdle {
            assertEquals(SavePhase.FINISHED, portal.flow.pending?.phase)
            assertEquals(AfirmaSaveOutcome.CANCELLED, portal.flow.pending?.outcome)
            assertEquals(AfirmaDeliveryResult.HANDED_TO_PAGE, portal.flow.pending?.delivery)
            assertNull(portal.flow.pending?.selectedName)
            assertEquals(listOf(Reply(ENDPOINT, "synthetic-1", "CANCEL")), portal.replies)
            assertEquals(listOf("synthetic-1"), portal.releasedSessions)
            assertEquals(1, portal.transportRequests)
            assertEquals(0, portal.lookups.get())
            assertEquals(0, portal.opens.get())
            assertPayloadClosed(portal.requests.single())
            assertLedgerClear(portal)
        }
        assertArrayEquals(byteArrayOf(), readDestination(uri))
        closeDialog(portal, uri)
        rule.runOnIdle {
            assertEquals(1, portal.registry.launches.size)
            assertEquals(1, portal.replies.size)
            assertEquals(1, portal.releaseCount.get())
            assertEquals(0, portal.opens.get())
        }
        assertArrayEquals(byteArrayOf(), readDestination(uri))
    }

    private fun exerciseRetry(portal: PortalFixture, uri: Uri, expected: ByteArray, name: String) {
        launchPicker(portal, 2)
        rule.runOnIdle {
            assertNotEquals(portal.tokens[0], portal.tokens[1])
            assertEquals(1, portal.replies.size)
            assertEquals(1, portal.releaseCount.get())
            portal.registry.deliver(uri)
            assertEquals(SavePhase.WORKING, portal.flow.pending?.phase)
            assertTrue(portal.ledger.busy)
            assertFalse(portal.ledger.outstanding)
            // The write has not begun; duplicate and cancelled callbacks cannot replace its URI.
            portal.ledger.deliver(null)
            portal.flow.pickerResult(null)
            assertEquals(0, portal.opens.get())
            portal.allowCompletion()
        }
        awaitRelease(portal, 2)
        assertFinished(R.string.wave19_save_saved)
        rule.onNodeWithText(context.getString(R.string.wave19_save_saved_name, name))
            .performScrollTo().assertIsDisplayed()
        rule.runOnIdle {
            assertEquals(SavePhase.FINISHED, portal.flow.pending?.phase)
            assertEquals(AfirmaSaveOutcome.SAVED, portal.flow.pending?.outcome)
            assertEquals(AfirmaDeliveryResult.HANDED_TO_PAGE, portal.flow.pending?.delivery)
            assertEquals(name, portal.flow.pending?.selectedName)
            assertEquals(listOf(
                Reply(ENDPOINT, "synthetic-1", "CANCEL"),
                Reply(ENDPOINT, "synthetic-2", "OK"),
            ), portal.replies)
            assertEquals(listOf("synthetic-1", "synthetic-2"), portal.releasedSessions)
            assertEquals(2, portal.transportRequests)
            assertEquals(1, portal.lookups.get())
            assertEquals(1, portal.opens.get())
            portal.requests.forEach(::assertPayloadClosed)
            assertLedgerClear(portal)
        }
        verifyDestination(uri, expected, name)
        closeDialog(portal, uri)
        rule.runOnIdle {
            assertEquals(2, portal.registry.launches.size)
            assertEquals(2, portal.replies.size)
            assertEquals(2, portal.releaseCount.get())
            assertEquals(2, portal.transportRequests)
            assertEquals(1, portal.lookups.get())
            assertEquals(1, portal.opens.get())
        }
        verifyDestination(uri, expected, name)
    }

    private fun launchPicker(portal: PortalFixture, expectedLaunches: Int) {
        rule.onNodeWithTag("synthetic-portal-save").assertIsDisplayed().performClick()
        rule.onNodeWithTag("afirma-save-confirm").assertIsDisplayed().performClick()
        rule.onNodeWithTag("afirma-save-confirm").assertDoesNotExist()
        rule.onNodeWithText(context.getString(R.string.document_download_title)).assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(expectedLaunches, portal.registry.launches.size)
            val launch = checkNotNull(portal.registry.active)
            assertEquals(Intent.ACTION_CREATE_DOCUMENT, launch.intent.action)
            assertEquals(setOf(Intent.CATEGORY_OPENABLE), launch.intent.categories)
            assertEquals("application/pdf", launch.intent.type)
            assertEquals(portal.name, launch.intent.getStringExtra(Intent.EXTRA_TITLE))
            assertEquals(SavePhase.PICKING, portal.flow.pending?.phase)
            assertTrue(portal.ledger.outstanding)
            assertEquals(portal.tokens.last(), portal.ledger.token)
        }
    }

    private fun awaitRelease(portal: PortalFixture, count: Int) {
        rule.waitUntil(timeoutMillis = TIMEOUT) { portal.releaseCount.get() == count }
        rule.waitForIdle()
    }

    private fun assertFinished(localStatus: Int) {
        val local = context.getString(localStatus)
        val page = context.getString(R.string.afirma_save_handed_to_page)
        assertNotEquals(local, page)
        rule.onNodeWithTag("afirma-save-local-status").performScrollTo().assertTextEquals(local)
        rule.onNodeWithTag("afirma-save-portal-status").performScrollTo().assertTextEquals(page)
        rule.onNodeWithTag("afirma-save-confirm").assertDoesNotExist()
        rule.onNodeWithTag("afirma-save-working").assertDoesNotExist()
        rule.onNodeWithTag("afirma-save-return").assertIsDisplayed()
    }

    private fun closeDialog(portal: PortalFixture, uri: Uri) {
        rule.onNodeWithTag("afirma-save-return").performClick()
        rule.onNodeWithTag("afirma-save-return").assertDoesNotExist()
        rule.onNodeWithTag("afirma-save-local-status").assertDoesNotExist()
        rule.onNodeWithTag("afirma-save-portal-status").assertDoesNotExist()
        rule.onNodeWithText(context.getString(R.string.document_download_title)).assertDoesNotExist()
        rule.onNodeWithTag("synthetic-portal-save").assertIsDisplayed()
        rule.runOnIdle {
            // Stale results after returning to the portal cannot resurrect a released owner.
            portal.ledger.deliver(uri)
            portal.ledger.deliver(null)
            portal.flow.pickerResult(uri)
            assertNull(portal.flow.pending)
            assertFalse(portal.flow.hasPending)
            assertLedgerClear(portal)
        }
    }

    private fun assertLedgerClear(portal: PortalFixture) {
        assertFalse(portal.ledger.busy)
        assertFalse(portal.ledger.outstanding)
        assertFalse(portal.ledger.interrupted)
        assertNull(portal.ledger.token)
        assertNull(portal.ledger.selectedName)
        assertNull(portal.registry.active)
    }

    private fun assertPayloadClosed(request: AfirmaSaveInvocation) {
        assertTrue(runCatching { request.takePayload() }.exceptionOrNull() is IllegalStateException)
    }

    private data class Reply(val endpoint: URI, val session: String, val wire: String)

    private class PortalFixture(
        context: Context,
        val name: String,
        private val payload: ByteArray,
    ) {
        val ledger = SavePickerLedger(mutableStateOf(null))
        val registry = CapturingRegistry(context)
        val opens = AtomicInteger()
        val lookups = AtomicInteger()
        val releaseCount = AtomicInteger()
        val requests = mutableListOf<AfirmaSaveInvocation>()
        val tokens = mutableListOf<String>()
        val replies = mutableListOf<Reply>()
        val releasedSessions = mutableListOf<String>()
        var transportRequests = 0
            private set

        private val job = SupervisorJob()
        private val scope = CoroutineScope(job + Dispatchers.Main.immediate)
        private var gate = CompletableDeferred<Unit>()
        private val realDestination = ContentResolverSaveDestination(context.contentResolver)
        private val destination = object : AfirmaSaveDestination {
            override fun displayName(uri: Uri): String? {
                lookups.incrementAndGet()
                return realDestination.displayName(uri)
            }

            override fun open(uri: Uri): java.io.OutputStream? {
                opens.incrementAndGet()
                return realDestination.open(uri)
            }
        }
        val flow = NativeAfirmaSaveFlow(scope, destination, ledger, { gate.await() }) { true }
        private val launcher = registry.register("wave33-save", AfirmaSaveDocumentContract(), ledger::deliver)

        fun render(activity: ComponentActivity) {
            activity.setContent {
                MaterialTheme {
                    Button(
                        onClick = ::offer,
                        enabled = !flow.hasPending,
                        modifier = Modifier.width(280.dp).height(96.dp).testTag("synthetic-portal-save"),
                    ) { Text("Guardar justificante") }
                    NativeAfirmaSaveDialog(flow) { launcher.launch(it) }
                }
            }
        }

        private fun offer() {
            check(requests.size < 2)
            gate = CompletableDeferred()
            val session = "synthetic-${requests.size + 1}"
            val details = AfirmaSaveDetails.create(ORIGIN, ENDPOINT, mapOf(
                "filename" to name, "exts" to "pdf", "title" to "Justificante de registro",
            ))
            val request = AfirmaSaveInvocation(details, session, ENDPOINT, payload, AfirmaSaveProtocol.LEGACY)
            requests.add(request)
            assertTrue(flow.offer(request, { true }, {
                releasedSessions.add(session)
                releaseCount.incrementAndGet()
            }) {
                transportRequests++
                AfirmaResultTransport { endpoint, id, result ->
                    replies.add(Reply(endpoint, id, result))
                    AfirmaDeliveryResult.HANDED_TO_PAGE
                }
            })
            tokens.add(checkNotNull(flow.pending).token)
        }

        fun allowCompletion() {
            check(gate.complete(Unit))
        }

        fun close() {
            try {
                flow.invalidate()
            } finally {
                try {
                    job.cancel()
                } finally {
                    try {
                        launcher.unregister()
                    } finally {
                        ledger.clear()
                    }
                }
            }
        }

        fun awaitClosed() {
            runBlocking { withTimeout(TIMEOUT) { job.join() } }
        }
    }

    private data class Launch(val code: Int, val intent: Intent)

    private class CapturingRegistry(private val context: Context) : ActivityResultRegistry() {
        val launches = mutableListOf<Launch>()
        var active: Launch? = null
            private set

        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?,
        ) {
            check(active == null)
            val launch = Launch(requestCode, contract.createIntent(context, input))
            launches.add(launch)
            active = launch
        }

        fun deliver(uri: Uri?) {
            val launch = checkNotNull(active)
            active = null
            check(dispatchResult(
                launch.code,
                if (uri == null) Activity.RESULT_CANCELED else Activity.RESULT_OK,
                uri?.let { Intent().setData(it) },
            ))
        }
    }

    private fun createDestination(name: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        return checkNotNull(context.contentResolver.insert(
            MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values,
        ))
    }

    private fun readDestination(uri: Uri): ByteArray =
        checkNotNull(context.contentResolver.openInputStream(uri)).use { it.readBytes() }

    private fun verifyDestination(uri: Uri, expected: ByteArray, name: String) {
        val actual = readDestination(uri)
        assertEquals(expected.size, actual.size)
        assertArrayEquals(expected, actual)
        assertArrayEquals(sha256(expected), sha256(actual))
        assertEquals("application/pdf", context.contentResolver.getType(uri))
        checkNotNull(context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME),
            null, null, null)).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(name, cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)))
        }
    }

    private fun deleteDestination(uri: Uri) {
        val resolver = context.contentResolver
        val deleted = resolver.delete(uri, null, null)
        assertTrue(deleted == 0 || deleted == 1)
        if (deleted == 0) {
            val args = Bundle().apply {
                putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
            }
            checkNotNull(resolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), args, null))
                .use { assertFalse("Temporary document still exists", it.moveToFirst()) }
        }
    }

    private fun fixturePdf(): ByteArray {
        val document = PdfDocument()
        return withCleanup({ document.close() }) {
            val page = document.startPage(PdfDocument.PageInfo.Builder(320, 480, 1).create())
            withCleanup({ document.finishPage(page) }) {
                page.canvas.drawText("Justificante sintetico - sin datos personales", 20f, 40f, Paint())
            }
            ByteArrayOutputStream().use { output ->
                document.writeTo(output)
                output.toByteArray()
            }
        }
    }

    private fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    private fun waitForFontScale(scale: Float) {
        rule.waitUntil(timeoutMillis = TIMEOUT) { context.resources.configuration.fontScale == scale }
    }

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command),
    ).bufferedReader().use { it.readText() }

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

    private companion object {
        const val TIMEOUT = 25_000L
        const val ORIGIN = "https://portal.example.invalid"
        val ENDPOINT: URI = URI("$ORIGIN/storage")
    }
}
