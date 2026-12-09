package dev.junta.firmamobile.browser

import dev.junta.firmamobile.profile.ProfileId
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@OptIn(ExperimentalCoroutinesApi::class)
class Wave27DesktopModeStartupTest {
    private val first = ProfileId("unizar-tramitador")
    private val second = ProfileId("carne-joven-andalucia")
    private val unknown = ProfileId("unknown-wave27")

    private data class Owner(
        val profile: ProfileId?,
        val popup: Boolean?,
        val startup: DesktopModeStartup,
        var expected: Boolean?,
        var job: Job? = null,
    )

    private data class DelayedRead(
        val owner: Owner,
        val result: Boolean,
        val delivery: CompletableDeferred<Boolean>,
    )

    @Test
    fun seededOwnerChangesTogglesAndOutOfOrderReadsMatchReference() = runTest {
        val random = Random(2701)
        val actual = mutableMapOf<String, Boolean>()
        val expected = mutableMapOf<String, Boolean>()
        val preferences = DesktopSitePreferences(
            readMode = { actual[it] ?: false },
            writeMode = { key, mode -> actual[key] = mode },
            io = DesktopModeIo(backgroundScope),
        )
        val profiles = listOf(first, second, unknown, null)
        var staleDeliveries = 0
        var popupEntries = 0
        repeat(300) {
            val pending = mutableListOf<DelayedRead>()
            var active: Owner? = null
            suspend fun open(profile: ProfileId?, popup: Boolean? = null) {
                active?.job?.cancel()
                val known = profile == first || profile == second
                val owner = Owner(
                    profile, popup, preferences.startup(profile, popup),
                    popup ?: if (known) null else false,
                )
                active = owner
                if (popup != null) popupEntries++
                if (owner.expected == null) {
                    val saved = expected[checkNotNull(profile).value] ?: false
                    val delivery = CompletableDeferred<Boolean>()
                    owner.job = launch(start = CoroutineStart.UNDISPATCHED) {
                        owner.startup.prepare {
                            assertEquals(saved, preferences.initialMode(profile))
                            // Model an uninterruptible read delivering after owner cancellation.
                            withContext(NonCancellable) { delivery.await() }
                        }
                    }
                    runCurrent()
                    pending += DelayedRead(owner, saved, delivery)
                }
            }
            open(first)
            repeat(30) {
                val owner = checkNotNull(active)
                when (random.nextInt(5)) {
                    0 -> open(profiles.random(random))
                    1 -> open(owner.profile, owner.popup) // Activity recreation
                    2 -> open(owner.profile, owner.expected ?: false) // popup inherits
                    3 -> {
                        val next = owner.expected != true
                        assertEquals(next, owner.startup.toggle())
                        owner.expected = next
                        preferences.rememberMode(owner.profile, next, isPopup = owner.popup != null)
                        if (owner.popup == null && (owner.profile == first || owner.profile == second)) {
                            expected[checkNotNull(owner.profile).value] = next
                        }
                        runCurrent()
                    }
                    else -> if (pending.isNotEmpty()) {
                        val read = pending.removeAt(random.nextInt(pending.size))
                        if (read.owner === active && read.owner.expected == null) {
                            read.owner.expected = read.result
                        } else {
                            staleDeliveries++
                        }
                        read.delivery.complete(read.result)
                        runCurrent()
                        assertEquals(read.owner.expected, read.owner.startup.mode)
                    }
                }
                val current = checkNotNull(active)
                assertEquals(current.expected, current.startup.mode)
                assertEquals(current.expected != null, current.startup.ready)
                assertEquals(expected, actual)
            }
            // Deliver remaining reads in reverse order, including retired owners.
            pending.asReversed().forEach { read ->
                if (read.owner === active && read.owner.expected == null) {
                    read.owner.expected = read.result
                } else {
                    staleDeliveries++
                }
                read.delivery.complete(read.result)
                runCurrent()
                assertEquals(active?.expected, active?.startup?.mode)
                assertEquals(read.owner.expected, read.owner.startup.mode)
            }
            active?.job?.cancel()
        }
        assertTrue(staleDeliveries > 0)
        assertTrue(popupEntries > 0)
    }

    @Test
    fun delayedReaderRunsOffMainAndMountsOnlyOnceWithSavedUa() = runBlocking {
        val mainThread = Thread.currentThread()
        val entered = CompletableDeferred<Thread>()
        val release = CountDownLatch(1)
        val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val preferences = DesktopSitePreferences(
            readMode = {
                entered.complete(Thread.currentThread())
                check(release.await(10, TimeUnit.SECONDS))
                true
            },
            writeMode = { _, _ -> error("Unexpected write") },
            io = DesktopModeIo(ioScope),
        )
        val owner = preferences.startup(first)
        val navigations = mutableListOf<String>()
        val mobileUa = "Mozilla/5.0 (Linux; Android 15; wv) Chrome/123.0.0.0 Mobile Safari/537.36"
        fun mountIfReady() {
            if (owner.ready && navigations.isEmpty()) {
                navigations += if (owner.mode == true) BrowserUserAgentPolicy.desktop(mobileUa) else mobileUa
            }
        }
        try {
            val preparation = launch { owner.prepare { preferences.initialMode(first) } }
            val readerThread = withTimeout(10_000) { entered.await() }
            assertFalse(readerThread === mainThread)
            assertNull(owner.mode)
            mountIfReady()
            assertTrue(navigations.isEmpty())

            // Popup and unknown profile preparation must bypass the blocked reader.
            val popup = preferences.startup(first, inheritedPopupMode = false)
            val publicOwner = preferences.startup(null)
            popup.prepare { error("Popup must not read preferences") }
            publicOwner.prepare { error("Public browser must not read preferences") }
            assertEquals(false, popup.mode)
            assertEquals(false, publicOwner.mode)

            release.countDown()
            withTimeout(10_000) { preparation.join() }
            mountIfReady()
            mountIfReady()
            assertEquals(listOf(BrowserUserAgentPolicy.desktop(mobileUa)), navigations)
        } finally {
            release.countDown()
            ioScope.cancel()
        }
    }

    @Test
    fun queuedTogglesOutliveOwnerAndRecreationReadsLastWrite() = runTest {
        val writes = mutableListOf<Boolean>()
        val preferences = DesktopSitePreferences(
            readMode = { writes.lastOrNull() ?: false },
            writeMode = { _, mode -> writes += mode },
            io = DesktopModeIo(backgroundScope),
        )
        val owner = preferences.startup(first)
        repeat(3) { preferences.rememberMode(first, owner.toggle()) }
        val recreated = preferences.startup(first)
        val preparation = launch { recreated.prepare { preferences.initialMode(first) } }
        runCurrent()
        assertTrue(preparation.isCompleted)
        assertEquals(listOf(true, false, true), writes)
        assertEquals(true, recreated.mode)
    }

    @Test
    fun browserFactoryIsGatedAndSetsUaBeforeAnyInitialNavigation() {
        val relativePath = "app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt"
        val source = generateSequence(File(".").absoluteFile) { it.parentFile }
            .map { File(it, relativePath) }
            .first { it.isFile }
            .readText()
        assertTrue(source.contains("LaunchedEffect(desktopStartup)"))
        assertTrue(source.contains("desktopStartup.prepare { desktopPreferences.initialMode(selectedServiceId) }"))
        assertTrue(source.contains("sessionExitInProgress || !desktopStartup.ready"))
        val factory = source.substringAfter("if (!browserViewBlocked) key(").substringBefore("onRelease =")
        assertFalse(factory.substringBefore("AndroidView(").contains("desktopStartup"))
        val ua = factory.indexOf("webView.setDesktopSite(checkNotNull(desktopStartup.mode))")
        val initialLoad = factory.indexOf("webView.loadUrl(entryTarget)")
        val popupAttach = factory.indexOf("popupTransport.attach(webView)")
        assertTrue(ua >= 0 && initialLoad > ua && popupAttach > ua)
    }
}
