package dev.junta.firmamobile.ui.expat

import android.annotation.SuppressLint
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.R
import dev.junta.firmamobile.profile.ExactOrigin
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A synthetic, network-blocked local document. No portal, private fields, log or persistent bridge. */
@RunWith(AndroidJUnit4::class)
class ExpatPageLabelsInstrumentedTest {
    private val origin = ExactOrigin.parse("https://portal.test.invalid")
    private val glossary = requireNotNull(ExpatGlossary.read(
        InstrumentationRegistry.getInstrumentation().targetContext.resources
            .openRawResource(R.raw.expat_egov_glossary_v1),
    ))

    @Test
    @SuppressLint("SetJavaScriptEnabled")
    fun renderedDocumentOnlyYieldsCuratedVisibleIdsAtTheExactOrigin() {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            val loaded = CountDownLatch(1)
            lateinit var view: WebView
            scenario.onActivity { activity ->
                view = WebView(activity)
                activity.setContentView(view)
                view.settings.apply {
                    blockNetworkLoads = true
                    allowFileAccess = false
                    allowContentAccess = false
                    domStorageEnabled = false
                    javaScriptEnabled = true
                }
                view.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) {
                        view.postVisualStateCallback(1L, object : WebView.VisualStateCallback() {
                            override fun onComplete(requestId: Long) = loaded.countDown()
                        })
                    }
                }
                view.loadDataWithBaseURL(origin.serialized + "/", HTML, "text/html", "utf-8", null)
            }
            try {
                assertTrue(loaded.await(10, TimeUnit.SECONDS))
                assertFixtureRendered(scenario, view)
                assertEquals(listOf(1, 2, 6), read(scenario, view, origin))
                assertNull(read(scenario, view, ExactOrigin.parse("https://other.test.invalid")))
            } finally {
                scenario.onActivity { activity ->
                    activity.setContentView(android.view.View(activity))
                    view.destroy()
                }
            }
        }
    }

    // A visual-state callback promises the *next* draw. Establish layout and
    // hit testing before the production reader starts its 32 ms traversal.
    // Never retry the reader or replace its clock, visibility or origin checks.
    private fun assertFixtureRendered(scenario: ActivityScenario<ComponentActivity>, view: WebView) {
        val done = CountDownLatch(1)
        val rendered = AtomicReference<String>()
        scenario.onActivity {
            view.postOnAnimation {
                view.evaluateJavascript(FIXTURE_RENDERED) { result ->
                    rendered.set(result)
                    done.countDown()
                }
            }
        }
        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertEquals("true", rendered.get())
    }

    private fun read(
        scenario: ActivityScenario<ComponentActivity>,
        view: WebView,
        expected: ExactOrigin,
    ): List<Int>? {
        val done = CountDownLatch(1)
        val ids = AtomicReference<List<Int>?>()
        val script = glossaryLabelScript(glossary, expected)
        scenario.onActivity {
            view.evaluateJavascript(script) { result ->
                ids.set(decodePageIds(result, glossary.entries.size))
                done.countDown()
            }
        }
        assertTrue(done.await(5, TimeUnit.SECONDS))
        return ids.get()
    }

    private companion object {
        const val FIXTURE_RENDERED = """
            (() => {
                const elements = document.querySelectorAll("h2,button,label");
                return elements.length >= 3 && [0, 1, 2].every(i => {
                    const element = elements[i];
                    const range = document.createRange();
                    range.selectNodeContents(element.firstChild);
                    const rect = range.getBoundingClientRect();
                    return rect.width > 0 && rect.height > 0 &&
                        element.contains(document.elementFromPoint(rect.left + rect.width / 2, rect.top + rect.height / 2));
                });
            })()
        """

        const val HTML = """
            <!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">
            <style>h2,button,label {font:14px sans-serif;display:block;margin:5px}</style>
            <h2>SUBSANAR</h2><button>Tasa 790‑012</button><label>Justificante de <b>registro</b></label>
            <h2>Subsanar</h2><label>Certificado TEST</label><button>Volante 123</button>
            <input value="Cl@ve"><input type="password" value="NIE"><textarea>Pasaporte</textarea>
            <label>Firmar<input value="Continuar"></label><div contenteditable><h2>NIE</h2></div>
            <button hidden style="display:none">Guardar borrador</button><label style="opacity:0">NIF</label>
            <div style="height:5000px"></div><h2>Volante</h2>
        """
    }
}
