package dev.junta.firmamobile

import android.app.Activity
import android.app.Instrumentation.ActivityResult
import android.content.Intent
import android.content.res.Resources
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.Intents.intending
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.espresso.intent.matcher.IntentMatchers.hasCategories
import androidx.test.espresso.intent.matcher.IntentMatchers.hasExtra
import androidx.test.espresso.intent.matcher.IntentMatchers.hasType
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.junta.firmamobile.certificate.NoOpCertificateUnlockCache
import org.hamcrest.Matchers.allOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CertificatePickerIntentTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    @Test
    fun selectCertificateLaunchesOpenDocumentWithPkcs12MimeAllowlist() {
        val matcher = allOf(
            hasAction(Intent.ACTION_OPEN_DOCUMENT),
            hasCategories(setOf(Intent.CATEGORY_OPENABLE)),
            hasType("*/*"),
            hasExtra(
                Intent.EXTRA_MIME_TYPES,
                arrayOf(
                    "application/x-pkcs12",
                    "application/pkcs12",
                    "application/octet-stream",
                ),
            ),
        )

        TestCertificateDependencies.install(unlockCache = NoOpCertificateUnlockCache).use {
            Intents.init()
            try {
                val picker = hasAction(Intent.ACTION_OPEN_DOCUMENT)
                // Stub the action even when its extras are wrong, so DocumentsUI never opens.
                intending(picker).respondWith(ActivityResult(Activity.RESULT_CANCELED, null))
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    lateinit var strings: Resources
                    scenario.onActivity { strings = it.resources }
                    val select = strings.getString(R.string.select_certificate)
                    // The asynchronous reference lookup initially renders LoadingReference.
                    rule.waitUntil(timeoutMillis = 20_000L) {
                        rule.onAllNodesWithText(select).fetchSemanticsNodes().size == 1
                    }
                    rule.onNodeWithText(select).performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
                    rule.waitUntil(timeoutMillis = 20_000L) {
                        Intents.getIntents().any(picker::matches)
                    }
                    rule.waitForIdle()
                    val requests = Intents.getIntents().filter(picker::matches)
                    assertEquals("Exactly one document picker request", 1, requests.size)
                    assertTrue(
                        "Expected ACTION_OPEN_DOCUMENT with the PKCS#12 MIME allowlist",
                        matcher.matches(requests.single()),
                    )
                }
            } finally {
                Intents.release()
            }
        }
    }
}
