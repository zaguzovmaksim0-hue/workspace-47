package dev.junta.firmamobile

import android.Manifest
import android.app.Instrumentation
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
    private val reminders = Wave29ReminderPreferences(context)

    @Test
    fun denialSettingsGrantAndRecreationAtBothFontScales() {
        check(BuildConfig.ALLOW_QA_PROFILES) { "Run only on the offline QA application" }
        reminders.requireEmptyCatalog()
        val rawScale = permission.shell("settings get system font_scale")
        val originalScale = context.resources.configuration.fontScale
        check(rawScale == "null" || rawScale.toFloatOrNull()?.isFinite() == true)
        val originalPermission = permission.snapshot()
        wave22WithCleanup({ restoreFont(rawScale, originalScale) }) {
            wave22WithCleanup({ permission.restore(originalPermission) }) {
                wave22WithCleanup({ reminders.restore() }) {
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
        permission.shell(command)
        assertEquals(raw, permission.shell("settings get system font_scale"))
        rule.waitUntil(timeoutMillis = TIMEOUT) { context.resources.configuration.fontScale == scale }
    }

    private fun exercise(scale: Float) {
        permission.resetDenied()
        reminders.reset()
        permission.shell("settings put system font_scale $scale")
        assertEquals(scale, permission.shell("settings get system font_scale").toFloat(), 0f)
        rule.waitUntil(timeoutMillis = TIMEOUT) { context.resources.configuration.fontScale == scale }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { assertEquals(scale, it.resources.configuration.fontScale, 0f) }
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
            rule.onNode(isDialog()).assertDoesNotExist()
            system.assertAppStaysForeground()
        }
    }

    private fun openReminder(scale: Float) {
        // This production tile/tag is unchanged in both the base and PR #705 home.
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
        dialogNode(TOGGLE).performClick()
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

    private fun waitForStatus(resource: Int) {
        val matcher = hasTestTag(TOGGLE) and hasText(context.getString(resource)) and hasAnyAncestor(isDialog())
        rule.waitUntil(timeoutMillis = TIMEOUT) { rule.onAllNodes(matcher).fetchSemanticsNodes().size == 1 }
    }

    private fun dialogNode(tag: String): SemanticsNodeInteraction =
        rule.onNode(hasTestTag(tag) and hasAnyAncestor(isDialog()))
}

private class Wave29ReminderPreferences(private val context: Context) {
    private val preferences = context.getSharedPreferences("certificate_expiry_reminders", Context.MODE_PRIVATE)
    private val initial = preferences.all
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val channelId = CertificateReminderNotifications.CHANNEL_ID
    private val initialChannel = notifications.getNotificationChannel(channelId)

    fun requireEmptyCatalog() = runBlocking {
        val store = PreferencesCertificateReferenceStore(context.certificateReferenceDataStore)
        check(withTimeout(TIMEOUT) { store.readCatalog().entries.isEmpty() }) {
            "The QA certificate catalog must be empty; real certificates are never modified"
        }
        check(initialChannel?.importance != NotificationManager.IMPORTANCE_NONE) {
            "The QA reminder channel must not be independently blocked"
        }
    }

    fun reset() {
        check(preferences.edit().clear().commit())
        runBlocking { withTimeout(TIMEOUT) { CertificateExpiryReminders(context).refresh() } }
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

    fun restore() {
        wave22WithCleanup({
            if (initialChannel == null) notifications.deleteNotificationChannel(channelId)
        }) {
            wave22WithCleanup({ restorePreferences() }) { reset() }
        }
    }

    private fun restorePreferences() {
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
    private val packageName = instrumentation.targetContext.packageName
    private val automation = instrumentation.uiAutomation

    fun denyPrompt() {
        val button = waitForNode("permission controller deny button") { root ->
            val owner = root.packageName.toString()
            if (owner.endsWith(".permissioncontroller")) {
                root.findAccessibilityNodeInfosByViewId("$owner:id/permission_deny_button").singleOrNull()
            } else null
        }
        tap(button)
        waitFor("permission denial and app foreground") {
            !permission.granted() && automation.rootInActiveWindow?.packageName?.toString() == packageName
        }
        assertTrue("The actual deny action must set USER_SET", "USER_SET" in permission.snapshot().flags)
    }

    fun grantInSettings() {
        val button = waitForNode("Settings notification master switch") { root ->
            if (root.packageName.toString() != "com.android.settings") null
            else notificationSwitch(root)
        }
        tap(button)
        waitFor("notification permission granted from Android Settings") { permission.granted() }
        // Shell input crosses the Settings/app UID boundary; Espresso back is not used.
        permission.shell("input keyevent KEYCODE_BACK")
        waitFor("return to MainActivity") {
            automation.rootInActiveWindow?.packageName?.toString() == packageName
        }
    }

    private fun notificationSwitch(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        // SettingsLib may expose the whole MainSwitchBar instead of its nested switch.
        val bar = root.findAccessibilityNodeInfosByViewId("com.android.settings:id/settingslib_main_switch_bar")
            .singleOrNull()?.takeIf { it.isVisibleToUser && it.isEnabled }
        return bar ?: listOf(
            "android:id/switch_widget",
            "com.android.settings:id/switch_widget",
            "com.android.settings:id/switchWidget",
        ).asSequence()
            .flatMap { root.findAccessibilityNodeInfosByViewId(it).asSequence() }
            .filter { it.isVisibleToUser && it.isEnabled && it.isCheckable }
            .firstOrNull { !it.isChecked }
    }

    fun assertAppStaysForeground() {
        val deadline = SystemClock.elapsedRealtime() + QUIET_MILLIS
        while (SystemClock.elapsedRealtime() < deadline) {
            assertEquals(
                "Unexpected implicit permission relaunch", packageName,
                automation.rootInActiveWindow?.packageName?.toString(),
            )
            SystemClock.sleep(POLL_MILLIS)
        }
    }

    private fun waitForNode(
        description: String,
        select: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?,
    ): AccessibilityNodeInfo {
        var result: AccessibilityNodeInfo? = null
        waitFor(description) {
            result = automation.rootInActiveWindow?.let(select)
            result != null
        }
        return checkNotNull(result)
    }

    private fun waitFor(description: String, ready: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + TIMEOUT
        while (!ready() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(POLL_MILLIS)
        assertTrue("Timed out: $description", ready())
    }

    private fun tap(node: AccessibilityNodeInfo) {
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        check(!bounds.isEmpty)
        permission.shell("input tap ${bounds.centerX()} ${bounds.centerY()}")
    }
}

private const val TIMEOUT = 25_000L
private const val QUIET_MILLIS = 800L
private const val POLL_MILLIS = 100L
private const val TOGGLE = "certificate-reminder-toggle"
private const val CLOSE = "certificate-reminder-close"
private const val READINESS = "certificate-reminder-readiness"
private const val SYSTEM_SETTINGS = "certificate-reminder-system-settings"
