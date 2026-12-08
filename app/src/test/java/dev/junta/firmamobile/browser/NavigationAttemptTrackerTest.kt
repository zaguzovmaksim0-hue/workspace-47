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
    fun crossProfileStartTransfersOnlyPresentationAfterCredentialInvalidation() {
        val b = "https://portal.example/idp"
        for (fail in listOf(false, true)) {
            var epoch = 7L
            val tracker = NavigationAttemptTracker()
            val guard = ClientAuthObservationGuard { epoch }
            tracker.onProvisionalNavigation(b, epoch, retryGetUrl = b)
            val (start, attempt) = guard.beginPageStart {
                tracker.onStart(b, it, awaitingEpochRebind = true)
            }
            guard.invalidate { }
            epoch++
            assertNull(tracker.onProvisionalNavigation(b, epoch, explicit = false, retryGetUrl = b))
            tracker.rebindStartedAttemptEpoch(attempt, epoch)
            guard.finishPageStart(start) { error("Invalidated credential start was restored") }
            assertEquals(epoch, tracker.currentAttempt?.navigationEpoch)
            assertNull(tracker.onProvisionalNavigation(b, epoch, explicit = false, retryGetUrl = b))
            if (fail) {
                assertEquals(b, tracker.recordFailure(b, epoch, b)?.retryGetUrl)
            } else {
                assertEquals(attempt.attemptId, tracker.snapshotForFinish(b, epoch, b)?.attemptId)
                assertEquals(attempt.attemptId, tracker.snapshotForFinish(b, epoch, b)?.attemptId)
            }
        }
    }

    @Test
    fun retiredOrReplacedStartCannotTransferEpoch() {
        val b = "https://portal.example/idp"
        val c = "https://portal.example/new"
        for (replace in listOf(false, true)) {
            val tracker = NavigationAttemptTracker()
            val started = tracker.onStart(b, 7, awaitingEpochRebind = true)
            if (replace) tracker.onStart(c, 8) else tracker.retireRetryTargets()
            tracker.rebindStartedAttemptEpoch(started, 8)
            assertEquals(if (replace) 8L else 7L, tracker.currentAttempt?.navigationEpoch)
            assertNull(tracker.snapshotForFinish(b, 8, b))
            assertNull(tracker.recordFailure(b, 8, b))
        }
    }

    @Test
    fun seededProfileTransfersNeverRestoreRetiredOrReplacedStart() {
        val random = Random(0xDEC0805)
        repeat(64) { index ->
            var epoch = random.nextLong(1, 1000)
            val tracker = NavigationAttemptTracker()
            val guard = ClientAuthObservationGuard { epoch }
            repeat(8) { step ->
                val b = "https://portal.example/$index/$step"
                val (start, attempt) = guard.beginPageStart {
                    tracker.onStart(b, it, awaitingEpochRebind = true)
                }
                guard.invalidate { }
                epoch += random.nextLong(1, 4)
                val outcome = random.nextInt(3)
                if (outcome == 1) tracker.retireRetryTargets()
                if (outcome == 2) tracker.onStart("$b/replacement", epoch)
                tracker.rebindStartedAttemptEpoch(attempt, epoch)
                guard.finishPageStart(start) { error("Invalidated credential start was restored") }
                if (outcome == 0) {
                    assertNull(tracker.onProvisionalNavigation(b, epoch, explicit = false, retryGetUrl = b))
                    assertEquals(attempt.attemptId, tracker.snapshotForFinish(b, epoch, b)?.attemptId)
                } else {
                    assertNull(tracker.snapshotForFinish(b, epoch, b))
                    assertNull(tracker.recordFailure(b, epoch, b))
                }
            }
        }
    }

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
                        val attempt = tracker.onStart(url, epoch, awaitingEpochRebind = true)
                        assertTrue(attempt.attemptId > previousAttemptId)
                        previousAttemptId = attempt.attemptId
                        startedUrl?.let(retired::add)
                        retired.remove(url)
                        startedUrl = url
                        attemptEpoch = epoch
                        failedCurrent = false
                        tracker.rebindStartedAttemptEpoch(attempt, epoch)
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
    fun explicitSameUrlReloadRejectsLateCommitFinishAndErrorUntilFreshStart() {
        val tracker = NavigationAttemptTracker()
        val a = "https://portal.example/a"
        val old = tracker.onStart(a, 1)
        tracker.onProvisionalNavigation(a, 2)
        assertNull(tracker.snapshotForFinish(a, 2, a))
        assertTrue(tracker.isStaleFinish(a, a, 2))
        assertFalse(tracker.markFailed(a, 2, a))
        assertEquals(old, tracker.currentAttempt)
        val fresh = tracker.onStart(a, 2)
        assertTrue(fresh.attemptId > old.attemptId)
        assertEquals(fresh, tracker.snapshotForFinish(a, 2, a))
        assertFalse(tracker.isStaleFinish(a, a, 2))
    }

    @Test
    fun seededSameUrlReloadWaitsForStartButDistinctProvisionalCanFinish() {
        val random = Random(0xA694)
        repeat(100) {
            val a = "https://portal.example/${random.nextLong()}"
            val b = "$a/next"
            val tracker = NavigationAttemptTracker()
            val old = tracker.onStart(a, 1)
            val epoch = random.nextLong(1, 3)
            tracker.onProvisionalNavigation(a, epoch)
            repeat(random.nextInt(1, 7)) {
                assertNull(tracker.snapshotForFinish(a, epoch, a))
                assertFalse(tracker.markFailed(a, epoch, a))
            }
            assertEquals(old, tracker.currentAttempt)
            val fresh = tracker.onStart(a, epoch)
            assertEquals(fresh, tracker.snapshotForFinish(a, epoch, a))
            tracker.onProvisionalNavigation(b, epoch)
            assertEquals(b, tracker.snapshotForFinish(b, epoch, a)?.startedUrl)
        }
    }

    @Test
    fun passivePostAndRedirectTicketsAreRetiredByStartFailureOrNewAdmission() {
        val tracker = NavigationAttemptTracker()
        val a = "https://portal.example/a"
        val b = "https://portal.example/b"
        tracker.onStart(a, 1)
        tracker.snapshotForFinish(a, 1, a)
        val revision = checkNotNull(tracker.onProvisionalNavigation(a, 1, explicit = false, isPost = true))
        assertNull(tracker.snapshotForFinish(a, 1, a))
        assertEquals(revision, tracker.presentationRevisionSnapshot)
        assertNull(tracker.onProvisionalNavigation(a, 1, explicit = false, isPost = true))
        tracker.onStart(a, 1)
        assertTrue(revision != tracker.presentationRevisionSnapshot)
        val next = checkNotNull(tracker.onProvisionalNavigation(b, 1, explicit = false, isPost = false))
        assertTrue(tracker.markFailed(b, 1, a))
        assertTrue(next != tracker.presentationRevisionSnapshot)
        assertNull(tracker.onProvisionalNavigation(a, 1, explicit = false, isPost = true))
    }

    @Test
    fun seededPassiveTicketsCannotReviveAfterTerminalOrRetiredTarget() {
        val random = Random(0xA69404)
        repeat(120) {
            val tracker = NavigationAttemptTracker()
            val a = "https://portal.example/a/${random.nextLong()}"
            val b = "$a/b"
            val c = "$a/c"
            tracker.onStart(a, 1)
            val revision = checkNotNull(tracker.onProvisionalNavigation(b, 1, explicit = false, isPost = random.nextBoolean()))
            assertEquals(revision, tracker.presentationRevisionSnapshot)
            assertNull(tracker.onProvisionalNavigation(b, 1, explicit = false, isPost = random.nextBoolean()))
            when (random.nextInt(4)) {
                0 -> tracker.onStart(b, 1)
                1 -> tracker.markFailed(b, 1, a)
                2 -> tracker.snapshotForFinish(b, 1, b)
                else -> tracker.onProvisionalNavigation(c, 1)
            }
            assertTrue(revision != tracker.presentationRevisionSnapshot)
            tracker.onStart(c, 2)
            assertNull(tracker.onProvisionalNavigation(a, 2, explicit = false, isPost = random.nextBoolean()))
        }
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
                val started = tracker.onStart(b, 1, awaitingEpochRebind = true)
                tracker.rebindStartedAttemptEpoch(started, nextEpoch)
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
            val started = tracker.onStart(urls[startIndex], 1, awaitingEpochRebind = true)
            val epoch = random.nextLong(1, 3)
            tracker.rebindStartedAttemptEpoch(started, epoch)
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

    @Test
    fun consecutivePreStartFailuresAreNotActuallyStartedDocuments() {
        for (retries in listOf(2, 3)) {
            val tracker = NavigationAttemptTracker()
            val a = "https://portal.example/a"
            val b = "https://portal.example/b"
            tracker.onStart(a, 1)
            repeat(retries + 1) { index ->
                val epoch = index + 2L
                tracker.onProvisionalNavigation(b, epoch, retryGetUrl = b)
                assertEquals(b, tracker.recordFailure(b, epoch, a)?.retryGetUrl)
                assertFalse(checkNotNull(tracker.currentAttempt).hasStarted)
                assertNull(tracker.currentAttempt?.retryGetUrl)
                assertTrue(tracker.isStaleError(a, a, epoch))
            }
        }
    }

    @Test
    fun seededRepeatedPreStartFailuresNeverBecomeFreshStartBarriers() {
        val random = Random(0xB202601)
        repeat(120) {
            val a = "https://portal.example/a/${random.nextLong()}"
            val b = "$a/b"
            val tracker = NavigationAttemptTracker()
            tracker.onStart(a, 1)
            repeat(random.nextInt(2, 8)) { index ->
                val epoch = index + 2L
                val get = random.nextBoolean()
                tracker.onProvisionalNavigation(b, epoch, retryGetUrl = b.takeIf { get })
                val failure = checkNotNull(tracker.recordFailure(b, epoch, a))
                assertEquals(b.takeIf { get }, failure.retryGetUrl)
                assertFalse(checkNotNull(tracker.currentAttempt).hasStarted)
            }
            val fresh = tracker.onStart(b, 20)
            assertTrue(fresh.hasStarted)
            tracker.onProvisionalNavigation(b, 21, retryGetUrl = b)
            assertNull(tracker.recordFailure(b, 21, b))
            assertNull(tracker.snapshotForFinish(b, 21, b))
        }
    }

    @Test
    fun settledSameUrlPassiveGetAdmitsOnceWithoutRevivingRetiredTargets() {
        val a = "https://portal.example/a"
        val b = "https://portal.example/b"
        val tracker = NavigationAttemptTracker()
        tracker.onStart(b, 1)
        tracker.onStart(a, 2)
        assertNull(tracker.onProvisionalNavigation(a, 2, explicit = false, retryGetUrl = a))
        tracker.snapshotForFinish(a, 2, a)
        assertNull(tracker.onProvisionalNavigation(b, 2, explicit = false, retryGetUrl = b))
        assertNotNull(tracker.onProvisionalNavigation(a, 2, explicit = false, retryGetUrl = a))
        assertNull(tracker.onProvisionalNavigation(a, 2, explicit = false, retryGetUrl = a))
        assertNull(tracker.recordFailure(a, 2, a))
        assertEquals(a, tracker.onStart(a, 2).retryGetUrl)
        tracker.snapshotForFinish(a, 2, a)
        assertNull(tracker.currentAttempt?.retryGetUrl)
    }

    @Test
    fun observedNonGetClearsPreviouslyAdmittedGetAndInvalidatesQueuedPresentation() {
        val tracker = NavigationAttemptTracker()
        val a = "https://portal.example/a"
        val b = "https://portal.example/b"
        tracker.onStart(a, 1)
        val revision = tracker.onProvisionalNavigation(b, 1, explicit = false, retryGetUrl = b)
        val post = tracker.onProvisionalNavigation(b, 1, explicit = false, isPost = true)
        assertNotNull(post)
        assertTrue(revision != post)
        assertNull(tracker.onProvisionalNavigation(b, 1, explicit = false, retryGetUrl = b))
        val failure = checkNotNull(tracker.recordFailure(b, 1, a))
        assertNull(failure.retryGetUrl)
    }

}
