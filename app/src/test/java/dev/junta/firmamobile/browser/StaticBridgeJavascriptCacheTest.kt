package dev.junta.firmamobile.browser

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.NativeAfirmaLimits
import dev.junta.firmamobile.profile.ShimFeature
import java.io.File
import java.io.IOException
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicIntegerArray
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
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
class StaticBridgeJavascriptCacheTest {
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()
    private val rawDirectory = listOf(File("src/main/res/raw"), File("app/src/main/res/raw"))
        .first { it.isDirectory }
    private val base = AfirmaJavascriptShimConfiguration(
        MiniAppletBridgeMode.FUNCTIONAL, false, AfirmaShimCompatibilityFlags(),
        MelillaBatchBridgeAdapter.SOURCE_ORIGIN,
    )
    private val origins = listOf(
        MelillaBatchBridgeAdapter.SOURCE_ORIGIN,
        ExtremaduraBatchBridgeAdapter.SOURCE_ORIGIN,
        LaPalmaBatchBridgeAdapter.SOURCE_ORIGIN,
        HuescaBatchBridgeAdapter.SOURCE_ORIGIN,
        LugoBatchBridgeAdapter.SOURCE_ORIGIN,
        CaibBatchBridgeAdapter.SOURCE_ORIGIN,
        BurgosBatchBridgeAdapter.SOURCE_ORIGIN,
    )

    @Test
    fun everyPackagedResourceAndFixedFrameWrapperMatchOriginalBytes() {
        val resources = context.resources
        for (fragment in AfirmaJavascriptShimFragment.entries) {
            val expected = fragmentFile(fragment).readText(Charsets.UTF_8)
            val cached = StaticBridgeJavascript.fragment(resources, fragment)
            assertArrayEquals(expected.toByteArray(Charsets.UTF_8), cached.toByteArray(Charsets.UTF_8))
            assertSame(cached, StaticBridgeJavascript.fragment(resources, fragment))
        }
        val relay = resources.openRawResource(R.raw.afirma_relay).use { it.readBytes().toString(Charsets.UTF_8) }
        val frame = resources.openRawResource(R.raw.afirma_frame).use { it.readBytes().toString(Charsets.UTF_8) }
        val cachedRelay = StaticBridgeJavascript.relay(resources)
        val cachedFrame = StaticBridgeJavascript.frame(resources)
        assertEquals(relay, cachedRelay)
        assertEquals("(" + frame + ")(" + NativeAfirmaLimits.URI_CHARS + ");", cachedFrame)
        assertSame(cachedRelay, StaticBridgeJavascript.relay(resources))
        assertSame(cachedFrame, StaticBridgeJavascript.frame(resources))
    }

    @Test
    fun seededConfigurationsMatchUncachedBytesAndDoNotRetainPopupNames() {
        val random = Random(0xAF1726)
        val candidates = origins + listOf("https://example.test/", "https://example.test:443/")
        repeat(36) { index ->
            val flags = AfirmaShimCompatibilityFlags.fromFeatures(
                ShimFeature.entries.filter { random.nextBoolean() }.toSet(),
            )
            for (mode in MiniAppletBridgeMode.entries) for (qa in listOf(false, true)) {
                val config = base.copy(
                    mode = mode, qaDiagnosticsEnabled = qa, flags = flags,
                    staBatchOrigin = candidates[index % candidates.size],
                )
                val expected = uncached(config)
                val actual = facade(config)
                assertArrayEquals(expected.toByteArray(Charsets.UTF_8), actual.toByteArray(Charsets.UTF_8))
                // Production renaming occurs after cache lookup; the default name avoids copying.
                val name = "Popup_${random.nextInt()}_\$\\\u00e9"
                assertEquals(
                    expected.replace("window.JuntaFirmaMobile", "window.$name"),
                    AfirmaJavascriptShim.forBridgeName(actual, name),
                )
                assertSame(actual, AfirmaJavascriptShim.forBridgeName(actual, WebMessageBridge.BRIDGE_NAME))
                val repeated = facade(config)
                assertEquals(expected, repeated)
                if (config.staBatchOrigin in origins) assertSame(actual, repeated)
            }
        }
    }

    @Test
    fun invalidOriginWithSpecialCharactersIsNeverReusedAsValidScript() {
        val valid = facade(base)
        for (origin in listOf(
            "https://example.test/\"", "https://example.test\\host", "https://example.test?token=x",
            "https://example.test#nonce", "https://example.test/é",
        )) {
            val configuration = base.copy(staBatchOrigin = origin)
            assertThrows(IllegalArgumentException::class.java) { uncached(configuration) }
            assertThrows(IllegalArgumentException::class.java) { facade(configuration) }
        }
        assertSame(valid, facade(base))
    }

    @Test
    fun arbitraryOriginsBypassAssembledCacheAndExactKnownKeysAreBounded() {
        val cache = AfirmaShimScriptCache()
        val configurations = origins.flatMap { origin ->
            MiniAppletBridgeMode.entries.flatMap { mode ->
                listOf(false, true).map { qa ->
                    base.copy(staBatchOrigin = origin, mode = mode, qaDiagnosticsEnabled = qa)
                }
            }
        }
        configurations.forEachIndexed { index, config ->
            val expected = "configuration-$index"
            assertEquals(expected, cache.getOrAssemble(config) { expected })
            assertEquals(expected, cache.getOrAssemble(config.copy()) { error("cache hit expected") })
        }
        assertEquals(AfirmaShimScriptCache.MAX_ENTRIES, cache.size())
        assertEquals("rebuilt", cache.getOrAssemble(configurations.first()) { "rebuilt" })
        val last = configurations.last()
        assertEquals("configuration-${configurations.lastIndex}", cache.getOrAssemble(last) { error("lost key") })
        var arbitraryLoads = 0
        repeat(128) { index ->
            val configuration = base.copy(staBatchOrigin = "https://portal-$index.example.test")
            repeat(2) {
                cache.getOrAssemble(configuration) { "uncached-${arbitraryLoads++}" }
            }
        }
        assertEquals(256, arbitraryLoads)
        assertEquals(AfirmaShimScriptCache.MAX_ENTRIES, cache.size())
        val differentFlags = last.copy(flags = last.flags.copy(ugr = true))
        assertEquals("distinct flags", cache.getOrAssemble(differentFlags) { "distinct flags" })
        assertEquals("configuration-${configurations.lastIndex}", cache.getOrAssemble(last) { error("flag collision") })
    }

    @Test
    fun concurrentRawCacheMissesDecodeEachIdExactlyOnce() {
        val count = AfirmaJavascriptShimFragment.entries.size + 2
        val cache = BoundedJavascriptCache<Int>(count)
        val loads = AtomicIntegerArray(count)
        val pool = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        try {
            val futures = (0 until 16).map { worker ->
                pool.submit(Callable {
                    check(start.await(10, TimeUnit.SECONDS))
                    repeat(count) { offset ->
                        val id = (worker + offset) % count
                        val expected = "resource-$id-ñ"
                        assertEquals(expected, cache.getOrLoad(id) {
                            loads.incrementAndGet(id)
                            expected.toByteArray(Charsets.UTF_8).toString(Charsets.UTF_8)
                        })
                    }
                })
            }
            start.countDown()
            futures.forEach { it.get(10, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
        assertEquals(count, cache.size())
        repeat(count) { assertEquals("resource id $it", 1, loads.get(it)) }
    }

    @Test
    fun cacheDoesNotPublishFailedLoadsAndRefreshesRecentlyUsedEntry() {
        val cache = BoundedJavascriptCache<Int>(2)
        assertThrows(IOException::class.java) { cache.getOrLoad(1) { throw IOException("read failed") } }
        assertEquals(0, cache.size())
        assertEquals("one", cache.getOrLoad(1) { "one" })
        cache.getOrLoad(2) { "two" }
        assertEquals("one", cache.getOrLoad(1) { error("cache miss") })
        cache.getOrLoad(3) { "three" }
        assertEquals("one", cache.getOrLoad(1) { error("recent entry evicted") })
        assertEquals("new two", cache.getOrLoad(2) { "new two" })
        assertEquals(2, cache.size())
    }

    private fun fragmentFile(fragment: AfirmaJavascriptShimFragment): File =
        File(rawDirectory, "afirma_shim_${fragment.name.lowercase()}.js")

    private fun uncached(configuration: AfirmaJavascriptShimConfiguration): String =
        AfirmaJavascriptShimAssembler.readFragmentsAndAssemble(configuration) {
            AfirmaJavascriptShim.strictUtf8Reader(fragmentFile(it).inputStream())
        }

    private fun facade(configuration: AfirmaJavascriptShimConfiguration): String =
        AfirmaJavascriptShim.load(
            context, configuration.mode, configuration.qaDiagnosticsEnabled,
            configuration.flags, configuration.staBatchOrigin,
        )
}
