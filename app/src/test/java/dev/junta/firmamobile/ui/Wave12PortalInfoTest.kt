package dev.junta.firmamobile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.R
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
@Config(qualifiers = "en-rGB-w412dp-h915dp-mdpi")
class Wave12PortalInfoTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun explicitCopyUsesOnlyTheCurrentDomainAndDoesNotDismiss() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val address = "https://sede.portal.example/document?id=private#receipt"
        val host = mutableStateOf(BrowserAddressPresentation.exactHostOf(address).orEmpty())
        val open = mutableStateOf(true)
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText("fixture", "untouched"))
        rule.setContent {
            JuntaFirmaTheme {
                if (open.value) BrowserSiteInformationDialog("Public portal", host.value, "Current site") {
                    open.value = false
                }
            }
        }
        rule.onNodeWithTag(COPY_TAG).assertIsDisplayed()
        assertEquals("untouched", clipboard.primaryClip?.getItemAt(0)?.text?.toString())
        rule.onNodeWithTag(COPY_TAG).performClick()
        rule.onNodeWithTag(COPY_TAG).assertTextEquals(context.getString(R.string.wave12_portal_info_copied))
        rule.onNodeWithTag("browser-site-information").assertIsDisplayed()
        assertEquals("sede.portal.example", clipboard.primaryClip?.getItemAt(0)?.text?.toString())

        rule.runOnIdle { host.value = "" }
        rule.onNodeWithTag(COPY_TAG).assertDoesNotExist()
        rule.runOnIdle { host.value = "cuenta.portal.example" }
        rule.onNodeWithTag(COPY_TAG).assertTextEquals(context.getString(R.string.wave12_portal_info_copy))
        rule.onNodeWithTag(COPY_TAG).performClick()
        assertEquals("cuenta.portal.example", clipboard.primaryClip?.getItemAt(0)?.text?.toString())

        rule.runOnIdle { host.value = address }
        rule.onNodeWithTag(COPY_TAG).assertDoesNotExist()
        rule.onNodeWithTag("browser-site-information-close").performClick()
        rule.onNodeWithTag("browser-site-information").assertDoesNotExist()
    }

    @Test
    fun seededHostsCopyCanonicalPlainTextAndInvalidInputsNeverReplaceIt() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        val random = Random(0xC0FFEE12L)
        repeat(48) {
            val n = random.nextInt(100_000)
            val (input, expected) = if (random.nextBoolean()) {
                "SEDE$n.PORTAL.EXAMPLE" to "sede$n.portal.example"
            } else {
                "ESPAÑA.portal$n.example" to "xn--espaa-rta.portal$n.example"
            }
            assertTrue(copyPortalHost(context, input, "Address"))
            val clip = clipboard.primaryClip
            assertNotNull(clip)
            assertEquals(1, clip!!.itemCount)
            assertEquals(expected, clip.getItemAt(0).text.toString())
            for (invalid in listOf(
                "", context.getString(R.string.browser_address_unavailable), "https://$input?p=$n",
                "$input#claim", "name@$input", "$input:$n", "$input/receipt", "$input\u202E",
            )) {
                assertFalse(copyPortalHost(context, invalid, "Address"))
                assertEquals(expected, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
            }
        }
    }

    private companion object {
        const val COPY_TAG = "browser-site-information-copy"
    }
}
