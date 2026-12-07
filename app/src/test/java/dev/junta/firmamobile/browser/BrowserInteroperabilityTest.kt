package dev.junta.firmamobile.browser

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class BrowserInteroperabilityTest {
    @Test
    fun externalBrowserIntentContainsOnlyHttpsUrlAndBrowsableCategory() {
        val request = ExternalHandoff.Request(ExternalHandoff.Kind.BROWSER,
            Uri.parse("https://id.example/login?state=fixture#return"), 1L, "id.example")
        val intent = requireNotNull(ExternalHandoff.intentFor(request))
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(request.uri, intent.data)
        assertEquals(setOf(Intent.CATEGORY_BROWSABLE), intent.categories)
        assertNull(intent.component)
        assertNull(intent.selector)
        assertNull(intent.extras)
        assertEquals(0, intent.flags)
    }

    @Test
    fun officialAutoFirmaIntentIsPinnedAndDoesNotForwardArbitraryIntentExtras() {
        val request = ExternalHandoff.Request(ExternalHandoff.Kind.AUTOFIRMA,
            Uri.parse("afirma://sign?algorithm=SHA256withRSA&format=CAdES&dat=YWJj"), 1L, "source.example")
        val intent = requireNotNull(ExternalHandoff.intentFor(request))
        assertEquals("es.gob.afirma", intent.`package`)
        assertNull(intent.component)
        assertNull(intent.selector)
        assertNull(intent.extras)
        assertEquals(0, intent.flags)
    }

    @Test
    fun handoffRejectsUnsafeSchemeUserInfoLocalHostsAndRawIntentSyntax() {
        listOf("http://example.org", "https://user@example.org", "https://127.0.0.1/",
            "https://example.org:8443/", "file:///private/file", "javascript:alert(1)",
            "intent://sign#Intent;scheme=afirma;component=malicious/.Activity;end").forEach { raw ->
            assertNull(raw, ExternalHandoff.intentFor(ExternalHandoff.Request(
                ExternalHandoff.Kind.BROWSER, Uri.parse(raw), 1L, "source.example")))
        }
        listOf("afirma://sign/path?x=1", "afirma://other?x=1", "afirma://sign?x=1#extra", "afirma://sign:80?x=1").forEach { raw ->
            assertNull(raw, ExternalHandoff.intentFor(ExternalHandoff.Request(
                ExternalHandoff.Kind.AUTOFIRMA, Uri.parse(raw), 1L, "source.example")))
        }
    }

    @Test
    fun filePickerUsesOpenDocumentAndOnlyReturnsReadableSelectedContent() = withFixture { f ->
        assertTrue(f.chooser.open(f.view, f.callback, Params()))
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, f.launched.single().action)
        assertTrue(f.launched.single().hasCategory(Intent.CATEGORY_OPENABLE))
        assertEquals("application/pdf", f.launched.single().type)
        val selected = Uri.parse("content://picker.example/selected.pdf")
        f.chooser.deliver(Activity.RESULT_OK, Intent().setData(selected))
        assertArrayEquals(arrayOf(selected), f.results.single())
    }

    @Test
    fun filePickerCancellationAndInvalidUriReturnNullExactlyOnce() = withFixture { f ->
        assertTrue(f.chooser.open(f.view, f.callback, Params()))
        f.chooser.deliver(Activity.RESULT_CANCELED, null)
        f.chooser.deliver(Activity.RESULT_OK, Intent().setData(Uri.parse("content://picker.example/late")))
        assertEquals(1, f.results.size)
        assertNull(f.results.single())
        assertTrue(f.chooser.open(f.view, f.callback, Params()))
        f.chooser.deliver(Activity.RESULT_OK, Intent().setData(Uri.parse("file:///private/key.p12")))
        assertEquals(2, f.results.size)
        assertNull(f.results.last())
    }

    @Test
    fun selectedContentWithoutReadGrantIsNotReturnedToPage() = withFixture { f ->
        f.readable = false
        f.chooser.open(f.view, f.callback, Params())
        f.chooser.deliver(Activity.RESULT_OK, Intent().setData(Uri.parse("content://picker.example/private")))
        assertNull(f.results.single())
    }

    @Test
    fun resultCannotCrossNavigationEpochOrWebViewOwnership() = withFixture { f ->
        f.chooser.open(f.view, f.callback, Params())
        f.epoch++
        f.chooser.deliver(Activity.RESULT_OK, Intent().setData(Uri.parse("content://picker.example/file")))
        assertNull(f.results.single())
        f.chooser.open(f.view, f.callback, Params())
        f.current = false
        f.chooser.deliver(Activity.RESULT_OK, Intent().setData(Uri.parse("content://picker.example/file")))
        assertNull(f.results.last())
    }

    @Test
    fun canceledPickerRetainsTombstoneUntilOldAndroidResultArrives() = withFixture { f ->
        f.chooser.open(f.view, f.callback, Params())
        f.chooser.cancel()
        val later = mutableListOf<Array<Uri>?>()
        f.chooser.open(f.view, ValueCallback { later.add(it) }, Params())
        assertNull(later.single())
        assertEquals(1, f.launched.size)
        f.chooser.deliver(Activity.RESULT_OK, Intent().setData(Uri.parse("content://picker.example/old")))
        assertEquals(1, f.results.size)
        assertNull(f.results.single())
        f.chooser.open(f.view, ValueCallback { later.add(it) }, Params())
        assertEquals(2, f.launched.size)
        f.chooser.deliver(Activity.RESULT_OK, Intent().setData(Uri.parse("content://picker.example/new")))
        assertEquals("content://picker.example/new", later.last()?.single().toString())
    }

    @Test
    fun multipleSelectionRespectsRequestedModeAndBound() = withFixture { f ->
        val first = Uri.parse("content://picker.example/one")
        val second = Uri.parse("content://picker.example/two")
        val data = Intent().apply {
            clipData = ClipData.newUri(ApplicationProvider.getApplicationContext<Context>().contentResolver, "fixture", first)
            clipData!!.addItem(ClipData.Item(second))
        }
        f.chooser.open(f.view, f.callback, Params())
        f.chooser.deliver(Activity.RESULT_OK, data)
        assertNull(f.results.single())
        f.chooser.open(f.view, f.callback, Params(WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE))
        f.chooser.deliver(Activity.RESULT_OK, data)
        assertArrayEquals(arrayOf(first, second), f.results.last())
    }

    @Test
    fun malformedTextClipIsRejectedOnceWithoutCrashingOrReturningPartialSelection() = withFixture { f ->
        f.chooser.open(f.view, f.callback, Params(WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE))
        val selected = Uri.parse("content://picker.example/selected.pdf")
        f.chooser.deliver(Activity.RESULT_OK, Intent().apply {
            data = selected
            clipData = ClipData.newPlainText("fixture", "not-a-content-uri")
        })
        assertEquals(1, f.results.size)
        assertNull(f.results.single())
        f.chooser.open(f.view, f.callback, Params())
        f.chooser.deliver(Activity.RESULT_OK, Intent().setData(selected))
        assertArrayEquals(arrayOf(selected), f.results.last())
    }

    @Test
    fun oversizedClipIsRejectedEvenWhenRepeatedUrisDeduplicateBelowTheLimit() = withFixture { f ->
        val selected = Uri.parse("content://picker.example/selected.pdf")
        val clip = ClipData.newRawUri("fixture", selected)
        repeat(32) { clip.addItem(ClipData.Item(selected)) }
        f.chooser.open(f.view, f.callback, Params(WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE))
        f.chooser.deliver(Activity.RESULT_OK, Intent().apply { clipData = clip })
        assertEquals(1, f.results.size)
        assertNull(f.results.single())
    }

    @Test
    fun mixedSignatureAcceptDoesNotRestrictPickerAndKeepsReadOnlyGrant() = withFixture { f ->
        val params = Params(accepted = arrayOf("application/pdf,.XSIG,.csig"))
        f.chooser.open(f.view, f.callback, params)
        val intent = f.launched.single()
        assertEquals("*/*", intent.type)
        assertFalse(intent.hasExtra(Intent.EXTRA_MIME_TYPES))
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags)
        val selected = Uri.parse("content://picker.example/signed.xsig")
        f.chooser.deliver(Activity.RESULT_OK, Intent().setData(selected))
        assertArrayEquals(arrayOf(selected), f.results.single())
    }

    @Test
    fun knownMixedAcceptSetsCanonicalMimeExtras() = withFixture { f ->
        f.chooser.open(f.view, f.callback, Params(accepted = arrayOf(" .PDF , .JPG", "IMAGE/JPEG")))
        val intent = f.launched.single()
        assertEquals("*/*", intent.type)
        assertArrayEquals(arrayOf("application/pdf", "image/jpeg"), intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES))
    }

    @Test
    fun mixedAcceptNeverWeakensSelectionSecurityAcross500SeededCases() = withFixture { f ->
        val rng = java.util.Random(62668187L)
        repeat(500) { case ->
            f.current = true
            f.readable = rng.nextBoolean()
            val multiple = rng.nextBoolean()
            val mode = if (multiple) WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE
                else WebChromeClient.FileChooserParams.MODE_OPEN
            val unknown = listOf(".xsig", ".CSIG", ".p7s", ".p7m")[rng.nextInt(4)]
            val known = listOf(".pdf", ".jpg", "IMAGE/PNG", "application/xml")[rng.nextInt(4)]
            f.chooser.open(f.view, f.callback, Params(mode, arrayOf("$known,$unknown")))
            val intent = f.launched.last()
            assertEquals("*/*", intent.type)
            assertFalse(intent.hasExtra(Intent.EXTRA_MIME_TYPES))
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags)
            assertEquals(multiple, intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))

            val count = listOf(1, 2, 32, 33)[rng.nextInt(4)]
            val safeScheme = rng.nextBoolean()
            val sameEpoch = rng.nextBoolean()
            f.current = rng.nextBoolean()
            if (!sameEpoch) f.epoch++
            val uris = Array(count) { index ->
                Uri.parse(if (safeScheme || index > 0) "content://picker.example/$index" else "file:///private/0")
            }
            val clip = ClipData.newRawUri("fixture", uris.first())
            uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
            f.chooser.deliver(Activity.RESULT_OK, Intent().apply { clipData = clip })
            val allowed = f.current && f.readable && sameEpoch && safeScheme && count <= 32 && (multiple || count == 1)
            assertEquals(case + 1, f.results.size)
            if (allowed) assertArrayEquals(uris, f.results.last()) else assertNull(f.results.last())
        }
    }

    private fun withFixture(block: (Fixture) -> Unit) {
        val fixture = Fixture()
        try { block(fixture) } finally { fixture.chooser.cancel(); fixture.view.destroy() }
    }

    private class Fixture {
        var epoch = 1L
        var current = true
        var readable = true
        val view = WebView(ApplicationProvider.getApplicationContext<Context>())
        val results = mutableListOf<Array<Uri>?>()
        val callback = ValueCallback<Array<Uri>> { results.add(it) }
        val launched = mutableListOf<Intent>()
        val chooser = BrowserFileChooser({ epoch }, { current && it === view }, { readable }, launched::add)
    }

    private class Params(
        private val requestedMode: Int = MODE_OPEN,
        private val accepted: Array<String> = arrayOf("application/pdf"),
    ) : WebChromeClient.FileChooserParams() {
        override fun getMode(): Int = requestedMode
        override fun getAcceptTypes(): Array<String> = accepted
        override fun isCaptureEnabled(): Boolean = false
        override fun getTitle(): CharSequence = "fixture"
        override fun getFilenameHint(): String = ""
        override fun createIntent(): Intent = error("Page-controlled intent must not be launched")
    }
}
