package dev.junta.firmamobile.profile

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

// The production Application migrates this same key asynchronously during startup.
// Let the fixture own the migration, including the persisted state before the first reset.
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class ProfileScopePreferencesTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val storage get() = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    @Before
    fun clearStorage() {
        assertEquals(Application::class.java, context.javaClass)
        assertTrue(storage.edit().clear().commit())
    }

    @Test
    fun defaultsToFalseAndResetIsNoOpWithoutWritingKey() {
        val preferences = ProfileScopePreferences(context)
        assertFalse(preferences.verifiedOnly())
        assertFalse(preferences.resetVerifiedOnly())
        assertFalse(preferences.verifiedOnly())
        assertFalse(storage.contains(VERIFIED_ONLY_KEY))
    }

    @Test
    fun setVerifiedOnlyPersistsAcrossInstancesAndWrappedContext() {
        val wrapped = object : ContextWrapper(context) {}
        val writer = ProfileScopePreferences(wrapped)

        assertTrue(writer.setVerifiedOnly(true))
        assertTrue(writer.verifiedOnly())
        assertTrue(ProfileScopePreferences(context).verifiedOnly())
        assertEquals(true, storage.getBoolean(VERIFIED_ONLY_KEY, false))

        assertTrue(writer.setVerifiedOnly(false))
        assertFalse(writer.verifiedOnly())
        assertFalse(ProfileScopePreferences(context).verifiedOnly())
        assertEquals(false, storage.getBoolean(VERIFIED_ONLY_KEY, true))
    }

    @Test
    fun resetVerifiedOnlyClearsTrueOnceAndPreservesUnrelatedKeys() {
        assertTrue(storage.edit().putBoolean(VERIFIED_ONLY_KEY, true).putString(UNRELATED_KEY, "keep").commit())
        val preferences = ProfileScopePreferences(context)

        assertTrue(preferences.verifiedOnly())
        assertTrue(preferences.resetVerifiedOnly())
        assertFalse(preferences.verifiedOnly())
        assertFalse(preferences.resetVerifiedOnly())
        assertFalse(preferences.verifiedOnly())
        assertEquals("keep", storage.getString(UNRELATED_KEY, null))
    }

    @Test
    fun seededOperationsMatchReferenceStateMachineAcross256Steps() {
        val random = Random(SEED)
        assertTrue(storage.edit().putString(UNRELATED_KEY, "sentinel").commit())
        var expected = false

        repeat(STEPS) {
            val preferences = ProfileScopePreferences(context)
            when (random.nextInt(4)) {
                0 -> {
                    assertTrue(preferences.setVerifiedOnly(true))
                    expected = true
                }
                1 -> {
                    assertTrue(preferences.setVerifiedOnly(false))
                    expected = false
                }
                2 -> {
                    val migrated = preferences.resetVerifiedOnly()
                    assertEquals(expected, migrated)
                    expected = false
                }
                else -> assertEquals(expected, preferences.verifiedOnly())
            }
            assertEquals(expected, ProfileScopePreferences(context).verifiedOnly())
            assertEquals("sentinel", storage.getString(UNRELATED_KEY, null))
        }
    }

    private companion object {
        const val SEED = 13027
        const val STEPS = 256
        const val PREFERENCES_NAME = "profile_scope_v1"
        const val VERIFIED_ONLY_KEY = "verified_only"
        const val UNRELATED_KEY = "unrelated_flag"
    }
}
