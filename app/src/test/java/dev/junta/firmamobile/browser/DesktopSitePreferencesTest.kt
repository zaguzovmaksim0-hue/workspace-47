package dev.junta.firmamobile.browser

import android.content.Context
import dev.junta.firmamobile.profile.ProfileId
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class DesktopSitePreferencesTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val first = ProfileId("unizar-tramitador")
    private val second = ProfileId("carne-joven-andalucia")
    private val unknown = ProfileId("unknown-wave15-test")
    private val storage get() = context.getSharedPreferences("desktop_site_v1", Context.MODE_PRIVATE)

    @Before
    fun clear() {
        storage.edit().clear().commit()
    }

    @Test
    fun defaultsAndPersistenceAreIndependent() = runBlocking {
        val preferences = DesktopSitePreferences(context)
        assertFalse(preferences.initialMode(first))
        assertFalse(preferences.initialMode(second))
        preferences.rememberMode(first, true)
        assertTrue(DesktopSitePreferences(context).initialMode(first))
        assertFalse(DesktopSitePreferences(context).initialMode(second))
        preferences.rememberMode(second, true)
        preferences.rememberMode(first, false)
        assertFalse(DesktopSitePreferences(context).initialMode(first))
        assertTrue(DesktopSitePreferences(context).initialMode(second))
        assertEquals(setOf(first.value, second.value), storage.all.keys)
    }

    @Test
    fun seededChangesNeverPersistUnknownPublicOrPopupModes() = runBlocking {
        val random = Random(1502)
        val expected = mutableMapOf(first to false, second to false)
        repeat(128) {
            val id = listOf(first, second, unknown, null).random(random)
            val mode = random.nextBoolean()
            val popup = random.nextBoolean()
            val preferences = DesktopSitePreferences(context)
            val before = storage.all.toMap()
            if (popup) assertEquals(mode, preferences.initialMode(id, inheritedPopupMode = mode))
            preferences.rememberMode(id, mode, isPopup = popup)
            if (!popup && id in expected) {
                expected[checkNotNull(id)] = mode
            } else {
                assertEquals(before, storage.all)
            }
            expected.forEach { (key, value) ->
                assertEquals(value, DesktopSitePreferences(context).initialMode(key))
            }
            assertFalse(preferences.initialMode(null))
            assertFalse(preferences.initialMode(unknown))
        }
    }
}
