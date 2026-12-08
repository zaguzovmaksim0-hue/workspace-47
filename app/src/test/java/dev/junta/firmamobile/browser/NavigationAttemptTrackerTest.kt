package dev.junta.firmamobile.browser

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationAttemptTrackerTest {
    @Test
    fun delayedFinishAndErrorFromSupersededNavigationAreIgnoredWhenNewerPageIsDisplayed() {
        val tracker = NavigationAttemptTracker()
        val ws235 = "https://ws235.juntadeandalucia.es/authenticationFacade?action=validateCert"
        val ws104 = "https://ws104.juntadeandalucia.es/carneJoven/cjservlet/portal/index.jsp"

        val first = tracker.onStart(ws235, 1L)
        assertTrue(tracker.markFailed(ws235, 1L, ws235))
        assertFalse(
            tracker.isCurrentForBlankProbe(
                NavigationAttemptTracker.BlankProbeExpectation(first.attemptId, 1L, ws235),
                1L, ws235, ws235,
            ),
        )

        val second = tracker.onStart(ws104, 2L)
        assertTrue(second.attemptId > first.attemptId)
        assertTrue(tracker.isStaleFinish(ws235, displayedUrl = ws104, epoch = 2L))
        assertNull(tracker.snapshotForFinish(ws235, 2L, displayedUrl = ws104))
        assertTrue(tracker.isStaleError(ws235, displayedUrl = ws104, epoch = 2L))
        assertFalse(tracker.markFailed(ws235, 2L, displayedUrl = ws104))

        val liveFinish = tracker.snapshotForFinish(ws104, 2L, displayedUrl = ws104)
        assertNotNull(liveFinish)
        assertFalse(liveFinish!!.failed)
        assertTrue(
            tracker.isCurrentForBlankProbe(
                NavigationAttemptTracker.BlankProbeExpectation(second.attemptId, 2L, ws104),
                2L, ws104, ws104,
            ),
        )
        assertFalse(
            tracker.isCurrentForBlankProbe(
                NavigationAttemptTracker.BlankProbeExpectation(first.attemptId, 1L, ws235),
                2L, ws104, ws104,
            ),
        )
    }

    @Test
    fun seededNavigationTransitionsPreserveAttemptMonotonicityAndBlankProbeInvariants() {
        val random = Random(20261208)
        val urls = listOf(
            "https://ws104.juntadeandalucia.es/carneJoven/",
            "https://ws235.juntadeandalucia.es/authenticationFacade",
            "https://pasarela.clave.gob.es/Proxy2/ResponseRedirect",
            "https://www.sevilla.org/ovweb/ov-web-certificado/login/login.xhtml",
        )

        repeat(40) {
            val tracker = NavigationAttemptTracker()
            var epoch = 1L
            var previousAttemptId = 0L
            var startedUrl: String? = null
            var failedCurrent = false
            var attemptEpoch: Long? = null
            val retired = mutableSetOf<String>()

            repeat(15) {
                val url = urls[random.nextInt(urls.size)]
                when (random.nextInt(5)) {
                    0 -> {
                        epoch++
                        val attempt = tracker.onStart(url, epoch)
                        assertTrue(attempt.attemptId > previousAttemptId)
                        previousAttemptId = attempt.attemptId
                        startedUrl?.let(retired::add)
                        retired.remove(url)
                        startedUrl = url
                        attemptEpoch = epoch
                        failedCurrent = false
                        tracker.rebindEpoch(attempt.attemptId, epoch)
                    }
                    1 -> {
                        val displayed = startedUrl ?: url
                        val recorded = tracker.markFailed(url, epoch, displayed)
                        val expectedStale = (attemptEpoch != null && attemptEpoch != epoch) ||
                            (startedUrl != url && (url in retired || (startedUrl != null && displayed != url)))
                        assertEquals(!expectedStale, recorded)
                        if (recorded) {
                            attemptEpoch = epoch
                            failedCurrent = true
                            val currentId = tracker.currentAttempt!!.attemptId
                            assertFalse(
                                tracker.isCurrentForBlankProbe(
                                    NavigationAttemptTracker.BlankProbeExpectation(currentId, epoch, url),
                                    epoch, url, displayed,
                                ),
                            )
                        }
                    }
                    2 -> {
                        val displayed = startedUrl ?: url
                        val snapshot = tracker.snapshotForFinish(url, epoch, displayed)
                        val expectedStale = (attemptEpoch != null && attemptEpoch != epoch) ||
                            (startedUrl != url && (url in retired || (startedUrl != null && displayed != url)))
                        assertEquals(!expectedStale, snapshot != null)
                        if (snapshot != null) {
                            attemptEpoch = epoch
                            val probeOk = tracker.isCurrentForBlankProbe(
                                expected = NavigationAttemptTracker.BlankProbeExpectation(
                                    snapshot.attemptId, epoch, url,
                                ),
                                currentEpoch = epoch,
                                observedUrl = url,
                                displayedUrl = displayed,
                            )
                            assertEquals(!failedCurrent && displayed == url, probeOk)
                        }
                    }
                    3 -> {
                        val staleId = (previousAttemptId - 1L).coerceAtLeast(0L)
                        if (staleId < previousAttemptId) {
                            assertFalse(
                                tracker.isCurrentForBlankProbe(
                                    NavigationAttemptTracker.BlankProbeExpectation(staleId, epoch, url),
                                    epoch, url, startedUrl,
                                ),
                            )
                        }
                    }
                    else -> {
                        val oldEpoch = epoch
                        epoch++
                        val currentId = tracker.currentAttempt?.attemptId ?: 0L
                        assertFalse(
                            tracker.isCurrentForBlankProbe(
                                NavigationAttemptTracker.BlankProbeExpectation(currentId, oldEpoch, url),
                                epoch, url, startedUrl,
                            ),
                        )
                    }
                }
            }
        }
    }

    @Test
    fun retiredStartsNeverOwnCallbacksEvenWhenDisplayLagsAndUnseenRedirectsRemainValid() {
        val random = Random(231208)
        repeat(64) { index ->
            val tracker = NavigationAttemptTracker()
            val a = "https://portal.example/old-$index"
            val b = "https://portal.example/new-$index"
            val c = "https://portal.example/redirect-$index"
            tracker.onStart(a, 1)
            val live = tracker.onStart(b, 2)
            val displayed = listOf(null, a, b)[random.nextInt(3)]
            assertTrue(tracker.isStaleError(a, displayed, 2))
            assertTrue(tracker.isStaleFinish(a, displayed, 2))
            assertFalse(tracker.markFailed(a, 2, displayed))
            assertNull(tracker.snapshotForFinish(a, 2, displayed))
            assertEquals(live, tracker.currentAttempt)
            assertEquals(live, tracker.snapshotForFinish(c, 2, c))
            assertNull(tracker.snapshotForFinish(b, 3, b))
            // A new start of a previously retired URL is legitimate.
            val fresh = tracker.onStart(a, 3)
            assertEquals(fresh, tracker.snapshotForFinish(a, 3, a))
        }
    }

    @Test
    fun admittedTargetFailureBeforeStartOwnsCurrentEpochWithLaggingDisplay() {
        for (epoch in listOf(1L, 2L)) {
            val tracker = NavigationAttemptTracker()
            val a = "https://portal.example/entry"
            val b = "https://portal.example/auth?ticketId=private"
            tracker.onStart(a, 1)
            tracker.onProvisionalNavigation(b, epoch)
            assertFalse(tracker.isStaleError(b, a, epoch))
            assertTrue(tracker.isStaleError(a, a, epoch))
            assertTrue(tracker.markFailed(b, epoch, a))
            assertEquals(epoch, tracker.currentAttempt!!.navigationEpoch)
            assertEquals(b, tracker.currentAttempt!!.failedUrl)
            assertTrue(tracker.isStaleFinish(a, a, epoch))
        }
    }

    @Test
    fun acceptedRedirectAliasesRetireAndCanBeReadmitted() {
        val tracker = NavigationAttemptTracker()
        val a = "https://portal.example/a"
        val b = "https://portal.example/b"
        val c = "https://portal.example/c?ticketId=private"
        tracker.onStart(a, 1)
        assertNotNull(tracker.snapshotForFinish(c, 1, c))
        tracker.onStart(b, 2)
        for (displayed in listOf(c, null)) {
            assertNull(tracker.snapshotForFinish(c, 2, displayed))
            assertFalse(tracker.markFailed(c, 2, displayed))
        }
        tracker.onProvisionalNavigation(a, 2)
        assertTrue(tracker.markFailed(a, 2, b))
        tracker.onStart(c, 3)
        assertNotNull(tracker.snapshotForFinish(c, 3, c))
    }

    @Test
    fun seededDigestRetirementIsBoundedAndExact() {
        val random = Random(0xDEC08)
        val tracker = NavigationAttemptTracker()
        val urls = List(100) { "https://portal.example/$it?ticketId=${random.nextLong()}" }
        for ((index, url) in urls.withIndex()) {
            val epoch = index.toLong()
            tracker.onStart(url, epoch)
            val alias = "$url&redirect=true"
            assertNotNull(tracker.snapshotForFinish(alias, epoch, alias))
            val retired = tracker.retiredDigestSnapshot
            assertTrue(retired.size <= NavigationAttemptTracker.MAX_RETIRED_DIGESTS)
            assertTrue(retired.all { it.matches(Regex("[0-9a-f]{64}")) })
            if (index > 0) {
                val lastAlias = "${urls[index - 1]}&redirect=true"
                assertFalse(tracker.markFailed(lastAlias, epoch, lastAlias))
                assertNull(tracker.snapshotForFinish(lastAlias, epoch, null))
            }
        }
        assertEquals(NavigationAttemptTracker.MAX_RETIRED_DIGESTS, tracker.retiredDigestSnapshot.size)
        val revisit = urls[98]
        tracker.onProvisionalNavigation(revisit, 101)
        assertTrue(tracker.markFailed(revisit, 101, urls.last()))
    }

    @Test
    fun finishBeforeStartPromotesTargetAndRetiresSourceAndAliases() {
        val tracker = NavigationAttemptTracker()
        val a = "https://portal.example/a"
        val b = "https://portal.example/b"
        val alias = "https://portal.example/alias"
        val original = tracker.onStart(a, 1)
        assertNotNull(tracker.snapshotForFinish(alias, 1, alias))
        tracker.onProvisionalNavigation(b, 1)
        assertTrue(tracker.isStaleError(a, a, 1))
        val finish = checkNotNull(tracker.snapshotForFinish(b, 1, b))
        assertTrue(finish.attemptId > original.attemptId)
        assertEquals(b, finish.startedUrl)
        for (old in listOf(a, alias)) {
            assertTrue(tracker.isStaleError(old, b, 1))
            assertFalse(tracker.markFailed(old, 1, b))
            assertNull(tracker.snapshotForFinish(old, 1, old))
        }
    }

    @Test
    fun retiredAliasCannotBeReadmittedByPassiveInterceptButExplicitRevisitWorks() {
        val tracker = NavigationAttemptTracker()
        val a = "https://portal.example/a"
        val b = "https://portal.example/b"
        val c = "https://portal.example/c"
        tracker.onStart(a, 1)
        assertNotNull(tracker.snapshotForFinish(c, 1, c))
        tracker.onStart(b, 2)
        tracker.onProvisionalNavigation(c, 2, explicit = false)
        assertTrue(tracker.isStaleError(c, b, 2))
        assertFalse(tracker.markFailed(c, 2, b))
        assertNull(tracker.snapshotForFinish(c, 2, c))
        tracker.onProvisionalNavigation(c, 2)
        assertTrue(tracker.markFailed(c, 2, b))
        assertEquals(c, tracker.currentAttempt?.startedUrl)
    }

    @Test
    fun interveningStartRetiresOlderPrefixButPreservesNewerTargetAcrossEpochTransfer() {
        val a = "https://portal.example/a"
        val b = "https://portal.example/b"
        val c = "https://portal.example/c"
        for (explicit in listOf(false, true)) {
            for (nextEpoch in listOf(1L, 2L)) {
                val tracker = NavigationAttemptTracker()
                tracker.onStart(a, 1)
                tracker.onProvisionalNavigation(b, 1, explicit)
                tracker.onProvisionalNavigation(c, 1, explicit)
                assertTrue(tracker.isStaleError(b, b, 1))
                val started = tracker.onStart(b, 1)
                tracker.rebindEpoch(started.attemptId, nextEpoch)
                assertTrue(tracker.isStaleError(a, b, nextEpoch))
                assertFalse(tracker.markFailed(a, nextEpoch, b))
                assertFalse(tracker.isStaleError(c, b, nextEpoch))
                assertTrue(tracker.markFailed(c, nextEpoch, b))
                assertEquals(c, tracker.currentAttempt?.failedUrl)
            }
        }
        val single = NavigationAttemptTracker()
        single.onStart(a, 1)
        single.onProvisionalNavigation(b, 1)
        single.onStart(b, 1)
        assertTrue(single.isStaleError(a, b, 1))
        assertFalse(single.markFailed(a, 1, b))

        val unmatched = NavigationAttemptTracker()
        unmatched.onStart(a, 1)
        unmatched.onProvisionalNavigation(c, 1)
        unmatched.onStart(b, 1)
        assertTrue(unmatched.markFailed(c, 1, b))
    }

    @Test
    fun seededOrderedAdmissionsNeverReviveRetiredPrefixAndLatestSuccessorOwnsCallbacks() {
        val random = Random(0xDEC0804)
        repeat(96) { index ->
            val urls = List(random.nextInt(3, 5)) { "https://portal.example/$index/$it?s=${random.nextLong()}" }
            val tracker = NavigationAttemptTracker()
            val old = "https://portal.example/old-$index"
            val alias = "$old?alias=1"
            tracker.onStart(old, 1)
            assertNotNull(tracker.snapshotForFinish(alias, 1, alias))
            urls.forEach { tracker.onProvisionalNavigation(it, 1, random.nextBoolean()) }
            val startIndex = random.nextInt(urls.lastIndex)
            val started = tracker.onStart(urls[startIndex], 1)
            val epoch = random.nextLong(1, 3)
            tracker.rebindEpoch(started.attemptId, epoch)
            val target = urls.last()
            for (stale in (listOf(old, alias) + urls.take(startIndex)).shuffled(random)) {
                tracker.onProvisionalNavigation(stale, epoch, explicit = false)
                assertTrue(tracker.isStaleError(stale, target, epoch))
                assertFalse(tracker.markFailed(stale, epoch, target))
                assertNull(tracker.snapshotForFinish(stale, epoch, stale))
            }
            if (random.nextBoolean()) {
                assertEquals(target, tracker.snapshotForFinish(target, epoch, target)?.startedUrl)
            } else {
                assertTrue(tracker.markFailed(target, epoch, urls[startIndex]))
            }
            assertTrue(tracker.isStaleError(old, target, epoch))
            assertFalse(tracker.markFailed(old, epoch, target))
            assertNull(tracker.snapshotForFinish(old, epoch, old))
        }
    }

    @Test
    fun provisionalOverflowRetiresOldestDigestWithoutReadmittingItPassively() {
        val tracker = NavigationAttemptTracker()
        val urls = List(7) { "https://portal.example/$it" }
        tracker.onStart("https://portal.example/start", 1)
        urls.forEach { tracker.onProvisionalNavigation(it, 1, explicit = false) }
        tracker.onProvisionalNavigation(urls.first(), 1, explicit = false)
        assertTrue(tracker.isStaleError(urls.first(), urls.last(), 1))
        assertTrue(tracker.markFailed(urls.last(), 1, null))
        assertTrue(tracker.retiredDigestSnapshot.all { it.matches(Regex("[0-9a-f]{64}")) })
    }

}
