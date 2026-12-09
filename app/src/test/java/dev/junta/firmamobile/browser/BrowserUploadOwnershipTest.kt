package dev.junta.firmamobile.browser

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.webkit.WebChromeClient.FileChooserParams
import android.webkit.WebView
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class BrowserUploadOwnershipTest {
    private val first = Uri.parse("content://documents.example/item/1")
    private val second = Uri.parse("content://documents.example/item/2")

    @Test fun typedFailuresAreDeliveredOnlyForTheCurrentPickerAndCancellationIsSilent() {
        withView { view ->
            val outcomes = mutableListOf<UploadChooserOutcome>()
            val replies = mutableListOf<List<Uri>?>()
            var readable = false
            var pickerAvailable = true
            val chooser = BrowserFileChooser({ 2L }, { it === view }, { readable }, {
                if (!pickerAvailable) throw android.content.ActivityNotFoundException()
            })
            chooser.onOutcome = { owner, outcome ->
                assertEquals(view, owner)
                outcomes += outcome
            }
            fun open(multiple: Boolean = false, mode: Int? = null) {
                chooser.open(view, { replies.add(it?.toList()) }, params(multiple, mode))
            }
            open()
            chooser.deliver(Activity.RESULT_CANCELED, null)
            assertEquals(emptyList<UploadChooserOutcome>(), outcomes)
            open()
            open()
            chooser.deliver(Activity.RESULT_OK, Intent().setData(first))
            assertEquals(
                listOf(UploadChooserOutcome.Busy, UploadChooserOutcome.UnreadableProviderFile),
                outcomes,
            )
            readable = true
            open()
            chooser.deliver(Activity.RESULT_OK, Intent().apply {
                clipData = ClipData.newRawUri("", first).apply { addItem(ClipData.Item(second)) }
            })
            open(mode = FileChooserParams.MODE_SAVE)
            pickerAvailable = false
            open()
            assertEquals(
                listOf(
                    UploadChooserOutcome.Busy, UploadChooserOutcome.UnreadableProviderFile,
                    UploadChooserOutcome.TooManyFiles(1), UploadChooserOutcome.UnsupportedMode,
                    UploadChooserOutcome.PickerUnavailable,
                ),
                outcomes,
            )
            assertEquals(List<List<Uri>?>(6) { null }, replies)
        }
    }

    @Test fun cancellationDuringProviderCheckRepliesOnceAndNeverReturnsTheDocument() {
        withView { view ->
            val replies = mutableListOf<List<Uri>?>()
            lateinit var chooser: BrowserFileChooser
            chooser = BrowserFileChooser({ 2L }, { it === view }, { chooser.cancel(); true }, {})
            chooser.open(view, { replies.add(it?.toList()) }, params(false))
            chooser.deliver(Activity.RESULT_OK, Intent().setData(first))
            chooser.deliver(Activity.RESULT_OK, Intent().setData(first))
            assertEquals(listOf<List<Uri>?>(null), replies)
        }
    }

    @Test fun seededSelectionsBelongOnlyToTheirStillCurrentDocument() {
        val random = Random(940611)
        withView { view ->
            repeat(72) { index ->
                val multiple = random.nextBoolean()
                val changesDocument = index % 3 == 0
                val canceled = index % 11 == 0
                val two = random.nextBoolean()
                var epoch = random.nextLong(1, 10000)
                var opened: Intent? = null
                val replies = mutableListOf<List<Uri>?>()
                val chooser = BrowserFileChooser({ epoch }, { it === view }, {
                    if (changesDocument) epoch++
                    true
                }, { opened = it })
                chooser.open(view, { replies.add(it?.toList()) }, params(multiple))
                val picker = checkNotNull(opened)
                assertEquals(multiple, picker.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
                // Unknown signature extensions must remain selectable from generic SAF providers.
                assertEquals("*/*", picker.type)
                assertNull(picker.getStringArrayExtra(Intent.EXTRA_MIME_TYPES))
                val result = Intent().setData(first)
                if (two) result.clipData = ClipData.newRawUri("", first).apply { addItem(ClipData.Item(second)) }
                chooser.deliver(if (canceled) Activity.RESULT_CANCELED else Activity.RESULT_OK, result)
                chooser.deliver(Activity.RESULT_OK, result)
                val expected = when {
                    canceled || changesDocument || (two && !multiple) -> null
                    two -> listOf(first, second)
                    else -> listOf(first)
                }
                assertEquals("case $index", listOf(expected), replies)
            }
        }
    }

    @Test fun validationReplacementViewChangeAndProviderFailureSettleOnce() {
        withView { view -> repeat(3) { checkValidationTransition(view, it) } }
    }

    @Test fun seededValidationTransitionsIsolateNewPickerOwnership() {
        val random = Random(904)
        withView { view -> repeat(60) { checkValidationTransition(view, random.nextInt(3)) } }
    }

    private fun checkValidationTransition(view: WebView, mode: Int) {
        var current = true
        var firstValidation = true
        val old = mutableListOf<List<Uri>?>()
        val next = mutableListOf<List<Uri>?>()
        lateinit var chooser: BrowserFileChooser
        chooser = BrowserFileChooser({ 2L }, { current && it === view }, {
            if (firstValidation) {
                firstValidation = false
                when (mode) {
                    0 -> {
                        chooser.cancel()
                        chooser.open(view, { next.add(it?.toList()) }, params(false))
                    }
                    1 -> current = false
                    else -> throw IllegalStateException("synthetic provider failure")
                }
            }
            true
        }, {})
        chooser.open(view, { old.add(it?.toList()) }, params(false))
        chooser.deliver(Activity.RESULT_OK, Intent().setData(first))
        assertEquals(listOf<List<Uri>?>(null), old)
        assertEquals(emptyList<List<Uri>?>(), next)
        current = true
        if (mode != 0) chooser.open(view, { next.add(it?.toList()) }, params(false))
        chooser.deliver(Activity.RESULT_OK, Intent().setData(second))
        chooser.deliver(Activity.RESULT_OK, Intent().setData(first))
        chooser.cancel()
        assertEquals(listOf<List<Uri>?>(null), old)
        assertEquals(listOf(listOf(second)), next)
    }

    private fun params(multiple: Boolean, mode: Int? = null) = object : FileChooserParams() {
        override fun getMode(): Int = mode ?: if (multiple) MODE_OPEN_MULTIPLE else MODE_OPEN
        override fun getAcceptTypes() = arrayOf(".pdf,.jpg,.xml,.xsig")
        override fun isCaptureEnabled() = false
        override fun getTitle(): CharSequence? = null
        override fun getFilenameHint(): String? = null
        override fun createIntent() = Intent(Intent.ACTION_OPEN_DOCUMENT)
    }

    private fun withView(block: (WebView) -> Unit) {
        val view = WebView(RuntimeEnvironment.getApplication())
        try { block(view) } finally { view.destroy() }
    }
}
