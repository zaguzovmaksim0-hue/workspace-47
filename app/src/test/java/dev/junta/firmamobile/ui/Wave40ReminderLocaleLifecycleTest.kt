package dev.junta.firmamobile.ui

import android.Manifest
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.LocaleList
import android.provider.Settings
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ActivityScenario
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.ReminderReadiness
import dev.junta.firmamobile.certificate.ReminderSettingsSnapshot
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.time.LocalDate
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave40ReminderLocaleLifecycleTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun refreshReconcilesPendingEnableExactlyOnceWhenPermissionGrantedBeforeResult() = runTest {
        var snapshot = ReminderSettingsSnapshot(
            enabled = false,
            needsPermission = true,
            blocked = false,
            failed = false,
        )
        val persisted = mutableListOf<Boolean>()
        val settings = ReminderSettingsState(
            load = { snapshot },
            persist = {
                persisted += it
                snapshot = snapshot.copy(enabled = it)
                snapshot
            },
        )
        settings.restorePermissionWait()
        assertTrue(settings.state.busy)
        assertTrue(settings.state.waitingPermission)

        // Permission was granted externally / before recreation, while preference is still disabled.
        snapshot = snapshot.copy(needsPermission = false)
        settings.refresh()

        assertEquals(listOf(true), persisted)
        assertFalse(settings.state.busy)
        assertFalse(settings.state.waitingPermission)
        assertTrue(settings.state.enabled)
        assertEquals(Wave23ReminderStatusPresentation.Settled, settings.state.presentation())

        // A late permission callback must not persist a second time.
        settings.finishToggle(true)
        assertEquals(listOf(true), persisted)
        assertTrue(settings.beginToggle(false))
    }

    @Test
    fun reconciliationPropagatesCancellationAndCompletesOnNextResumeWithoutDuplicateWrites() = runTest {
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        var attempts = 0
        val committed = mutableListOf<Boolean>()
        var snapshot = ReminderSettingsSnapshot(
            enabled = false,
            needsPermission = false,
            blocked = false,
            failed = false,
        )
        val settings = ReminderSettingsState(
            load = { snapshot },
            persist = {
                attempts++
                if (attempts == 1) {
                    started.complete(Unit)
                    gate.await()
                }
                committed += it
                snapshot = snapshot.copy(enabled = it)
                snapshot
            },
        )
        settings.restorePermissionWait()
        var cancelled = false
        val job = launch {
            try {
                settings.refresh()
            } catch (e: CancellationException) {
                cancelled = true
                throw e
            }
        }
        started.await()
        // During persist, reconciliation must be in Saving phase (not dismiss-cancellable WaitingPermission).
        assertTrue(settings.state.busy)
        assertFalse(settings.state.waitingPermission)
        assertFalse(settings.beginToggle(false))

        // A late result arriving during the interrupted write cannot double-write.
        val generationDuringWrite = settings.toggleGeneration
        settings.finishToggle(true, expectedGeneration = generationDuringWrite)
        assertEquals(emptyList<Boolean>(), committed)

        job.cancel()
        job.join()

        assertTrue(cancelled)
        assertFalse(settings.state.busy)
        assertFalse(settings.state.waitingPermission)
        assertFalse(settings.state.failed)
        assertTrue(settings.hasPendingEnableIntent)

        // Next RESUMED refresh reconciles the preserved enable intent exactly once.
        settings.refresh()
        assertEquals(listOf(true), committed)
        assertTrue(settings.state.enabled)
        assertFalse(settings.state.busy)
        assertFalse(settings.hasPendingEnableIntent)

        // Subsequent refresh does not persist again.
        settings.refresh()
        assertEquals(listOf(true), committed)
    }

    @Test
    fun activityRecreationDuringInterruptedReconciliationPersistsEnableExactlyOnce() {
        var snapshot = ReminderSettingsSnapshot(
            enabled = false,
            needsPermission = true,
            blocked = false,
            failed = false,
        )
        val persistStarted = CompletableDeferred<Unit>()
        val persistGate = CompletableDeferred<Unit>()
        val committed = mutableListOf<Boolean>()
        var blockFirstPersist = true
        var requestCode: Int? = null
        lateinit var currentState: ReminderSettingsState
        lateinit var currentRegistry: ActivityResultRegistry

        fun attach(scenario: ActivityScenario<ComponentActivity>, registryBundle: Bundle? = null) {
            scenario.onActivity { activity ->
                currentState = ReminderSettingsState(
                    load = { snapshot },
                    persist = {
                        if (blockFirstPersist) {
                            blockFirstPersist = false
                            persistStarted.complete(Unit)
                            persistGate.await()
                        }
                        committed += it
                        snapshot = snapshot.copy(enabled = it)
                        snapshot
                    },
                )
                currentRegistry = object : ActivityResultRegistry() {
                    override fun <I, O> onLaunch(
                        code: Int,
                        contract: ActivityResultContract<I, O>,
                        input: I,
                        options: ActivityOptionsCompat?,
                    ) {
                        requestCode = code
                    }
                }
                registryBundle?.let { currentRegistry.onRestoreInstanceState(it) }
                val owner = object : ActivityResultRegistryOwner {
                    override val activityResultRegistry = currentRegistry
                }
                val boundState = currentState
                activity.setContentView(ComposeView(activity).apply {
                    id = android.R.id.custom
                    setContent {
                        CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                            JuntaFirmaTheme { certificateReminderSettings(boundState) {} }
                        }
                    }
                })
            }
        }

        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            attach(scenario)
            rule.waitUntil(timeoutMillis = 5_000) { currentState.state.isLoaded }
            rule.onNodeWithTag("open-certificate-reminder-settings").performClick()
            rule.onNodeWithTag("certificate-reminder-toggle").performClick()
            rule.waitUntil(timeoutMillis = 5_000) { requestCode != null }

            // Grant permission externally, then recreate so reconciliation starts and blocks in persist(true).
            snapshot = snapshot.copy(needsPermission = false)
            val saved1 = Bundle()
            scenario.onActivity { currentRegistry.onSaveInstanceState(saved1) }
            scenario.recreate()
            attach(scenario, saved1)
            rule.waitUntil(timeoutMillis = 5_000) { persistStarted.isCompleted }

            // Deliver callback during suspended persist AND close dialog before second recreation cancels write.
            scenario.onActivity { currentRegistry.dispatchResult(checkNotNull(requestCode), true) }
            rule.onNodeWithTag("certificate-reminder-close").performClick()
            rule.waitForIdle()
            assertEquals(emptyList<Boolean>(), committed)

            // Recreate with fresh ReminderSettingsState before persist commits; saved intent must complete once.
            val saved2 = Bundle()
            scenario.onActivity { currentRegistry.onSaveInstanceState(saved2) }
            scenario.recreate()
            attach(scenario, saved2)
            rule.waitUntil(timeoutMillis = 5_000) { currentState.state.enabled && !currentState.state.busy }
            assertEquals(listOf(true), committed)
        }
    }

    @Test
    fun callbackDrivenPersistSurvivesGatedRefreshAndActivityRecreation() {
        var snapshot = ReminderSettingsSnapshot(
            enabled = false,
            needsPermission = true,
            blocked = false,
            failed = false,
        )
        val loadStarted = CompletableDeferred<Unit>()
        val loadGate = CompletableDeferred<Unit>()
        val persistStarted = CompletableDeferred<Unit>()
        val persistGate = CompletableDeferred<Unit>()
        val committed = mutableListOf<Boolean>()
        var gateSecondLoad = false
        var gateFirstPersist = true
        var requestCode: Int? = null
        lateinit var currentState: ReminderSettingsState
        lateinit var currentRegistry: ActivityResultRegistry

        fun attach(scenario: ActivityScenario<ComponentActivity>, registryBundle: Bundle? = null) {
            scenario.onActivity { activity ->
                currentState = ReminderSettingsState(
                    load = {
                        if (gateSecondLoad) {
                            gateSecondLoad = false
                            loadStarted.complete(Unit)
                            loadGate.await()
                        }
                        snapshot
                    },
                    persist = {
                        if (gateFirstPersist) {
                            gateFirstPersist = false
                            persistStarted.complete(Unit)
                            persistGate.await()
                        }
                        committed += it
                        snapshot = snapshot.copy(enabled = it)
                        snapshot
                    },
                )
                currentRegistry = object : ActivityResultRegistry() {
                    override fun <I, O> onLaunch(
                        code: Int,
                        contract: ActivityResultContract<I, O>,
                        input: I,
                        options: ActivityOptionsCompat?,
                    ) {
                        requestCode = code
                    }
                }
                registryBundle?.let { currentRegistry.onRestoreInstanceState(it) }
                val owner = object : ActivityResultRegistryOwner {
                    override val activityResultRegistry = currentRegistry
                }
                val boundState = currentState
                activity.setContentView(ComposeView(activity).apply {
                    id = android.R.id.custom
                    setContent {
                        CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                            JuntaFirmaTheme { certificateReminderSettings(boundState) {} }
                        }
                    }
                })
            }
        }

        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            attach(scenario)
            rule.waitUntil(timeoutMillis = 5_000) { currentState.state.isLoaded }
            rule.onNodeWithTag("open-certificate-reminder-settings").performClick()
            rule.onNodeWithTag("certificate-reminder-toggle").performClick()
            rule.waitUntil(timeoutMillis = 5_000) { requestCode != null }

            // Recreate with gated load holding operations mutex.
            gateSecondLoad = true
            val saved1 = Bundle()
            scenario.onActivity { currentRegistry.onSaveInstanceState(saved1) }
            scenario.recreate()
            attach(scenario, saved1)
            rule.waitUntil(timeoutMillis = 5_000) { loadStarted.isCompleted }

            // Deliver granted callback while refresh holds mutex, then release load -> refresh returns while busy.
            snapshot = snapshot.copy(needsPermission = false)
            scenario.onActivity { currentRegistry.dispatchResult(checkNotNull(requestCode), true) }
            loadGate.complete(Unit)
            rule.waitUntil(timeoutMillis = 5_000) { persistStarted.isCompleted }
            assertEquals(emptyList<Boolean>(), committed)

            // Recreate before callback-driven persist commits; saved intent must survive and commit once.
            val saved2 = Bundle()
            scenario.onActivity { currentRegistry.onSaveInstanceState(saved2) }
            scenario.recreate()
            attach(scenario, saved2)
            rule.waitUntil(timeoutMillis = 5_000) { currentState.state.enabled && !currentState.state.busy }
            assertEquals(listOf(true), committed)
        }
    }

    @Test
    fun directCompletionAfterPrepareFalseClearsSavedIntentOnFailedSnapshot() {
        val snapshot = ReminderSettingsSnapshot(
            enabled = false,
            needsPermission = true,
            blocked = false,
            failed = false,
        )
        var persistCalls = 0
        lateinit var currentState: ReminderSettingsState

        fun attach(scenario: ActivityScenario<ComponentActivity>, needsPermission: Boolean) {
            scenario.onActivity { activity ->
                val currentSnapshot = snapshot.copy(needsPermission = needsPermission)
                currentState = ReminderSettingsState(
                    load = { currentSnapshot },
                    persist = {
                        persistCalls++
                        currentSnapshot.copy(failed = true)
                    },
                    preparePermissionRequest = { false },
                )
                val boundState = currentState
                activity.setContentView(ComposeView(activity).apply {
                    id = android.R.id.custom
                    setContent { JuntaFirmaTheme { certificateReminderSettings(boundState) {} } }
                })
            }
        }

        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            attach(scenario, needsPermission = true)
            rule.waitUntil(timeoutMillis = 5_000) { currentState.state.isLoaded }
            rule.onNodeWithTag("open-certificate-reminder-settings").performClick()
            rule.onNodeWithTag("certificate-reminder-toggle").performClick()
            rule.waitUntil(timeoutMillis = 5_000) { currentState.state.failed && !currentState.state.busy }
            assertEquals(1, persistCalls)

            // Recreating after terminal failed snapshot must not silently retry persist.
            scenario.recreate()
            attach(scenario, needsPermission = false)
            rule.waitUntil(timeoutMillis = 5_000) { currentState.state.isLoaded && !currentState.state.busy }
            assertEquals(1, persistCalls)
            assertFalse(currentState.state.enabled)
        }
    }

    @Test
    fun gatedLoadWithGrantedCallbackPersistsOnceWithoutEarlyBusyRelease() = runTest {
        val loadStarted = CompletableDeferred<Unit>()
        val loadGate = CompletableDeferred<Unit>()
        val persistStarted = CompletableDeferred<Unit>()
        val persistGate = CompletableDeferred<Unit>()
        var snapshot = ReminderSettingsSnapshot(
            enabled = false,
            needsPermission = false,
            blocked = false,
            failed = false,
        )
        val persisted = mutableListOf<Boolean>()
        val settings = ReminderSettingsState(
            load = {
                loadStarted.complete(Unit)
                loadGate.await()
                snapshot
            },
            persist = {
                persistStarted.complete(Unit)
                persistGate.await()
                persisted += it
                snapshot = snapshot.copy(enabled = it)
                snapshot
            },
        )
        settings.restorePermissionWait()
        val generation = settings.toggleGeneration

        // Refresh acquires operations mutex and suspends inside load().
        val refreshJob = launch { settings.refresh() }
        loadStarted.await()

        // Granted callback enters finishToggle -> persistToggle and waits on operations mutex.
        val callbackJob = launch {
            settings.finishToggle(enabled = true, denied = false, expectedGeneration = generation)
        }
        testScheduler.runCurrent()
        assertTrue(settings.state.busy)
        assertFalse(settings.state.waitingPermission)

        // Release load(): refresh must NOT start a competing reconcile write or clear busy.
        loadGate.complete(Unit)
        refreshJob.join()
        persistStarted.await()
        assertTrue(settings.state.busy)
        assertEquals(emptyList<Boolean>(), persisted)

        // Release callback-owned persist(): writes exactly once and settles cleanly.
        persistGate.complete(Unit)
        callbackJob.join()
        assertEquals(listOf(true), persisted)
        assertTrue(settings.state.enabled)
        assertFalse(settings.state.busy)
        assertFalse(settings.hasPendingEnableIntent)
    }

    @Test
    fun queuedPermissionCompletionCannotConsumeNewerGeneration() = runTest {
        val snapshot = ReminderSettingsSnapshot(
            enabled = false,
            needsPermission = true,
            blocked = false,
            failed = false,
        )
        val persisted = mutableListOf<Boolean>()
        val settings = ReminderSettingsState(
            load = { snapshot },
            persist = {
                persisted += it
                snapshot.copy(enabled = it, needsPermission = !it)
            },
        )
        settings.refresh()
        assertTrue(settings.beginToggle(true))
        val firstGeneration = settings.toggleGeneration

        // User dismisses before the queued completion executes, then starts a second toggle.
        settings.cancelToggle()
        assertTrue(settings.beginToggle(true))
        val secondGeneration = settings.toggleGeneration
        assertNotEquals(firstGeneration, secondGeneration)

        // Queued completion from the first generation must not consume the second reservation.
        settings.finishToggle(enabled = false, denied = true, expectedGeneration = firstGeneration)
        assertEquals(emptyList<Boolean>(), persisted)
        assertTrue(settings.state.waitingPermission)

        // Completion for the active second generation persists cleanly.
        settings.finishToggle(enabled = true, denied = false, expectedGeneration = secondGeneration)
        assertEquals(listOf(true), persisted)
        assertTrue(settings.state.enabled)
        assertFalse(settings.state.busy)
    }

    @Test
    fun dismissalDuringSuspendedPreparationPreventsObsoleteLaunch() {
        val prepareGate = CompletableDeferred<Boolean>()
        val launches = mutableListOf<Int>()
        val snapshot = ReminderSettingsSnapshot(
            enabled = false,
            needsPermission = true,
            blocked = false,
            failed = false,
        )
        val settings = ReminderSettingsState(
            load = { snapshot },
            persist = { snapshot.copy(enabled = it) },
            preparePermissionRequest = { prepareGate.await() },
        )
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?,
                ) {
                    launches += requestCode
                }
            }
        }
        rule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                JuntaFirmaTheme { certificateReminderSettings(settings) {} }
            }
        }
        rule.waitUntil(timeoutMillis = 5_000) { settings.state.isLoaded }
        rule.onNodeWithTag("open-certificate-reminder-settings").performClick()
        rule.onNodeWithTag("certificate-reminder-toggle").performClick()
        rule.waitForIdle()
        assertTrue(settings.state.waitingPermission)

        // Dismiss while preparePermissionRequest is still suspended.
        rule.onNodeWithTag("certificate-reminder-close").performClick()
        rule.waitForIdle()
        assertFalse(settings.state.busy)

        // Resume the obsolete preparation; it must not launch permission.
        prepareGate.complete(true)
        rule.waitForIdle()
        assertEquals(emptyList<Int>(), launches)
        assertFalse(settings.state.busy)
        assertFalse(settings.state.waitingPermission)
    }

    @Test
    fun lateResultFromDismissedRequestIsIgnoredAfterReopenAndRetry() {
        val snapshot = ReminderSettingsSnapshot(
            enabled = false,
            needsPermission = true,
            blocked = false,
            failed = false,
        )
        val persisted = mutableListOf<Boolean>()
        val launchedCodes = mutableListOf<Int>()
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                launchedCodes += requestCode
            }
        }
        val settings = ReminderSettingsState(
            load = { snapshot },
            persist = {
                persisted += it
                snapshot.copy(enabled = it, needsPermission = !it)
            },
        )
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = registry
        }
        rule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                JuntaFirmaTheme { certificateReminderSettings(settings) {} }
            }
        }
        rule.waitUntil(timeoutMillis = 5_000) { settings.state.isLoaded }
        rule.onNodeWithTag("open-certificate-reminder-settings").performClick()
        rule.onNodeWithTag("certificate-reminder-toggle").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { launchedCodes.size == 1 }
        rule.onNodeWithTag("certificate-reminder-toggle").assertIsNotEnabled()

        // Close without receiving result #1, then reopen and start request #2.
        rule.onNodeWithTag("certificate-reminder-close").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("open-certificate-reminder-settings").performClick()
        rule.onNodeWithTag("certificate-reminder-toggle").assertIsEnabled().performClick()
        rule.waitUntil(timeoutMillis = 5_000) { launchedCodes.size == 2 }
        assertNotEquals(launchedCodes[0], launchedCodes[1])

        // Late denial for request #1 must not affect request #2.
        registry.dispatchResult(launchedCodes[0], false)
        rule.waitForIdle()
        assertEquals(emptyList<Boolean>(), persisted)
        assertTrue(settings.state.waitingPermission)

        // Real grant for request #2 completes cleanly.
        registry.dispatchResult(launchedCodes[1], true)
        rule.waitUntil(timeoutMillis = 5_000) { settings.state.enabled && !settings.state.busy }
        assertEquals(listOf(true), persisted)
    }

    @Test
    fun permissionCallbackPersistenceFailurePublishesFailedStateWithoutStuckBusy() {
        val snapshot = ReminderSettingsSnapshot(
            enabled = false,
            needsPermission = true,
            blocked = false,
            failed = false,
        )
        val settings = ReminderSettingsState(
            load = { snapshot },
            persist = { throw IllegalStateException("Storage unavailable") },
        )
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?,
                ) {
                    dispatchResult(requestCode, true)
                }
            }
        }
        rule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                JuntaFirmaTheme { certificateReminderSettings(settings) {} }
            }
        }
        rule.waitUntil(timeoutMillis = 5_000) { settings.state.isLoaded }
        rule.onNodeWithTag("open-certificate-reminder-settings").performClick()
        rule.onNodeWithTag("certificate-reminder-toggle").assertIsEnabled().performClick()
        rule.waitForIdle()

        assertFalse(settings.state.busy)
        assertFalse(settings.state.waitingPermission)
        assertTrue(settings.state.failed)
        rule.onNodeWithTag("certificate-reminder-toggle").assertIsEnabled()
        rule.onNodeWithTag("certificate-reminder-retry").assertExists()
    }

    @Test
    fun permissionLauncherActivityNotFoundExceptionRecoversWithoutStuckBusy() {
        val snapshot = ReminderSettingsSnapshot(
            enabled = false,
            needsPermission = true,
            blocked = false,
            failed = false,
        )
        val settings = ReminderSettingsState(
            load = { snapshot },
            persist = { snapshot.copy(enabled = it) },
        )
        val launched = mutableListOf<Any?>()
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?,
                ) {
                    launched += input
                    throw ActivityNotFoundException("No permission handler")
                }
            }
        }
        rule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                JuntaFirmaTheme { certificateReminderSettings(settings) {} }
            }
        }
        rule.waitUntil(timeoutMillis = 5_000) { settings.state.isLoaded }
        rule.onNodeWithTag("open-certificate-reminder-settings").performClick()
        rule.onNodeWithTag("certificate-reminder-toggle").assertIsEnabled().performClick()
        rule.waitForIdle()

        assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), launched)
        assertFalse(settings.state.busy)
        assertFalse(settings.state.waitingPermission)
        assertTrue(settings.state.failed)
        rule.onNodeWithTag("certificate-reminder-toggle").assertIsEnabled()
        rule.onNodeWithTag("certificate-reminder-retry").assertExists()
    }

    @Test
    fun openNotificationSettingsFallsBackAndReturnsFalseWhenAllIntentsUnavailable() {
        val base = RuntimeEnvironment.getApplication()
        val attempted = mutableListOf<String?>()
        val fallbackContext = object : ContextWrapper(base) {
            override fun startActivity(intent: Intent) {
                attempted += intent.action
                if (intent.action == Settings.ACTION_APP_NOTIFICATION_SETTINGS) {
                    throw ActivityNotFoundException("No notification settings")
                }
            }
        }
        assertTrue(openNotificationSettings(fallbackContext))
        assertEquals(
            listOf(Settings.ACTION_APP_NOTIFICATION_SETTINGS, Settings.ACTION_APPLICATION_DETAILS_SETTINGS),
            attempted,
        )

        val blockedContext = object : ContextWrapper(base) {
            override fun startActivity(intent: Intent) {
                throw ActivityNotFoundException("No settings activity")
            }
        }
        assertFalse(openNotificationSettings(blockedContext))
    }

    @Test
    fun primaryLocaleFallsBackToDefaultWhenConfigurationHasEmptyLocaleList() {
        val populated = Configuration().apply { setLocales(LocaleList(Locale.CANADA_FRENCH)) }
        assertEquals(Locale.CANADA_FRENCH, primaryLocale(populated))

        val empty = Configuration().apply { setLocales(LocaleList.getEmptyLocaleList()) }
        assertEquals(Locale.getDefault(), primaryLocale(empty))
    }

    @Test
    fun reminderReadinessNextScheduledDoesNotCrashWithEmptyConfigurationLocales() {
        val emptyConfig = Configuration(RuntimeEnvironment.getApplication().resources.configuration).apply {
            setLocales(LocaleList.getEmptyLocaleList())
        }
        val state = CertificateReminderSettingsUiState(
            enabled = true,
            isLoaded = true,
            readiness = ReminderReadiness.NextScheduled(LocalDate.parse("2026-12-20")),
        )
        rule.setContent {
            CompositionLocalProvider(LocalConfiguration provides emptyConfig) {
                JuntaFirmaTheme { certificateReminderSettingsDialog(state, {}, {}, {}) }
            }
        }
        rule.onNodeWithTag("certificate-reminder-readiness").assertExists()
    }

    @Test
    fun desktopSiteReloadDialogIsScrollableWithMinimumTouchTargets() {
        val context = RuntimeEnvironment.getApplication()
        var confirmed = 0
        var cancelled = 0
        rule.setContent {
            JuntaFirmaTheme {
                DesktopSiteReloadDialog(onCancel = { cancelled++ }, onConfirm = { confirmed++ })
            }
        }
        rule.onNode(hasScrollAction()).assertExists()
        rule.onNodeWithText(context.getString(R.string.browser_action_reload))
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        rule.onNodeWithText(context.getString(R.string.cancel))
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, confirmed)
        assertEquals(1, cancelled)
    }

    @Test
    fun externalOwnerWindowUsesLatestCallbackOnDispose() {
        val events = mutableListOf<String>()
        val visible = mutableStateOf(true)
        val callback = mutableStateOf<(Long, View, Boolean?) -> Unit>({ gen, _, active ->
            events += "first:$gen:$active"
        })
        rule.setContent {
            if (visible.value) {
                ExternalOwnerWindow(generation = 7L, onWindow = callback.value)
            }
        }
        rule.waitForIdle()
        callback.value = { gen, _, active -> events += "second:$gen:$active" }
        rule.waitForIdle()
        visible.value = false
        rule.waitForIdle()

        assertEquals(listOf("first:7:true", "second:7:false"), events)
    }
}
