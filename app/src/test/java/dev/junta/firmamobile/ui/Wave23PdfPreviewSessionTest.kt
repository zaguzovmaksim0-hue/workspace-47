package dev.junta.firmamobile.ui

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave23PdfPreviewSessionTest {
    private class Fixture(val generation: Int) {
        var materializations = 0
        var opens = 0
        var renders = 0
        var closes = 0
        var failOpen = false
        var failRender = false
        var bytes = 1024L
        var beforeRender: () -> Unit = {}
        fun open(): PreviewDocument<Pair<Int, Int>> {
            materializations++
            if (failOpen) error("open")
            opens++
            return object : PreviewDocument<Pair<Int, Int>> {
                private var closed = false
                override val pageCount = 20
                override fun render(page: Int): PreviewThumbnail<Pair<Int, Int>> {
                    check(!closed)
                    beforeRender()
                    if (failRender) error("render")
                    renders++
                    return PreviewThumbnail(generation to page, bytes)
                }

                override fun close() {
                    check(!closed)
                    closed = true
                    closes++
                }
            }
        }
    }

    @Test fun twoPagesReuseOneDocumentAndTwoRenders() = runBlocking {
        val fixture = Fixture(1)
        val session = PdfPreviewSession(fixture::open)
        try {
            assertEquals(0, fixture.opens)
            assertEquals(1 to 0, session.read(0).image)
            assertEquals(1 to 1, session.read(1).image)
            assertEquals(1 to 0, session.read(0).image)
            assertEquals(1, fixture.opens)
            assertEquals(1, fixture.materializations)
            assertEquals(2, fixture.renders)
        } finally {
            session.close()
            session.close()
        }
        assertEquals(1, fixture.closes)
    }

    @Test fun seededCacheAndSourceLifecycle() {
        val random = Random(2301)
        repeat(50) { generation ->
            val fixture = Fixture(generation)
            val store = PreviewSessionStore(fixture::open)
            try {
                repeat(100) {
                    when (random.nextInt(7)) {
                        0 -> store.reset()
                        1 -> {
                            fixture.bytes = PreviewSessionStore.MAX_CACHE_BYTES + 1
                            store.read(random.nextInt(20))
                        }
                        2 -> {
                            store.reset()
                            fixture.failOpen = true
                            assertTrue(runCatching { store.read(0) }.isFailure)
                            fixture.failOpen = false
                        }
                        3 -> {
                            store.reset()
                            fixture.failRender = true
                            assertTrue(runCatching { store.read(0) }.isFailure)
                            store.reset()
                            fixture.failRender = false
                        }
                        else -> {
                            fixture.bytes = random.nextLong(1, PreviewSessionStore.MAX_CACHE_BYTES + 1)
                            val page = random.nextInt(20)
                            assertEquals(generation to page, store.read(page).image)
                        }
                    }
                    assertTrue(store.cachedPages in 0..2)
                    assertTrue(store.cachedBytes in 0..PreviewSessionStore.MAX_CACHE_BYTES)
                    assertTrue(fixture.opens - fixture.closes in 0..1)
                }
            } finally {
                store.reset()
                store.reset()
            }
            assertEquals(fixture.opens, fixture.closes)
            assertEquals(0, store.cachedPages)
            assertEquals(0L, store.cachedBytes)
        }
    }

    @Test fun seededSessionRequestsSwitchRetryCancelAndTimeout() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val random = Random(230123)
        repeat(20) { generation ->
            val fixture = Fixture(generation)
            val permit = Semaphore(1)
            fun fresh() = PdfPreviewSession(fixture::open, dispatcher, 100, permit)
            var session = fresh()
            try {
                repeat(25) {
                    when (random.nextInt(6)) {
                        0 -> {
                            session.close()
                            session = fresh()
                            var published = false
                            lateinit var request: Job
                            fixture.beforeRender = { request.cancel() }
                            request = launch {
                                session.read(19)
                                published = true
                            }
                            request.join()
                            fixture.beforeRender = {}
                            assertFalse(published)
                            assertEquals(generation to 0, session.read(0).image)
                        }
                        1 -> {
                            session.close()
                            session = fresh()
                            session.read(0)
                            permit.acquire()
                            try {
                                assertTrue(runCatching { session.read(19) }.exceptionOrNull()
                                    is TimeoutCancellationException)
                            } finally {
                                permit.release()
                            }
                            assertEquals(fixture.opens, fixture.closes)
                            assertTerminal(session, fixture)
                            session = fresh()
                        }
                        2 -> {
                            session.close()
                            session = fresh()
                            fixture.failOpen = true
                            assertTrue(runCatching { session.read(0) }.isFailure)
                            fixture.failOpen = false
                            assertTerminal(session, fixture)
                            session = fresh()
                            assertEquals(generation to 0, session.read(0).image)
                        }
                        3 -> {
                            session.close()
                            session = fresh()
                            fixture.failRender = true
                            assertTrue(runCatching { session.read(0) }.isFailure)
                            fixture.failRender = false
                            assertTerminal(session, fixture)
                            session = fresh()
                            assertEquals(generation to 0, session.read(0).image)
                        }
                        else -> {
                            for (page in listOf(0, 19, 0, random.nextInt(20))) {
                                assertEquals(generation to page, session.read(page).image)
                            }
                        }
                    }
                    assertTrue(fixture.opens - fixture.closes in 0..1)
                }
            } finally {
                session.close()
                session.close()
            }
            assertEquals(fixture.opens, fixture.closes)
        }
    }

    @Test fun oversizeIsNotCachedAndLruHonorsByteBudget() {
        val fixture = Fixture(1)
        val store = PreviewSessionStore(fixture::open)
        try {
            fixture.bytes = 5L * 1024 * 1024
            store.read(0)
            store.read(1)
            assertEquals(1, store.cachedPages)
            store.read(0)
            assertEquals(3, fixture.renders)
            fixture.bytes = PreviewSessionStore.MAX_CACHE_BYTES + 1
            store.read(2)
            store.read(2)
            assertEquals(5, fixture.renders)
            assertEquals(5L * 1024 * 1024, store.cachedBytes)
        } finally {
            store.reset()
        }
    }

    @Test fun cancellationDuringNativeWorkNeverPublishesAndCloseWaits() = runBlocking {
        val fixture = Fixture(1)
        val entered = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        fixture.beforeRender = {
            entered.complete(Unit)
            check(release.await(5, TimeUnit.SECONDS))
        }
        val session = PdfPreviewSession(fixture::open, timeoutMs = 10_000)
        var published = false
        val request = launch { session.read(19); published = true }
        entered.await()
        request.cancel()
        val closing = launch(Dispatchers.Default) { session.close() }
        try {
            assertEquals(0, fixture.closes)
            release.countDown()
            request.join()
            closing.join()
            assertFalse(published)
            assertEquals(1, fixture.closes)
            assertTrue(runCatching { session.read(0) }.isFailure)
        } finally {
            release.countDown()
            request.cancelAndJoin()
            closing.join()
            session.close()
        }
        val next = Fixture(2)
        val fresh = PdfPreviewSession(next::open)
        try {
            assertEquals(2 to 0, fresh.read(0).image)
        } finally {
            fresh.close()
        }
    }

    private suspend fun assertTerminal(session: PdfPreviewSession<Pair<Int, Int>>, fixture: Fixture) {
        val materializations = fixture.materializations
        assertTrue(session.isClosed)
        for (page in listOf(0, 1, 19)) {
            assertTrue(runCatching { session.read(page) }.exceptionOrNull() is IllegalStateException)
        }
        session.close()
        assertEquals(materializations, fixture.materializations)
        assertEquals(fixture.opens, fixture.closes)
    }

    @Test fun timeoutAndOpenOrRenderErrorReleaseBeforeRetry() = runTest {
        val fixture = Fixture(1)
        val permit = Semaphore(1)
        val dispatcher = StandardTestDispatcher(testScheduler)
        fun fresh() = PdfPreviewSession(fixture::open, dispatcher, 500, permit)
        val failedOpen = fresh()
        fixture.failOpen = true
        assertTrue(runCatching { failedOpen.read(0) }.isFailure)
        fixture.failOpen = false
        assertTerminal(failedOpen, fixture)

        val timedOut = fresh()
        timedOut.read(0)
        permit.acquire()
        try {
            assertEquals(1 to 0, timedOut.read(0).image)
            assertTrue(runCatching { timedOut.read(19) }.exceptionOrNull() is TimeoutCancellationException)
        } finally {
            permit.release()
        }
        assertTerminal(timedOut, fixture)

        val failedRender = fresh()
        fixture.failRender = true
        assertTrue(runCatching { failedRender.read(19) }.isFailure)
        fixture.failRender = false
        assertTerminal(failedRender, fixture)
        val retry = fresh()
        try {
            assertEquals(1 to 19, retry.read(19).image)
            assertEquals(1 to 0, retry.read(0).image)
            assertEquals(4, fixture.materializations)
        } finally {
            retry.close()
        }
        assertTerminal(retry, fixture)
    }

    @Test fun navigationAfterNonInitialFailureStartsFreshAttempt() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        for (jump in listOf(false, true)) {
            val fixture = Fixture(1)
            val session = PdfPreviewSession(fixture::open, dispatcher)
            var navigation = PdfPreviewPagePolicy.initial()
            navigation = navigation.withPageCount(session.read(navigation.page).pageCount)
            navigation = navigation.move(PdfPreviewPageAction.NEXT, session.isClosed)
            assertEquals(0L, navigation.attempt)
            session.read(navigation.page)
            navigation = navigation.move(PdfPreviewPageAction.PREVIOUS, session.isClosed)
            assertEquals(1 to 0, session.read(navigation.page).image)
            assertEquals(1, fixture.materializations)
            assertEquals(0L, navigation.attempt)

            // An uncached non-initial page fails. Both controls must replace the dead session.
            navigation = checkNotNull(navigation.jumpToPage("3", session.isClosed))
            fixture.failRender = true
            assertTrue(runCatching { session.read(navigation.page) }.isFailure)
            fixture.failRender = false
            assertTerminal(session, fixture)
            assertEquals(navigation, navigation.jumpToPage("3", session.isClosed))
            val retry = navigation.retry()
            assertEquals(1L, retry.attempt)
            assertEquals(navigation.page, retry.page)
            assertEquals(navigation.pageCount, retry.pageCount)
            val recovered = if (jump) {
                checkNotNull(navigation.jumpToPage("4", session.isClosed))
            } else {
                navigation.move(PdfPreviewPageAction.NEXT, session.isClosed)
            }
            assertEquals(1L, recovered.attempt)
            assertEquals(3, recovered.page)
            assertEquals(20, recovered.pageCount)
            val fresh = PdfPreviewSession(fixture::open, dispatcher)
            try {
                assertEquals(1 to 3, fresh.read(recovered.page).image)
                assertEquals(2, fixture.materializations)
            } finally {
                fresh.close()
            }
            assertEquals(fixture.opens, fixture.closes)
        }
    }
}
