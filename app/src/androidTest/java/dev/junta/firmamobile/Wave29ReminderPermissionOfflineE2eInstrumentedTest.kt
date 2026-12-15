package dev.junta.firmamobile

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Instrumentation
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.certificate.CertificateExpiryReminders
import dev.junta.firmamobile.certificate.CertificateReminderNotifications
import dev.junta.firmamobile.certificate.CertificateReminderReceiver
import dev.junta.firmamobile.certificate.NoOpCertificateUnlockCache
import dev.junta.firmamobile.certificate.PreferencesCertificateReferenceStore
import dev.junta.firmamobile.certificate.certificateReferenceDataStore
import kotlin.math.abs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real notification permission, reminder preferences and MainActivity; no certificate or portal is opened. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave29ReminderPermissionOfflineE2eInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val permission = Wave29NotificationPermission(instrumentation)
    private val system = Wave29NotificationSystem(instrumentation, permission)
    private val reminders = Wave29ReminderPreferences(context, system)

    @Test
    fun denialSettingsGrantAndRecreationAtBothFontScales() {
        check(BuildConfig.ALLOW_QA_PROFILES) { "Run only on the offline QA application" }
        val snapshot = reminders.snapshot()
        val rawScale = permission.shell("settings get system font_scale")
        val originalScale = rawScale.toFloatOrNull() ?: 1f
        check(rawScale == "null" || rawScale.toFloatOrNull()?.isFinite() == true)
        val originalPermission = permission.snapshot()
        wave22WithCleanup({ restoreFont(rawScale, originalScale) }) {
            system.withAccessibilityWindows {
                reminders.withIsolatedState(snapshot, { permission.restore(originalPermission) }) {
                    TestCertificateDependencies.install(unlockCache = NoOpCertificateUnlockCache).use {
                        for (scale in listOf(1f, 2f)) exercise(scale)
                    }
                }
            }
        }
    }

    private fun restoreFont(raw: String, scale: Float) {
        val command = if (raw == "null") "settings delete system font_scale"
        else "settings put system font_scale $raw"
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            permission.shell(command)
            assertEquals(raw, permission.shell("settings get system font_scale"))
            awaitActivityFontScale(rule, scenario, scale) { permission.shell(command) }
        }
    }

    private fun exercise(scale: Float) {
        permission.resetDenied()
        reminders.reset()
        val setCommand = "settings put system font_scale $scale"
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            permission.shell(setCommand)
            assertEquals(scale, permission.shell("settings get system font_scale").toFloat(), 0f)
            awaitActivityFontScale(rule, scenario, scale) { permission.shell(setCommand) }
            scenario.onActivity { assertEquals(scale, it.resources.configuration.fontScale, 0.01f) }
            openReminder(scale)
            denyAndRecover()
            assertEnabled()
            recreate(scenario, scale)
            assertEnabled()
            dialogNode(TOGGLE).performScrollTo().assertIsDisplayed().performClick()
            assertDisabled()
            recreate(scenario, scale)
            assertDisabled()
            dialogNode(CLOSE).assertIsDisplayed().performClick()
            dialogNode(TOGGLE).assertDoesNotExist()
            dialogNode(CLOSE).assertDoesNotExist()
            // The reminder now lives inside Settings. Close both layers before checking the Activity.
            // SecureSheet pins dismissal in its header, outside the scrolling settings body.
            val closeSettings = hasText(context.getString(R.string.v15_shell_close)) and
                !hasAnyAncestor(hasScrollAction())
            rule.onNode(closeSettings).assertIsDisplayed().assertIsEnabled().performClick()
            rule.onNodeWithTag("open-certificate-reminder-settings").assertDoesNotExist()
            rule.onNode(isDialog()).assertDoesNotExist()
            system.assertAppStaysForeground()
        }
    }

    private fun openReminder(scale: Float) {
        rule.waitUntil(timeoutMillis = TIMEOUT) {
            rule.onAllNodesWithTag("shell-settings").fetchSemanticsNodes().size == 1
        }
        if (rule.onAllNodesWithTag("open-certificate-reminder-settings").fetchSemanticsNodes().isEmpty()) {
            rule.onNodeWithTag("shell-settings").performClick()
        }
        val tile = hasTestTag("open-certificate-reminder-settings") and
            hasContentDescription(context.getString(R.string.certificate_reminder_settings))
        rule.waitUntil(timeoutMillis = TIMEOUT) { rule.onAllNodes(tile).fetchSemanticsNodes().size == 1 }
        rule.onNode(tile).performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        val toggle = dialogNode(TOGGLE)
        assertEquals(scale, toggle.fetchSemanticsNode().layoutInfo.density.fontScale, 0f)
        dialogNode(CLOSE).assertIsDisplayed()
    }

    private fun denyAndRecover() {
        assertDisabled()
        triggerPermissionToggle()
        system.denyPrompt()
        waitForStatus(R.string.wave12_cert_life_reminder_blocked)
        dialogNode(TOGGLE).performScrollTo().assertIsDisplayed().assertIsOff()
        assertFalse(permission.granted())
        reminders.assertState(false)
        dialogNode(READINESS).assertDoesNotExist()
        system.assertAppStaysForeground()

        dialogNode(SYSTEM_SETTINGS).performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        system.grantInSettings()
        waitForStatus(R.string.wave12_cert_life_reminder_off)
        assertDisabled()
        dialogNode(SYSTEM_SETTINGS).assertDoesNotExist()
        assertTrue(permission.granted())
        dialogNode(TOGGLE).performScrollTo().assertIsEnabled().performClick()
    }

    private fun recreate(scenario: ActivityScenario<MainActivity>, scale: Float) {
        dialogNode(CLOSE).assertIsDisplayed().performClick()
        scenario.recreate()
        openReminder(scale)
        system.assertAppStaysForeground()
    }

    private fun assertEnabled() {
        waitForStatus(R.string.wave12_cert_life_reminder_on)
        dialogNode(TOGGLE).performScrollTo().assertIsDisplayed().assertIsEnabled().assertIsOn()
        val hint = hasTestTag(READINESS) and hasText(context.getString(R.string.wave18_reminder_no_metadata))
        rule.onNode(hint and hasAnyAncestor(isDialog())).performScrollTo().assertIsDisplayed()
        dialogNode(SYSTEM_SETTINGS).assertDoesNotExist()
        reminders.assertState(true)
        system.assertAppStaysForeground()
    }

    private fun assertDisabled() {
        waitForStatus(R.string.wave12_cert_life_reminder_off)
        dialogNode(TOGGLE).performScrollTo().assertIsDisplayed().assertIsEnabled().assertIsOff()
        reminders.assertState(false)
        system.assertAppStaysForeground()
    }

    private fun triggerPermissionToggle() {
        dialogNode(TOGGLE).performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        rule.waitForIdle()
        val matcher = hasTestTag(TOGGLE) and
            hasText(context.getString(R.string.wave12_cert_life_reminder_off)) and
            hasAnyAncestor(isDialog())
        val deadline = SystemClock.elapsedRealtime() + TOGGLE_TRANSITION_WAIT_MILLIS
        while (SystemClock.elapsedRealtime() < deadline) {
            if (!system.isAppActive() || system.hasPermissionControllerWindow()) return
            val nodes = try {
                rule.onAllNodes(matcher).fetchSemanticsNodes()
            } catch (error: IllegalStateException) {
                if (error.message?.contains("No compose hierarchies") != true) throw error
                if (!system.isAppActive() || system.hasPermissionControllerWindow()) return
                SystemClock.sleep(POLL_MILLIS)
                continue
            }
            val node = nodes.singleOrNull() ?: return
            if (node.config.getOrNull(SemanticsProperties.Disabled) != null) return
            SystemClock.sleep(POLL_MILLIS)
        }
        if (!system.isAppActive() || system.hasPermissionControllerWindow()) return
        dialogNode(TOGGLE).performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        rule.waitForIdle()
    }

    private fun waitForStatus(resource: Int) {
        val matcher = hasTestTag(TOGGLE) and hasText(context.getString(resource)) and hasAnyAncestor(isDialog())
        rule.waitUntil(timeoutMillis = TIMEOUT) { rule.onAllNodes(matcher).fetchSemanticsNodes().size == 1 }
    }

    private fun dialogNode(tag: String): SemanticsNodeInteraction =
        rule.onNode(hasTestTag(tag) and hasAnyAncestor(isDialog()))
}

private data class Wave29ReminderSnapshot(
    val catalog: Preferences,
    val preferences: Map<String, *>,
    val channelImportance: Int?,
)

private class Wave29ReminderPreferences(
    private val context: Context,
    private val system: Wave29NotificationSystem,
) {
    private val preferences = context.getSharedPreferences("certificate_expiry_reminders", Context.MODE_PRIVATE)
    private val dataStore = context.certificateReferenceDataStore
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val channelId = CertificateReminderNotifications.CHANNEL_ID

    fun snapshot(): Wave29ReminderSnapshot = runBlocking {
        // Raw immutable DataStore snapshot preserves legacy keys, IDs, revisions and tombstones.
        Wave29ReminderSnapshot(
            withTimeout(TIMEOUT) { dataStore.data.first() },
            preferences.all.mapValues { (_, value) -> if (value is Set<*>) value.toSet() else value },
            notifications.getNotificationChannel(channelId)?.importance,
        )
    }

    fun withIsolatedState(snapshot: Wave29ReminderSnapshot, restorePermission: () -> Unit, exercise: () -> Unit) {
        // Keep reminders disabled until channel, permission and original catalog are back.
        var channelRestored = false
        var permissionRestored = false
        wave22WithCleanup({ restoreState(snapshot, channelRestored && permissionRestored) }) {
            wave22WithCleanup({
                restorePermission()
                permissionRestored = true
            }) {
                wave22WithCleanup({
                    restoreChannel(snapshot)
                    channelRestored = true
                }) {
                    reset()
                    setCatalog(emptyPreferences())
                    runBlocking {
                        val store = PreferencesCertificateReferenceStore(dataStore)
                        check(withTimeout(TIMEOUT) { store.readCatalog().entries.isEmpty() })
                    }
                    CertificateReminderNotifications(context).ensureChannel()
                    system.setChannelBlocked(false)
                    exercise()
                }
            }
        }
    }

    fun reset() {
        check(preferences.edit().clear().commit())
        runBlocking { withTimeout(TIMEOUT) { CertificateExpiryReminders(context).refresh(deliver = false) } }
        assertState(false)
    }

    fun assertState(enabled: Boolean) {
        assertEquals(enabled, CertificateExpiryReminders(context).isEnabled())
        assertEquals(enabled, preferences.getBoolean("enabled", false))
        // Production uses AlarmManager; a pending intent must not survive without metadata.
        val alarm = PendingIntent.getBroadcast(
            context, 0,
            Intent(context, CertificateReminderReceiver::class.java)
                .setAction(CertificateReminderReceiver.ACTION_REMIND),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        )
        assertNull("No certificate means no reminder alarm", alarm)
        assertFalse(notifications.activeNotifications.any { it.id == CertificateReminderNotifications.NOTIFICATION_ID })
    }

    private fun setCatalog(snapshot: Preferences) = runBlocking {
        withTimeout(TIMEOUT) {
            dataStore.updateData { snapshot }
            assertEquals(snapshot, dataStore.data.first())
        }
    }

    private fun restoreChannel(snapshot: Wave29ReminderSnapshot) {
        wave22WithCleanup({
            if (snapshot.channelImportance == null) {
                notifications.deleteNotificationChannel(channelId)
            } else {
                system.setChannelBlocked(snapshot.channelImportance == NotificationManager.IMPORTANCE_NONE)
            }
            assertEquals(snapshot.channelImportance, notifications.getNotificationChannel(channelId)?.importance)
        }) { reset() }
    }

    private fun restoreState(snapshot: Wave29ReminderSnapshot, reconcile: Boolean) {
        // Restore channel -> permission -> catalog -> preferences -> refresh -> repair raw snapshot drift.
        wave22WithCleanup({ restorePreferences(snapshot.preferences) }) { setCatalog(snapshot.catalog) }
        // An originally absent channel must stay absent; reset already withdrew test alarms.
        if (reconcile && snapshot.channelImportance != null) {
            wave22WithCleanup({ restoreRawSnapshots(snapshot) }) {
                runBlocking { withTimeout(TIMEOUT) { CertificateExpiryReminders(context).refresh(deliver = false) } }
            }
        }
    }

    private fun restoreRawSnapshots(snapshot: Wave29ReminderSnapshot) {
        wave22WithCleanup({
            if (preferences.all != snapshot.preferences) restorePreferences(snapshot.preferences)
        }) {
            val catalog = runBlocking { withTimeout(TIMEOUT) { dataStore.data.first() } }
            if (catalog != snapshot.catalog) setCatalog(snapshot.catalog)
        }
        assertEquals(snapshot.catalog, runBlocking { withTimeout(TIMEOUT) { dataStore.data.first() } })
        assertEquals(snapshot.preferences, preferences.all)
    }

    private fun restorePreferences(initial: Map<String, *>) {
        val editor = preferences.edit().clear()
        initial.forEach { (key, value) ->
            when (value) {
                is Boolean -> editor.putBoolean(key, value)
                is String -> editor.putString(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> editor.putStringSet(key, value.map { it as String }.toSet())
                else -> error("Unsupported reminder preference type for $key")
            }
        }
        check(editor.commit())
        assertEquals(initial, preferences.all)
    }
}

private data class Wave29PermissionSnapshot(val granted: Boolean, val flags: Set<String>)

private class Wave29NotificationPermission(instrumentation: Instrumentation) {
    private val context = instrumentation.targetContext
    private val automation = instrumentation.uiAutomation
    private val packageName = context.packageName
    private val user = Process.myUserHandle().hashCode()
    private val permission = Manifest.permission.POST_NOTIFICATIONS
    private val flagNames = mapOf("USER_SET" to "user-set", "USER_FIXED" to "user-fixed")

    fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
            .bufferedReader().use { it.readText().trim() }

    fun granted() = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun snapshot(): Wave29PermissionSnapshot {
        val dump = shell("dumpsys package $packageName")
        val users = Regex("(?m)^\\s*User (\\d+):.*$").findAll(dump).toList()
        val section = users.indexOfFirst { it.groupValues[1] == user.toString() }
        check(section >= 0) { "Missing current user in package dump" }
        val start = users[section].range.last + 1
        val end = users.getOrNull(section + 1)?.range?.first ?: dump.length
        val line = dump.substring(start, end).lineSequence().single {
            it.trimStart().startsWith("$permission: granted=")
        }
        val flags = flagNames.keys.filter { it in line }.toSet()
        return Wave29PermissionSnapshot(granted(), flags)
    }

    fun resetDenied() {
        if (granted()) revokeWithoutKilling()
        shell("pm clear-permission-flags --user $user $packageName $permission user-set user-fixed")
        assertEquals(Wave29PermissionSnapshot(false, emptySet()), snapshot())
    }

    fun restore(original: Wave29PermissionSnapshot) {
        if (original.granted && !granted()) automation.grantRuntimePermission(packageName, permission)
        if (!original.granted && granted()) revokeWithoutKilling()
        shell("pm clear-permission-flags --user $user $packageName $permission user-set user-fixed")
        original.flags.forEach { flag ->
            shell("pm set-permission-flags --user $user $packageName $permission ${flagNames.getValue(flag)}")
        }
        assertEquals(original, snapshot())
    }

    private fun revokeWithoutKilling() {
        // API 36 CTS TestApi: ordinary pm revoke can terminate the instrumented target process.
        // am instrument permits TestApi access by default; no production API or policy is changed.
        val manager = checkNotNull(context.getSystemService("permission"))
        automation.adoptShellPermissionIdentity(
            "android.permission.REVOKE_POST_NOTIFICATIONS_WITHOUT_KILL",
            "android.permission.REVOKE_RUNTIME_PERMISSIONS",
        )
        try {
            manager.javaClass.getMethod(
                "revokePostNotificationPermissionWithoutKillForTest", String::class.java, Int::class.javaPrimitiveType,
            ).invoke(manager, packageName, user)
        } finally {
            automation.dropShellPermissionIdentity()
        }
        assertFalse(granted())
    }
}

/** UiAutomation keeps the test APK dependencies unchanged; system selectors are locale-independent. */
private class Wave29NotificationSystem(
    instrumentation: Instrumentation,
    private val permission: Wave29NotificationPermission,
) {
    private val context = instrumentation.targetContext
    private val packageName = context.packageName
    private val automation = instrumentation.uiAutomation
    private val notifications = context.getSystemService(NotificationManager::class.java)

    fun withAccessibilityWindows(exercise: () -> Unit) {
        val originalFlags = automation.serviceInfo.flags
        wave22WithCleanup({
            automation.serviceInfo = automation.serviceInfo.apply { flags = originalFlags }
            assertEquals(originalFlags, automation.serviceInfo.flags)
        }) {
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                    AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            exercise()
        }
    }

    fun isAppActive(): Boolean = automation.rootInActiveWindow?.packageName?.toString() == packageName

    fun hasPermissionControllerWindow(): Boolean =
        automation.windows.any { it.root?.packageName?.toString().orEmpty().endsWith(".permissioncontroller") }

    fun denyPrompt() {
        var attempted = false
        var lastAttemptAt = Long.MIN_VALUE
        var useTapFallback = false
        waitFor("permission denial and app foreground") {
            if (
                attempted &&
                !permission.granted() &&
                isAppActive() &&
                !hasPermissionControllerWindow() &&
                "USER_SET" in permission.snapshot().flags
            ) {
                return@waitFor true
            }
            val now = SystemClock.elapsedRealtime()
            if (lastAttemptAt == Long.MIN_VALUE || now - lastAttemptAt >= DENY_RETRY_MILLIS) {
                val target = readyNode(::findDenyButton)
                if (target != null) {
                    val clicked = !useTapFallback && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    var acted = clicked
                    if (!clicked) {
                        val bounds = Rect()
                        target.getBoundsInScreen(bounds)
                        if (!bounds.isEmpty) {
                            permission.shell("input tap ${bounds.centerX()} ${bounds.centerY()}")
                            acted = true
                        }
                    }
                    if (acted) {
                        attempted = true
                        useTapFallback = !useTapFallback
                        lastAttemptAt = now
                    }
                }
            }
            false
        }
        assertTrue("The actual deny action must set USER_SET", "USER_SET" in permission.snapshot().flags)
    }

    private fun findDenyButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val owner = root.packageName?.toString().orEmpty()
        if (!owner.endsWith(".permissioncontroller")) return null
        // The Google controller uses the AOSP resource namespace, not its runtime package.
        val packages = listOf("com.android.permissioncontroller", owner).distinct()
        val ordinary = findClickableById(root, packages, "permission_deny_button")
        val byId = ordinary.ifEmpty {
            findClickableById(root, packages, "permission_deny_and_dont_ask_again_button")
        }
        val candidates = byId.ifEmpty { findDenyButtonsByText(root) }
        val candidate = candidates.singleOrNull()
        return when {
            candidate?.isReadyToTap() == true -> candidate
            candidate != null -> {
                scrollNodeIntoView(candidate)
                null
            }
            candidates.isEmpty() -> {
                findScrollable(root)?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                null
            }
            else -> null
        }
    }

    private fun findClickableById(
        root: AccessibilityNodeInfo,
        packages: List<String>,
        id: String,
    ): List<AccessibilityNodeInfo> = packages
        .flatMap { root.findAccessibilityNodeInfosByViewId("$it:id/$id") }
        .mapNotNull(::clickableTarget)
        .distinct()

    private fun scrollNodeIntoView(node: AccessibilityNodeInfo) {
        if (node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)) return
        var ancestor = node.parent
        while (ancestor != null) {
            if (ancestor.isScrollable) {
                ancestor.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                return
            }
            ancestor = ancestor.parent
        }
    }

    private fun findScrollable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (root.isScrollable) return root
        for (index in 0 until root.childCount) {
            val child = root.getChild(index) ?: continue
            findScrollable(child)?.let { return it }
        }
        return null
    }

    fun grantInSettings() {
        tapWhenReady("Settings notification master switch") { root -> notificationSwitch(root, false) }
        waitFor("notification permission granted from Android Settings") { permission.granted() }
        // Shell input crosses the Settings/app UID boundary; Espresso back is not used.
        permission.shell("input keyevent KEYCODE_BACK")
        assertAppStaysForeground()
    }

    fun setChannelBlocked(blocked: Boolean) {
        val channelId = CertificateReminderNotifications.CHANNEL_ID
        fun isBlocked() = checkNotNull(notifications.getNotificationChannel(channelId)).importance ==
            NotificationManager.IMPORTANCE_NONE
        if (isBlocked() == blocked) return
        // Channel controls are unavailable while the app-wide permission is denied.
        // The outer cleanup restores the original permission and flags after the channel.
        if (!permission.granted()) permission.restore(permission.snapshot().copy(granted = true))
        val intent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            .putExtra(Settings.EXTRA_CHANNEL_ID, channelId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val channelName = checkNotNull(notifications.getNotificationChannel(channelId)).name.toString()
        context.startActivity(intent)
        try {
            tapWhenReady("Settings reminder channel master switch") { root ->
                if (root.findAccessibilityNodeInfosByText(channelName).any { it.text?.toString() == channelName }) {
                    notificationSwitch(root, blocked)
                } else null
            }
            waitFor("reminder channel blocked=$blocked") { isBlocked() == blocked }
        } finally {
            if (automation.rootInActiveWindow?.packageName?.toString() == SETTINGS_PACKAGE) {
                permission.shell("input keyevent KEYCODE_BACK")
            }
        }
    }

    private fun notificationSwitch(root: AccessibilityNodeInfo, checked: Boolean): AccessibilityNodeInfo? {
        if (root.packageName.toString() != SETTINGS_PACKAGE) return null
        // Only the Settings/SettingsLib main switch bar, never an unrelated preference row.
        val bar = listOf("main_switch_bar", "settingslib_main_switch_bar", "switch_bar")
            .flatMap { root.findAccessibilityNodeInfosByViewId("$SETTINGS_PACKAGE:id/$it") }
            .filter { it.isVisibleToUser && it.isEnabled }
            .distinct()
            .singleOrNull() ?: return null
        val switches = listOf("android:id/switch_widget", "$SETTINGS_PACKAGE:id/switch_widget")
            .flatMap { bar.findAccessibilityNodeInfosByViewId(it) }
            .filter { it.isVisibleToUser && it.isEnabled && it.isCheckable }
            .distinct()
        val state = switches.singleOrNull() ?: bar.takeIf { it.isCheckable } ?: return null
        if (state.isChecked != checked) return null
        return when {
            state.isClickable -> state
            bar.isClickable -> bar
            else -> null
        }
    }

    fun assertAppStaysForeground() {
        var since: Long? = null
        var seenApp = false
        waitFor("stable app foreground without implicit permission relaunch") {
            val owner = automation.rootInActiveWindow?.packageName?.toString()
            val now = SystemClock.elapsedRealtime()
            if (owner == packageName) {
                seenApp = true
                val start = since ?: now.also { since = it }
                now - start >= QUIET_MILLIS
            } else {
                if (seenApp && owner != null) {
                    assertEquals("Unexpected implicit permission relaunch", packageName, owner)
                }
                since = null
                false
            }
        }
    }

    private fun waitFor(description: String, ready: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + TIMEOUT
        do {
            if (ready()) return
            SystemClock.sleep(POLL_MILLIS)
        } while (SystemClock.elapsedRealtime() < deadline)
        val permInfo = runCatching { permission.snapshot().toString() }
            .getOrElse { "perm_error=${it.javaClass.simpleName}: ${it.message}" }
        error("Timed out: $description (${accessibilitySnapshot(automation)}, perm=$permInfo)")
    }

    private fun AccessibilityNodeInfo.isReadyToTap() = isVisibleToUser && isEnabled && isClickable

    private fun readyNode(select: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        val active = automation.rootInActiveWindow?.let(select)
        if (active?.isReadyToTap() == true) return active
        return automation.windows.mapNotNull { it.root?.let(select) }
            .filter { it.isReadyToTap() }
            .distinct()
            .singleOrNull()
    }

    private fun tapWhenReady(description: String, select: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?) {
        waitFor(description) {
            if (readyNode(select) == null) return@waitFor false
            // Read the current window again; an old node may move during Settings layout.
            val fresh = readyNode(select) ?: return@waitFor false
            val bounds = Rect()
            fresh.getBoundsInScreen(bounds)
            if (bounds.isEmpty) return@waitFor false
            permission.shell("input tap ${bounds.centerX()} ${bounds.centerY()}")
            true
        }
    }
}

private fun <A : ComponentActivity> awaitActivityFontScale(
    rule: ComposeTestRule,
    scenario: ActivityScenario<A>,
    scale: Float,
    reapply: () -> Unit,
) {
    val applied = {
        var ready = false
        scenario.onActivity { ready = abs(it.resources.configuration.fontScale - scale) < 0.01f }
        ready
    }
    try {
        rule.waitUntil(timeoutMillis = FONT_SCALE_RETRY_MILLIS, condition = applied)
    } catch (_: ComposeTimeoutException) {
        reapply()
        scenario.recreate()
        rule.waitUntil(timeoutMillis = TIMEOUT, condition = applied)
    }
}

private fun clickableTarget(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
    var current: AccessibilityNodeInfo? = node
    while (current != null) {
        if (current.isEnabled && current.isClickable) return current
        current = current.parent
    }
    return null
}

private fun findDenyButtonsByText(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
    val matches = mutableListOf<AccessibilityNodeInfo>()
    collectDenyTextMatches(root, matches)
    return matches.mapNotNull(::clickableTarget).distinct()
}

private fun collectDenyTextMatches(node: AccessibilityNodeInfo, matches: MutableList<AccessibilityNodeInfo>) {
    val matched = listOfNotNull(node.text, node.contentDescription).any { raw ->
        raw.toString().replace('\u2019', '\'').trim().lowercase() in DENY_BUTTON_LABELS
    }
    if (matched) matches += node
    for (index in 0 until node.childCount) {
        node.getChild(index)?.let { collectDenyTextMatches(it, matches) }
    }
}

private fun accessibilitySnapshot(automation: UiAutomation): String = runCatching {
    val active = automation.rootInActiveWindow?.packageName?.toString()
    val windows = automation.windows.mapNotNull { it.root?.packageName?.toString() }.distinct()
    val controllerRoot = automation.windows.mapNotNull { it.root }
        .firstOrNull { it.packageName?.toString().orEmpty().endsWith(".permissioncontroller") }
        ?: automation.rootInActiveWindow?.takeIf {
            it.packageName?.toString().orEmpty().endsWith(".permissioncontroller")
        }
    val nodes = controllerRoot?.let { collectDiagnosticNodes(it) }.orEmpty()
    "active=$active, windows=$windows, controllerNodes=$nodes"
}.getOrElse { failure ->
    "snapshot_error=${failure.javaClass.simpleName}: ${failure.message}"
}

private fun collectDiagnosticNodes(root: AccessibilityNodeInfo): List<String> {
    val summary = mutableListOf<String>()
    fun walk(node: AccessibilityNodeInfo) {
        if (summary.size >= MAX_DIAGNOSTIC_NODES) return
        val id = node.viewIdResourceName?.substringAfter(":id/", node.viewIdResourceName)
        val text = node.text?.toString()?.take(MAX_DIAGNOSTIC_TEXT)
        if (node.isClickable || id != null || !text.isNullOrBlank()) {
            summary += "id=$id text=$text vis=${node.isVisibleToUser} clk=${node.isClickable} en=${node.isEnabled}"
        }
        for (index in 0 until node.childCount) {
            node.getChild(index)?.let(::walk)
        }
    }
    walk(root)
    return summary
}

private val DENY_BUTTON_LABELS = setOf(
    "don't allow",
    "deny",
    "deny & don't ask again",
    "no permitir",
    "no permetre",
    "ez baimendu",
    "non permitir",
)
private const val SETTINGS_PACKAGE = "com.android.settings"
private const val TIMEOUT = 45_000L
private const val FONT_SCALE_RETRY_MILLIS = 5_000L
private const val MAX_DIAGNOSTIC_NODES = 12
private const val MAX_DIAGNOSTIC_TEXT = 40
private const val QUIET_MILLIS = 800L
private const val TOGGLE_TRANSITION_WAIT_MILLIS = 2_000L
private const val DENY_RETRY_MILLIS = 1_000L
private const val POLL_MILLIS = 100L
private const val TOGGLE = "certificate-reminder-toggle"
private const val CLOSE = "certificate-reminder-close"
private const val READINESS = "certificate-reminder-readiness"
private const val SYSTEM_SETTINGS = "certificate-reminder-system-settings"
