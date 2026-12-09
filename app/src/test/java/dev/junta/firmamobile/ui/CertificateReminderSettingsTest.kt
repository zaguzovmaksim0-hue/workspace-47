package dev.junta.firmamobile.ui

import android.Manifest
import android.app.Application
import android.content.Context
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import dev.junta.firmamobile.certificate.CertificateExpiryReminders
import dev.junta.firmamobile.certificate.ReminderReadiness
import dev.junta.firmamobile.certificate.ReminderSettingsSnapshot
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class CertificateReminderSettingsTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun settingIsOffAndNoActionIsSentUntilTheUserToggles() {
        val changes = mutableListOf<Boolean>()
        rule.setContent {
            JuntaFirmaTheme {
                certificateReminderSettingsDialog(
                    CertificateReminderSettingsUiState(isLoaded = true), { changes += it }, {}, {},
                )
            }
        }
        val toggle = rule.onNodeWithTag("certificate-reminder-toggle").assertIsOff()
        toggle.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
        val bounds = toggle.getUnclippedBoundsInRoot()
        assertTrue(bounds.height >= 48.dp && bounds.width >= 48.dp)
        assertEquals(emptyList<Boolean>(), changes)
        rule.onNodeWithTag("certificate-reminder-toggle").performClick()
        assertEquals(listOf(true), changes)
    }

    @Test
    fun permissionOrPersistenceInProgressDisablesTheSwitch() {
        rule.setContent {
            JuntaFirmaTheme {
                certificateReminderSettingsDialog(
                    CertificateReminderSettingsUiState(busy = true, isLoaded = true), {}, {}, {},
                )
            }
        }
        rule.onNodeWithTag("certificate-reminder-toggle").assertIsNotEnabled()
    }

    @Test
    fun blockedNotificationsHaveAnExplicitSystemSettingsAction() {
        var opened = 0
        rule.setContent {
            JuntaFirmaTheme {
                certificateReminderSettingsDialog(
                    CertificateReminderSettingsUiState(blocked = true, isLoaded = true), {}, { opened++ }, {},
                )
            }
        }
        rule.onNodeWithText("Abrir ajustes de notificaciones").performClick()
        assertEquals(1, opened)
    }

    @Test
    @Config(sdk = [33])
    fun api33RequestsPermissionOnlyOnExplicitOptInAndDenialLeavesRemindersOff() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("certificate_expiry_reminders", Context.MODE_PRIVATE).edit().clear().commit()
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val requested = mutableListOf<Any?>()
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?,
                ) {
                    requested += input
                    dispatchResult(requestCode, false)
                }
            }
        }
        rule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                JuntaFirmaTheme { certificateReminderSettings() }
            }
        }
        rule.waitForIdle()
        assertEquals(emptyList<Any?>(), requested)
        rule.onNodeWithTag("open-certificate-reminder-settings").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodes(hasTestTag("certificate-reminder-toggle") and isEnabled())
                .fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("certificate-reminder-toggle").assertIsOff()
        assertEquals(emptyList<Any?>(), requested)
        rule.onNodeWithTag("certificate-reminder-toggle").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { requested.isNotEmpty() }
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodes(hasTestTag("certificate-reminder-toggle") and isEnabled())
                .fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), requested)
        assertFalse(CertificateExpiryReminders(context).isEnabled())
    }

    @Test
    fun unloadedSwitchCannotToggle() {
        rule.setContent {
            JuntaFirmaTheme {
                certificateReminderSettingsDialog(CertificateReminderSettingsUiState(), { error("unloaded") }, {}, {})
            }
        }
        rule.onNodeWithTag("certificate-reminder-toggle").assertIsNotEnabled()
        rule.onNodeWithText("Cargando avisos…").assertExists()
    }

    @Test
    fun initialStateDoesNotReadAndRefreshCannotOvertakeSave() = runTest {
        var reads = 0
        var enabled = false
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val settings = ReminderSettingsState(
            load = { reads++; ReminderSettingsSnapshot(enabled, false, false, false) },
            persist = {
                started.complete(Unit)
                finish.await()
                enabled = it
                ReminderSettingsSnapshot(enabled, false, false, false)
            },
        )
        assertEquals(0, reads)
        assertFalse(settings.state.isLoaded)
        settings.loadIfNeeded()
        assertTrue(settings.state.isLoaded)
        assertFalse(settings.state.enabled)
        val save = launch { settings.save(true) }
        started.await()
        val refresh = launch { settings.refresh() }
        finish.complete(Unit)
        save.join()
        refresh.join()
        assertTrue(settings.state.enabled)
        assertFalse(settings.state.busy)
        assertEquals(2, reads)
    }

    @Test
    fun failedSaveAndDeniedPermissionArePublishedWithoutAnotherRead() = runTest {
        val settings = ReminderSettingsState(
            load = { error("unexpected re-read") },
            persist = { ReminderSettingsSnapshot(false, true, false, true) },
        )
        settings.save(false, denied = true)
        assertTrue(settings.state.isLoaded)
        assertTrue(settings.state.blocked)
        assertTrue(settings.state.failed)
        assertFalse(settings.state.enabled)
    }

    @Test
    fun refreshClearsFailureButKeepsActualDenialAndSnapshotFailure() = runTest {
        var snapshot = ReminderSettingsSnapshot(false, true, false, false)
        val settings = ReminderSettingsState(
            load = { snapshot },
            persist = { snapshot.copy(failed = true) },
        )
        settings.refresh()
        assertTrue(settings.beginToggle(true))
        assertEquals(Wave23ReminderStatusPresentation.WaitingPermission, settings.state.presentation())
        settings.finishToggle(false, denied = true)
        assertTrue(settings.state.failed)
        assertTrue(settings.state.blocked)
        snapshot = snapshot.copy(failed = true)
        settings.refresh()
        assertTrue(settings.state.failed)
        snapshot = snapshot.copy(failed = false)
        settings.refresh()
        assertFalse(settings.state.failed)
        assertTrue(settings.state.blocked)
        snapshot = snapshot.copy(needsPermission = false)
        settings.refresh()
        assertFalse(settings.state.blocked)
        assertFalse(settings.state.failed)
        assertEquals(Wave23ReminderStatusPresentation.Settled, settings.state.presentation())
    }

    @Test
    fun doubleToggleIsRejectedDuringPermissionWaitAndPersistence() = runTest {
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        var writes = 0
        val snapshot = ReminderSettingsSnapshot(false, true, false, false)
        val settings = ReminderSettingsState(
            load = { snapshot },
            persist = {
                writes++
                started.complete(Unit)
                finish.await()
                snapshot.copy(enabled = it, needsPermission = false)
            },
        )
        settings.refresh()
        assertTrue(settings.beginToggle(true))
        assertFalse(settings.beginToggle(true))
        settings.refresh()
        assertFalse(settings.state.enabled)
        assertEquals(Wave23ReminderStatusPresentation.WaitingPermission, settings.state.presentation())
        val save = launch { settings.finishToggle(true) }
        started.await()
        assertEquals(Wave23ReminderStatusPresentation.Saving, settings.state.presentation())
        assertFalse(settings.state.enabled)
        assertFalse(settings.beginToggle(false))
        settings.save(false)
        settings.finishToggle(false)
        finish.complete(Unit)
        save.join()
        assertEquals(1, writes)
        assertTrue(settings.state.enabled)
        assertFalse(settings.state.busy)
    }

    @Test
    fun seededRefreshTransitionsMirrorFreshSnapshots() = runTest {
        val random = Random(2305)
        var snapshot = ReminderSettingsSnapshot(false, false, false, false)
        val settings = ReminderSettingsState(load = { snapshot }, persist = { snapshot.copy(failed = true) })
        repeat(256) {
            settings.save(false)
            assertTrue(settings.state.failed)
            snapshot = ReminderSettingsSnapshot(
                enabled = random.nextBoolean(),
                needsPermission = random.nextBoolean(),
                blocked = random.nextBoolean(),
                failed = random.nextBoolean(),
                readiness = ReminderReadiness.DuePending,
            )
            settings.refresh()
            assertEquals(snapshot.failed, settings.state.failed)
            assertEquals(snapshot.blocked, settings.state.blocked)
            assertEquals(snapshot.enabled, settings.state.enabled)
            assertEquals(snapshot.readiness, settings.state.readiness)
            assertEquals(!snapshot.failed && !snapshot.blocked, settings.state.showsSchedule())
        }
    }

    @Test
    fun restoredPermissionResultKeepsReservationAndCanRecoverLaunchFailure() = runTest {
        var writes = 0
        val snapshot = ReminderSettingsSnapshot(false, true, false, false)
        val settings = ReminderSettingsState(
            load = { snapshot },
            persist = {
                writes++
                snapshot.copy(enabled = it, needsPermission = false)
            },
        )
        settings.restorePermissionWait()
        settings.refresh()
        assertEquals(Wave23ReminderStatusPresentation.WaitingPermission, settings.state.presentation())
        assertFalse(settings.beginToggle(true))
        settings.finishToggle(true)
        assertEquals(1, writes)
        assertTrue(settings.state.enabled)
        settings.refresh()
        assertTrue(settings.beginToggle(true))
        settings.failToggle()
        assertEquals(Wave23ReminderStatusPresentation.Failed, settings.state.presentation())
        settings.refresh()
        assertEquals(Wave23ReminderStatusPresentation.Settled, settings.state.presentation())
    }
}
