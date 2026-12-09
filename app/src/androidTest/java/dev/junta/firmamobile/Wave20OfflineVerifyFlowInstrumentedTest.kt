package dev.junta.firmamobile

import android.content.res.Resources
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.lifecycle.lifecycleScope
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import dev.junta.firmamobile.ui.offlineverification.OfflineDocumentSource
import dev.junta.firmamobile.ui.offlineverification.OfflineInputKind
import dev.junta.firmamobile.ui.offlineverification.OfflineOpenedDocument
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationController
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationDialog
import dev.junta.firmamobile.verification.OfflineCmsResult
import dev.junta.firmamobile.verification.OfflineCmsStatus
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave20OfflineVerifyFlowInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun explicitDetachedFlowAt200Percent() {
        var checks = 0
        var journal = 0
        var originalPicks = 0
        val visible = mutableStateOf(true)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var strings: Resources
            scenario.onActivity { activity ->
                strings = activity.resources
                val owner = OfflineVerificationController(
                    activity.lifecycleScope, Dispatchers.Main.immediate,
                    onTerminal = { journal++ },
                    verifyCms = { _, original ->
                        checks++
                        if (original == null) OfflineCmsResult(OfflineCmsStatus.DETACHED_CONTENT_REQUIRED)
                        else OfflineCmsResult(OfflineCmsStatus.VERIFIED, 1)
                    },
                )
                activity.setContent {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                        MaterialTheme {
                            if (visible.value) OfflineVerificationDialog(
                                owner,
                                { owner.choose(OfflineInputKind.CMS) },
                                { originalPicks++; owner.choose(OfflineInputKind.ORIGINAL) },
                                { visible.value = false },
                            )
                        }
                    }
                }
            }
            node("verify").assertIsNotEnabled()
            stage(strings, R.string.wave20_offline_choose_document)
            click("pick-cms")
            stage(strings, R.string.wave20_offline_ready)
            click("verify")
            stage(strings, R.string.wave20_offline_need_original)
            click("pick-original")
            rule.runOnIdle { assertEquals(1, checks) }
            click("verify")
            stage(strings, R.string.wave20_offline_result_ready)
            node("verify").assertTextEquals(strings.getString(R.string.wave20_offline_verify_again))
            rule.runOnIdle { assertEquals(2, journal) }
            click("verify")
            stage(strings, R.string.wave20_offline_result_ready)
            click("close")
            node("dialog").assertDoesNotExist()
            rule.runOnIdle {
                assertEquals(3, checks)
                assertEquals(3, journal)
                assertEquals(1, originalPicks)
            }
        }
    }

    private fun OfflineVerificationController.choose(kind: OfflineInputKind) {
        completeSelection(checkNotNull(beginSelection(kind)), object : OfflineDocumentSource {
            override fun declaredSize() = 2L
            override fun open() = OfflineOpenedDocument(declaredSize(), byteArrayOf(0x30, 0).inputStream())
        })
    }

    private fun stage(strings: Resources, label: Int) =
        node("stage").performScrollTo().assertTextEquals(strings.getString(label))

    private fun node(suffix: String) = rule.onNodeWithTag("offline-verification-$suffix")
    private fun click(suffix: String) = node(suffix).performSemanticsAction(SemanticsActions.OnClick)
}
