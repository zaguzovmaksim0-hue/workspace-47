package dev.junta.firmamobile.browser

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class CompatibilityCleanupStorageTest {
    private val appContext: Context = ApplicationProvider.getApplicationContext()
    private val stubPrefs: SharedPreferences
        get() = appContext.getSharedPreferences(STUB_PREFERENCES_NAME, Context.MODE_PRIVATE)

    @Test
    fun markDirtyTrueCommitsDurablyAndClearUsesApplyWithFailClosedRecovery() {
        val store = SplitMemoryDiskStore(stubPrefs)
        val firstProcess = FakeStorageContext(appContext, store.openProcessView())

        val storage = CompatibilityCleanupStorage()
        assertFalse(storage.initialize(firstProcess))
        assertTrue(storage.available)

        // Setting dirty must durably commit before admission.
        assertTrue(storage.markDirty(true))
        assertEquals(listOf("commit:true"), store.ops)
        assertTrue(store.diskDirty)

        // Clearing dirty uses non-blocking apply(): memory updates immediately, disk flushes async.
        assertTrue(storage.markDirty(false))
        assertEquals(listOf("commit:true", "apply:false"), store.ops)
        assertFalse(firstProcess.currentMemoryDirty())
        assertTrue(store.diskDirty)

        // Simulated process crash before async apply reaches disk fails closed on restart.
        val crashedRestart = FakeStorageContext(appContext, store.openProcessView())
        assertTrue(CompatibilityCleanupStorage().initialize(crashedRestart))

        // Once the queued async apply flushes to disk, a fresh process starts clean.
        store.flushPendingApplies()
        assertFalse(store.diskDirty)
        val cleanRestart = FakeStorageContext(appContext, store.openProcessView())
        assertFalse(CompatibilityCleanupStorage().initialize(cleanRestart))
    }

    @Test
    fun orderedClearThenAcquireDoesNotAllowStaleApplyToClobberNewerCommit() {
        val store = SplitMemoryDiskStore(stubPrefs)
        val context = FakeStorageContext(appContext, store.openProcessView())
        val storage = CompatibilityCleanupStorage()
        assertFalse(storage.initialize(context))

        assertTrue(storage.markDirty(true))
        assertTrue(storage.markDirty(false))
        assertFalse(context.currentMemoryDirty())

        // Subsequent acquire commits true before the earlier apply(false) finishes flushing.
        assertTrue(storage.markDirty(true))
        assertTrue(context.currentMemoryDirty())
        assertTrue(store.diskDirty)

        store.flushPendingApplies()
        assertTrue(store.diskDirty)
        assertEquals(listOf("commit:true", "apply:false", "commit:true"), store.ops)
        assertTrue(CompatibilityCleanupStorage().initialize(FakeStorageContext(appContext, store.openProcessView())))
    }

    @Test
    fun commitFailureAndStorageExceptionsFailClosed() {
        val store = SplitMemoryDiskStore(stubPrefs, commitResult = false)
        val context = FakeStorageContext(appContext, store.openProcessView())
        val storage = CompatibilityCleanupStorage()
        assertFalse(storage.initialize(context))
        assertTrue(storage.available)

        assertFalse(storage.markDirty(true))
        assertFalse(storage.available)
        assertFalse(store.diskDirty)

        val failingInit = object : ContextWrapper(appContext) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences {
                throw SecurityException("storage unavailable")
            }
        }
        val broken = CompatibilityCleanupStorage()
        assertTrue(broken.initialize(failingInit))
        assertFalse(broken.available)
        assertFalse(broken.markDirty(true))
        assertFalse(broken.available)
    }

    @Test
    fun realSharedPreferencesPersistsDirtyCleanAndReacquireOnDisk() {
        val prefs = appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
        val prefsFile = File(appContext.dataDir, "shared_prefs/$PREFERENCES_NAME.xml")
        val storage = CompatibilityCleanupStorage()
        assertFalse(storage.initialize(appContext))

        // markDirty(true) durably commits to the XML file on disk immediately.
        assertTrue(storage.markDirty(true))
        assertTrue(prefs.getBoolean(DIRTY_KEY, false))
        assertTrue(readDiskDirty(prefsFile))

        // markDirty(false) updates memory immediately and persists on disk after the write barrier.
        assertTrue(storage.markDirty(false))
        assertFalse(prefs.getBoolean(DIRTY_KEY, false))
        assertTrue(prefs.edit().putInt(BARRIER_KEY, 1).commit())
        assertFalse(readDiskDirty(prefsFile))

        // Ordered clear -> reacquire commits true durably on disk even after a queued apply(false).
        assertTrue(storage.markDirty(true))
        assertTrue(storage.markDirty(false))
        assertTrue(storage.markDirty(true))
        assertTrue(prefs.getBoolean(DIRTY_KEY, false))
        assertTrue(readDiskDirty(prefsFile))
        assertTrue(prefs.edit().putInt(BARRIER_KEY, 2).commit())
        assertTrue(readDiskDirty(prefsFile))
    }

    private fun readDiskDirty(file: File): Boolean {
        assertTrue("SharedPreferences file must exist on disk", file.exists())
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val booleans = document.getElementsByTagName("boolean")
        for (i in 0 until booleans.length) {
            val node = booleans.item(i)
            val name = node.attributes?.getNamedItem("name")?.nodeValue
            if (name == DIRTY_KEY) {
                return node.attributes?.getNamedItem("value")?.nodeValue.toBoolean()
            }
        }
        error("Missing $DIRTY_KEY entry in ${file.name}")
    }

    private class FakeStorageContext(
        base: Context,
        private val prefs: SplitMemoryDiskStore.ProcessPreferences,
    ) : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
        fun currentMemoryDirty(): Boolean = prefs.getBoolean(DIRTY_KEY, false)
    }

    private class SplitMemoryDiskStore(
        private val stub: SharedPreferences,
        private val commitResult: Boolean = true,
    ) {
        var diskDirty: Boolean = false
            private set
        private var diskGeneration = 0L
        private var memoryGeneration = 0L
        private val pendingApplies = ArrayDeque<Pair<Long, Boolean>>()
        val ops = mutableListOf<String>()

        fun openProcessView(): ProcessPreferences = ProcessPreferences(stub, diskDirty)

        fun flushPendingApplies() {
            while (pendingApplies.isNotEmpty()) {
                val (generation, value) = pendingApplies.removeFirst()
                if (generation > diskGeneration) {
                    diskDirty = value
                    diskGeneration = generation
                }
            }
        }

        inner class ProcessPreferences(
            delegate: SharedPreferences,
            initialDirty: Boolean,
        ) : SharedPreferences by delegate {
            private var memoryDirty: Boolean = initialDirty

            override fun getBoolean(key: String?, defValue: Boolean): Boolean =
                if (key == DIRTY_KEY) memoryDirty else defValue

            override fun edit(): SharedPreferences.Editor = ProcessEditor(stub.edit())

            private inner class ProcessEditor(
                delegate: SharedPreferences.Editor,
            ) : SharedPreferences.Editor by delegate {
                private var stagedDirty: Boolean? = null

                override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor {
                    if (key == DIRTY_KEY) stagedDirty = value
                    return this
                }

                override fun commit(): Boolean {
                    val value = stagedDirty ?: memoryDirty
                    ops.add("commit:$value")
                    if (!commitResult) return false
                    memoryDirty = value
                    memoryGeneration++
                    diskDirty = value
                    diskGeneration = memoryGeneration
                    return true
                }

                override fun apply() {
                    val value = stagedDirty ?: memoryDirty
                    ops.add("apply:$value")
                    memoryDirty = value
                    memoryGeneration++
                    pendingApplies.addLast(memoryGeneration to value)
                }
            }
        }
    }

    private companion object {
        const val PREFERENCES_NAME = "third_party_cookie_cleanup"
        const val STUB_PREFERENCES_NAME = "third_party_cookie_cleanup_stub"
        const val DIRTY_KEY = "cleanup_required"
        const val BARRIER_KEY = "test_flush_barrier"
    }
}
