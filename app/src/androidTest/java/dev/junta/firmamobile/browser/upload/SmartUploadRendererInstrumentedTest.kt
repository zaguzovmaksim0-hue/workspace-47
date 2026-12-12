package dev.junta.firmamobile.browser.upload

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Base64
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.pdmodel.PDDocument
import dev.junta.firmamobile.browser.BrowserFileChooser
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real Chromium FileList/FileReader, synthetic camera output. No external Activity or network request. */
@RunWith(AndroidJUnit4::class)
class SmartUploadRendererInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val assistant = SmartUploadAssistant(app)
    private val requests = CopyOnWriteArrayList<Intent>()
    private val replies = CopyOnWriteArrayList<List<Uri>?>()
    private val visible = AtomicBoolean()
    private val read = AtomicReference<String?>()
    private lateinit var web: WebView
    private lateinit var chooser: BrowserFileChooser

    @Test fun aSingleTrustedClickCanAttachBothShotsAndTheRendererReadsTheApprovedPdfBeforeTeardown() {
        ActivityScenario.launch(ComponentActivity::class.java).use { host ->
            host.onActivity(::attach)
            try {
                host.await { visible.get() && web.isShown && web.hasWindowFocus() }
                host.onActivity { tapInput() }
                host.await { assistant.current != null }
                assertTrue(requests.isEmpty())
                capture(host, 0, Color.RED)
                capture(host, 1, Color.BLUE)
                host.onActivity {
                    val editor = checkNotNull(assistant.current)
                    editor.select(UploadLimit.Small)
                    editor.prepare()
                }
                host.await { assistant.current?.state?.draft != null }
                assertTrue(replies.isEmpty())
                var size = 0L
                host.onActivity {
                    val editor = checkNotNull(assistant.current)
                    size = checkNotNull(editor.state.draft).bytes
                    editor.attach()
                }
                rule.waitUntil(timeoutMillis = TIMEOUT_MS) { read.get() != null }
                assertEquals("reader:application/pdf:$size:%PDF-", read.get())
                val file = checkNotNull(replies.single()).single()
                assertEquals(app.uploadAuthority, file.authority)
                assertTrue(size in 1 until UploadLimit.Small.bytes)
                checkNotNull(app.contentResolver.openInputStream(file)).use { stream ->
                    PDDocument.load(stream).use { assertEquals(2, it.numberOfPages) }
                }
                host.onActivity {
                    assertFalse(chooser.pickerBusy)
                    chooser.cancel()
                }
                rule.waitUntil(timeoutMillis = TIMEOUT_MS) {
                    runCatching { app.contentResolver.openFileDescriptor(file, "r")?.use { true } }.getOrNull() != true
                }
            } finally {
                host.onActivity {
                    chooser.close()
                    (web.parent as? ViewGroup)?.removeView(web)
                    web.destroy()
                }
            }
        }
    }

    private fun capture(host: ActivityScenario<ComponentActivity>, index: Int, color: Int) {
        host.onActivity { checkNotNull(assistant.current).camera.take() }
        rule.waitUntil(timeoutMillis = TIMEOUT_MS) { requests.size > index }
        val request = requests[index]
        assertEquals(MediaStore.ACTION_IMAGE_CAPTURE, request.action)
        assertEquals(Intent.FLAG_GRANT_WRITE_URI_PERMISSION, request.flags)
        val output = checkNotNull(request.clipData?.getItemAt(0)?.uri)
        val sample = Bitmap.createBitmap(720, 540, Bitmap.Config.ARGB_8888)
        sample.eraseColor(color)
        checkNotNull(app.contentResolver.openOutputStream(output, "w")).use {
            check(sample.compress(Bitmap.CompressFormat.JPEG, 94, it))
        }
        sample.recycle()
        host.onActivity { chooser.deliver(Activity.RESULT_OK, null) }
        host.await { assistant.current?.state?.pages?.size == index + 1 }
        assertTrue(replies.isEmpty())
    }

    @SuppressLint("SetJavaScriptEnabled") // Only the inline, network-disabled test fixture uses FileReader.
    private fun attach(activity: ComponentActivity) {
        web = WebView(activity)
        activity.setContentView(web, ViewGroup.LayoutParams(640, 480))
        web.settings.apply {
            blockNetworkLoads = true
            allowFileAccess = false
            allowContentAccess = false
            javaScriptEnabled = true
        }
        chooser = BrowserFileChooser(
            navigationEpoch = { 1L },
            isCurrentView = { it === web },
            canRead = { false },
            launch = { requests += it },
        ).apply { smartUpload = assistant }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView,
                callback: ValueCallback<Array<Uri>>,
                params: FileChooserParams,
            ) = chooser.open(webView, { selection ->
                replies.add(selection?.toList())
                callback.onReceiveValue(selection)
            }, params)

            override fun onReceivedTitle(view: WebView, title: String?) {
                if (title?.startsWith("reader:") == true) read.set(title)
            }
        }
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                view.postVisualStateCallback(1L, object : WebView.VisualStateCallback() {
                    override fun onComplete(requestId: Long) = visible.set(true)
                })
            }
        }
        web.loadData(Base64.encodeToString(FORM.toByteArray(), Base64.NO_WRAP), "text/html", "base64")
    }

    private fun tapInput() {
        val bounds = Rect()
        assertTrue(web.getGlobalVisibleRect(bounds))
        val down = SystemClock.uptimeMillis()
        for (action in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(
                down, SystemClock.uptimeMillis(), action, bounds.exactCenterX(), bounds.exactCenterY(), 0,
            )
            try {
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                assertTrue(web.rootView.dispatchTouchEvent(event))
            } finally {
                event.recycle()
            }
        }
    }

    private fun ActivityScenario<ComponentActivity>.await(condition: () -> Boolean) {
        rule.waitUntil(timeoutMillis = TIMEOUT_MS) {
            var ready = false
            onActivity { ready = condition() }
            ready
        }
    }

    private companion object {
        const val TIMEOUT_MS = 30_000L
        const val FORM = """<!doctype html>
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <input id="photo" style="position:fixed;inset:0;width:100%;height:100%" type="file" accept="application/pdf">
            <script>
            const input = document.getElementById('photo');
            let trusted = 0;
            input.onclick = event => { if (event.isTrusted) trusted++; };
            input.onchange = () => {
              if (trusted !== 1 || input.files.length !== 1) { document.title = 'reader:selection'; return; }
              const file = input.files[0], reader = new FileReader();
              reader.onload = () => {
                const bytes = new Uint8Array(reader.result);
                const prefix = String.fromCharCode(...bytes.slice(0, 5));
                document.title = 'reader:' + file.type + ':' + bytes.length + ':' + prefix;
              };
              reader.onerror = () => document.title = 'reader:error';
              reader.readAsArrayBuffer(file);
            };
            </script>"""
    }
}
