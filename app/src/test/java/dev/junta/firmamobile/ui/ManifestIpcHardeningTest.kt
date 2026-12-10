package dev.junta.firmamobile.ui

import android.Manifest
import android.app.Dialog
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import dev.junta.firmamobile.MainActivity
import dev.junta.firmamobile.certificate.CertificateReminderNotifications
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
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
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "es-rES-w400dp-h1200dp")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class ManifestIpcHardeningTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun mainActivityClearsTaskAffinityWithoutSingleTaskStackClearing() {
        val context = RuntimeEnvironment.getApplication()
        val info = context.packageManager.getActivityInfo(
            ComponentName(context, MainActivity::class.java),
            0,
        )

        assertTrue(info.taskAffinity.isNullOrEmpty())
        assertNotEquals(context.packageName, info.taskAffinity)
        // Keeping LAUNCH_MULTIPLE avoids finishing DocumentDownloadActivity above MainActivity on re-entry.
        assertEquals(ActivityInfo.LAUNCH_MULTIPLE, info.launchMode)
    }

    @Test
    fun reminderNotificationPendingIntentUsesLauncherContractWithoutClearTop() {
        val context = RuntimeEnvironment.getApplication()
        val notifications = context.getSystemService(NotificationManager::class.java)
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(notifications).setNotificationsEnabled(true)

        val reminder = CertificateReminderNotifications(context)
        reminder.ensureChannel()
        assertTrue(reminder.show(7))

        val notification = shadowOf(notifications).allNotifications.single()
        val pendingIntent = checkNotNull(notification.contentIntent)
        assertTrue(pendingIntent.isImmutable)

        val intent = shadowOf(pendingIntent).savedIntent
        assertEquals(MainActivity::class.java.name, intent.component?.className)
        assertEquals(Intent.ACTION_MAIN, intent.action)
        assertTrue(intent.hasCategory(Intent.CATEGORY_LAUNCHER))
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED != 0)
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP != 0)
        assertEquals(0, intent.flags and Intent.FLAG_ACTIVITY_CLEAR_TOP)
        assertNull(intent.extras)
    }

    @Test
    fun externalAppConsentDialogGuardsObscuredTouchesAllowsCleanTouchAndRestoresOnDismiss() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        val visible = mutableStateOf(true)
        var openClicks = 0
        rule.setContent {
            JuntaFirmaTheme {
                if (visible.value) {
                    ExternalAppConsentDialog(
                        details = ExternalAppConsentDetails(
                            "sede.example.es", "clave", "es.gob.clave", "web.example.es",
                        ),
                        onOpenApp = { openClicks++ },
                        onOpenWeb = {},
                        onCancel = { visible.value = false },
                    )
                }
            }
        }
        val openCenter = rule.onNodeWithTag("external-app-open")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInWindow
            .center
        lateinit var dialog: Dialog
        lateinit var window: Window
        lateinit var guardedView: View
        rule.runOnIdle {
            dialog = checkNotNull(ShadowDialog.getLatestDialog())
            window = checkNotNull(dialog.window)
            assertNotSame(dialog, window.callback)
            guardedView = checkNotNull(findObscuredTouchFilteredView(window.decorView))
            dispatchTap(window, openCenter, downTime = 100L, downFlags = MotionEvent.FLAG_WINDOW_IS_OBSCURED)
        }
        rule.runOnIdle {
            assertEquals(0, openClicks)
            dispatchTap(window, openCenter, downTime = 200L, downFlags = 0)
        }
        rule.runOnIdle {
            assertEquals(1, openClicks)
            visible.value = false
        }
        rule.runOnIdle {
            assertSame(dialog, window.callback)
            assertFalse(guardedView.filterTouchesWhenObscured)
        }
    }

    private fun dispatchTap(window: Window, position: Offset, downTime: Long, downFlags: Int) {
        assertTrue(dispatchTouch(window, MotionEvent.ACTION_DOWN, position, downTime, downFlags))
        assertTrue(dispatchTouch(window, MotionEvent.ACTION_UP, position, downTime, 0))
    }

    private fun dispatchTouch(
        window: Window,
        action: Int,
        position: Offset,
        downTime: Long,
        flags: Int,
    ): Boolean {
        val properties = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                toolType = MotionEvent.TOOL_TYPE_FINGER
            },
        )
        val coords = arrayOf(MotionEvent.PointerCoords().apply { x = position.x; y = position.y })
        val eventTime = if (action == MotionEvent.ACTION_DOWN) downTime else downTime + 20L
        val event = MotionEvent.obtain(
            downTime, eventTime, action, 1, properties, coords,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, flags,
        )
        return try {
            checkNotNull(window.callback).dispatchTouchEvent(event)
        } finally {
            event.recycle()
        }
    }

    private fun findObscuredTouchFilteredView(view: View): View? {
        if (view.filterTouchesWhenObscured) return view
        val group = view as? ViewGroup ?: return null
        for (index in 0 until group.childCount) {
            findObscuredTouchFilteredView(group.getChildAt(index))?.let { return it }
        }
        return null
    }
}
