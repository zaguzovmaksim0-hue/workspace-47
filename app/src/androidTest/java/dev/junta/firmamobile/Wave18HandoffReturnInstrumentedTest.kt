package dev.junta.firmamobile

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import dev.junta.firmamobile.ui.ExternalAppConsentDetails
import dev.junta.firmamobile.ui.ExternalAppConsentDialog
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Local synthetic UI only: no WebView, resolver launch, external app or network. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave18HandoffReturnInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun guidanceDoesNotClaimSuccessAndOnlyExplicitActionsCallBack() {
        val request = mutableStateOf(ExternalAppConsentDetails("sede.example.es", "clave", null, "web.example.es"))
        val calls = mutableListOf<String>()
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var returnCopy: String
            lateinit var unavailableCopy: String
            scenario.onActivity { activity ->
                returnCopy = activity.getString(R.string.wave18_handoff_return)
                unavailableCopy = activity.getString(R.string.wave18_handoff_unavailable_web)
                activity.setContent {
                    MaterialTheme {
                        ExternalAppConsentDialog(
                            request.value,
                            { calls += "app" }, { calls += "web" }, { calls += "cancel" },
                        )
                    }
                }
            }
            rule.onNodeWithTag("external-app-source").performScrollTo().assertIsDisplayed()
            rule.onNodeWithText(returnCopy).performScrollTo().assertIsDisplayed()
            rule.runOnIdle { assertEquals(emptyList<String>(), calls) }
            rule.onNodeWithTag("external-app-open").assertIsEnabled().performClick()
            rule.runOnIdle {
                assertEquals(listOf("app"), calls)
                request.value = ExternalAppConsentDetails("sede.example.es", "clave", "invalid\npackage", "web.example.es")
            }
            rule.onNodeWithText(returnCopy).assertDoesNotExist()
            rule.onNodeWithText(unavailableCopy).performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("external-app-open").assertIsNotEnabled()
            rule.onNodeWithTag("external-app-web").performScrollTo().performClick()
            rule.onNodeWithTag("external-app-cancel").performClick()
            rule.runOnIdle { assertEquals(listOf("app", "web", "cancel"), calls) }
        }
    }
}
