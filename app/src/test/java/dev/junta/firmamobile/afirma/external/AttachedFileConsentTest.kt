package dev.junta.firmamobile.afirma.external

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Looper
import org.robolectric.Shadows.shadowOf
import android.view.View
import org.robolectric.shadows.ShadowDialog
import org.robolectric.util.ReflectionHelpers
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentController
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPhase
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPrompt
import dev.junta.firmamobile.afirma.servlet.AfirmaDeliveryResult
import dev.junta.firmamobile.afirma.servlet.AfirmaResultTransport
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveOutcome
import dev.junta.firmamobile.afirma.servlet.AfirmaServletInvocationParser
import dev.junta.firmamobile.afirma.servlet.AfirmaServletParseResult
import dev.junta.firmamobile.afirma.servlet.FileStep
import dev.junta.firmamobile.afirma.servlet.InputStep
import dev.junta.firmamobile.afirma.servlet.SyntheticFileRequest
import dev.junta.firmamobile.afirma.servlet.generalClockFor
import dev.junta.firmamobile.afirma.servlet.localRequest
import dev.junta.firmamobile.afirma.servlet.nativeOperation
import dev.junta.firmamobile.browser.BrowserExternalReturnLease
import dev.junta.firmamobile.signing.XsigCryptographicStatus
import dev.junta.firmamobile.signing.XsigVerifier
import dev.junta.firmamobile.signing.nonExportableSyntheticIdentity
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@Config(qualifiers = "es-w320dp-h600dp-port")
class AttachedFileConsentTest {
    @get:Rule val rule = createComposeRule()

    @Test fun twoLocalPickersAreInertUntilFreshReviewAndKeepingTheVerifiedCopyNeverUploads() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fixture = Flow(context)
        val registry = fixture.registry
        FixtureDocuments(context).use { files ->
            try {
                present(fixture)
                body("Antes de leerlo")
                press()
                assertEquals(Intent.ACTION_OPEN_DOCUMENT, registry.intent?.action)
                val first = registry.code
                rule.runOnIdle { fixture.deliver(files.inputUri) }
                body("No se enviará el nombre")
                assertEquals(0, files.reads.get())
                press()
                awaitReview(fixture, files)
                assertEquals(1, files.reads.get())
                listOf("Facturae 3.2.2", "NIF: SYNSELL01", "NIF: SYNBUY002", "106.00 EUR", "SYN000003").forEach(::body)
                assertNull(fixture.wire)
                press()
                rule.waitUntil(15_000) {
                    shadowOf(Looper.getMainLooper()).idle()
                    fixture.outputStep() is FileStep.ChooseTarget || fixture.ended()
                }
                assertTrue("Signing must reach destination selection", fixture.outputStep() is FileStep.ChooseTarget)
                body("Firma.xsig")
                press()
                assertEquals(Intent.ACTION_CREATE_DOCUMENT, registry.intent?.action)
                rule.runOnIdle {
                    registry.dispatchResult(first, Activity.RESULT_CANCELED, null)
                    assertTrue(fixture.outputStep() is FileStep.Picking)
                    fixture.deliver(files.outputUri)
                }
                assertEquals(0, files.writes.get())
                assertNull(fixture.wire)
                body("archivo vacío")
                press()
                rule.waitUntil(15_000) {
                    shadowOf(Looper.getMainLooper()).idle()
                    fixture.outputStep() is FileStep.Reply || fixture.ended()
                }
                assertEquals(AfirmaSaveOutcome.SAVED, (fixture.outputStep() as FileStep.Reply).outcome)
                assertEquals(1, files.writes.get())
                assertEquals(1, files.checks.get())
                body("Copia guardada")
                body("puede incluir todo el documento")
                assertNull(fixture.wire)
                assertEquals(XsigCryptographicStatus.VERIFIED,
                    XsigVerifier.verify(files.output.readBytes(), null).cryptographicStatus)
                press("afirma-file-secondary")
                rule.waitUntil(10_000) { fixture.ended() }
                body("No se ha enviado ninguna respuesta")
                assertNull(fixture.wire)
                assertTrue(context.contentResolver.persistedUriPermissions.isEmpty())
            } finally { rule.runOnIdle { fixture.close() } }
        }
    }

    @Test fun localSignWithoutSavingRequiresExplicitFullDocumentDisclosureBeforeItsOnlyReply() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fixture = Flow(context, saving = false)
        FixtureDocuments(context).use { files ->
            try {
                present(fixture)
                press()
                rule.runOnIdle { fixture.deliver(files.inputUri) }
                press()
                awaitReview(fixture, files)
                body("puede incluir todo el documento")
                rule.onNodeWithText("Firmar y enviar").assertIsDisplayed()
                assertNull(fixture.wire)
                press()
                rule.waitUntil(15_000) {
                    shadowOf(Looper.getMainLooper()).idle()
                    fixture.ended()
                }
                assertEquals(2, checkNotNull(fixture.wire).split('|').size)
                body("recibió la respuesta")
                assertEquals(0, files.writes.get())
            } finally { rule.runOnIdle { fixture.close() } }
        }
    }

    @Test fun decliningThePickerIsNotPermissionToReportCancellation() {
        val fixture = Flow(ApplicationProvider.getApplicationContext())
        try {
            present(fixture)
            press()
            rule.runOnIdle { fixture.deliver(null) }
            body("Has cancelado la selección")
            body("No incluye el documento")
            assertNull(fixture.wire)
            press()
            rule.waitUntil(10_000) { fixture.ended() }
            body("recibió la respuesta")
            assertEquals("CANCEL", fixture.wire)
        } finally { rule.runOnIdle { fixture.close() } }
    }

    private fun awaitReview(f: Flow, files: FixtureDocuments) {
        rule.waitUntil(10_000) {
            shadowOf(Looper.getMainLooper()).idle()
            f.prompt.value?.fileInput?.step?.value !is InputStep.Reading
        }
        val state = f.prompt.value
        val phase = state?.fileInput?.step?.value
        val stopped = (phase as? InputStep.Stopped)?.reason
        assertTrue("Review not ready: stage=" + phase?.javaClass?.simpleName + ", reason=" + stopped +
            ", problem=" + state?.problem + ", reads=" + files.reads.get(), state?.canConfirm == true)
    }

    private fun present(f: Flow) {
        rule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, 1.8f),
                LocalActivityResultRegistryOwner provides f.registry,
                LocalAfirmaFileDeparture provides f.departure,
            ) {
                JuntaFirmaTheme {
                    f.prompt.value?.let { prompt ->
                        FileAwareConsentDialog(
                            prompt, onConfirm = { f.controller.confirm(prompt.token) }, onUnlock = {},
                            onCancel = { f.controller.cancel(prompt.token) },
                            onDismiss = { f.controller.dismiss(prompt.token) },
                        )
                    }
                }
            }
        }
        rule.runOnIdle { f.offer() }
    }

    private fun press(tag: String = "afirma-file-primary") {
        // Robolectric has no system window manager. Model the actual dialog view's focus as the
        // existing external owner integration tests do, without bypassing the click guard.
        rule.runOnIdle {
            val dialog = checkNotNull(ShadowDialog.getLatestDialog())
            check(dialog.isShowing)
            val decor = checkNotNull(dialog.window).decorView
            val info = ReflectionHelpers.getField<Any>(decor, "mAttachInfo")
            ReflectionHelpers.setField(info, "mWindowVisibility", View.VISIBLE)
            ReflectionHelpers.setField(info, "mHasWindowFocus", true)
            decor.dispatchWindowFocusChanged(true)
            dialog.onWindowFocusChanged(true)
        }
        rule.mainClock.advanceTimeBy(800)
        rule.onNodeWithTag(tag).assertIsDisplayed().assertIsEnabled().performClick()
        rule.waitForIdle()
    }

    private fun body(text: String) {
        rule.onNodeWithText(text, substring = true).performScrollTo().assertIsDisplayed()
    }

    private class Flow(context: Context, private val saving: Boolean = true) {
        val registry = Registry(context)
        val prompt = mutableStateOf<AfirmaConsentPrompt?>(null)
        private val key = nonExportableSyntheticIdentity()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private val lease = BrowserExternalReturnLease<String> { 42L }
        private val page = SyntheticFileRequest.PAGE
        var wire: String? = null
        val controller = AfirmaConsentController<String>(
            scope, { candidate, epoch -> candidate == page && epoch == 7L },
            { key.identity }, { true }, { prompt.value = it }, { 1L },
        )
        val departure = AfirmaFileDeparture { action ->
            val ticket = lease.begin(page, 7L)
            action()
            val finish: () -> Unit = { lease.finish(ticket) }
            finish
        }

        fun offer() {
            val parsed = AfirmaServletInvocationParser.parse(localRequest(saving), page, true)
            val request = (parsed as AfirmaServletParseResult.Accepted).invocation
            val op = nativeOperation(request, AfirmaResultTransport { endpoint, session, result ->
                check(endpoint.toString() == "https://storage.example:9443/store" && session == "TestSession")
                check(wire == null)
                wire = result
                AfirmaDeliveryResult.ACKNOWLEDGED
            }, generalClockFor(key.identity))
            check(controller.offer(page, 7L, op))
        }

        fun deliver(uri: Uri?) {
            controller.onBackground(lease.markDeparture(page, 7L))
            val result = uri?.let { Intent().setData(it).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            check(registry.dispatchResult(registry.code, if (uri == null) Activity.RESULT_CANCELED
                else Activity.RESULT_OK, result))
            controller.onForeground(lease.consume(page, 7L))
        }

        fun outputStep() = prompt.value?.fileTransfer?.step?.value
        fun ended() = prompt.value?.phase == AfirmaConsentPhase.FINISHED
        fun close() { controller.close(); scope.cancel() }
    }

    private class Registry(private val context: Context) : ActivityResultRegistry(), ActivityResultRegistryOwner {
        override val activityResultRegistry get() = this
        var code = 0
        var intent: Intent? = null
        override fun <I, O> onLaunch(
            requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?,
        ) {
            code = requestCode
            intent = contract.createIntent(context, input)
        }
    }
}
