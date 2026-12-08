package dev.junta.firmamobile.browser

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClientAuthObservationGuardTest {
    @Test
    fun seededInterleavingsNeverPublishRetiredEpochOrSupersededObservation() {
        val random = Random(0xB040506)
        repeat(512) {
            var epoch = 10L
            val guard = ClientAuthObservationGuard { epoch }
            val entry = guard.capture()
            val old = checkNotNull(guard.begin(entry))
            var pending: Long? = null
            when (random.nextInt(4)) {
                0 -> epoch++
                1 -> guard.invalidate { pending = null }
                2 -> {
                    val newer = checkNotNull(guard.begin())
                    assertTrue(guard.ifCurrent(newer) { pending = 99L; true } == true)
                }
                else -> {
                    val (page, _) = guard.beginPageStart { Unit }
                    epoch++
                    guard.finishPageStart(page) { }
                }
            }
            val before = pending
            assertNull(guard.ifCurrent(old) { pending = old.epoch; true })
            assertEquals(before, pending)
            assertNull(guard.begin(entry))
        }
    }

    @Test
    fun reservedActionOutlivesDuplicateObservationButCanOnlyDispatchOnce() {
        val epoch = DedicatedOwnerEpoch()
        val guard = ClientAuthObservationGuard(epoch)
        val dispatch = ClientAuthObservationGuard.Dispatch<String>(guard)
        val observation = checkNotNull(guard.begin())
        var consumed = false
        val action = checkNotNull(guard.ifCurrent(observation) {
            consumed = true
            dispatch.reserve(observation, "dispatch")
        })
        val duplicate = checkNotNull(guard.begin())
        assertTrue(consumed)
        assertFalse(guard.isCurrent(observation))
        assertTrue(guard.isCurrent(duplicate))
        assertEquals("dispatch", dispatch.take(action))
        assertFalse(Thread.holdsLock(epoch))
        assertNull(dispatch.take(action))
    }

    @Test
    fun seededReservedActionDeliveryIgnoresObservationRevisionButNotRetirement() {
        val random = Random(0xB040614)
        repeat(512) {
            val epoch = DedicatedOwnerEpoch()
            val guard = ClientAuthObservationGuard(epoch)
            val dispatch = ClientAuthObservationGuard.Dispatch<String>(guard)
            val action = checkNotNull(dispatch.reserve(checkNotNull(guard.begin()), "old"))
            repeat(random.nextInt(1, 16)) { assertTrue(guard.begin() != null) }
            val retirement = random.nextInt(6)
            when (retirement) {
                1 -> epoch.advance { }
                2 -> guard.invalidate { }
                3 -> {
                    val (page, _) = guard.beginPageStart { Unit }
                    guard.finishPageStart(page) { }
                }
                4 -> dispatch.cancelIf { it == "old" }
                5 -> {
                    val successor = checkNotNull(dispatch.reserve(checkNotNull(guard.begin()), "new"))
                    dispatch.cancelIf { it == "old" }
                    assertEquals("new", dispatch.take(successor))
                }
            }
            repeat(random.nextInt(1, 16)) { assertTrue(guard.begin() != null) }
            assertEquals(retirement == 0, dispatch.take(action) != null)
            assertNull(dispatch.take(action))
        }
    }

    @Test
    fun admissionAndClaimSurviveRevisionsBeforeBeginAndBeforeReserve() {
        val epoch = DedicatedOwnerEpoch()
        val guard = ClientAuthObservationGuard(epoch)
        val dispatch = ClientAuthObservationGuard.Dispatch<String>(guard)
        val entry = guard.capture()
        assertTrue(guard.begin() != null)
        assertNull(guard.begin(entry))
        assertTrue(guard.admission.isCurrent(entry))
        val claim = checkNotNull(guard.admission.beginClaim(entry, true))
        assertTrue(guard.begin() != null)
        val reserved = checkNotNull(dispatch.reserveClaim(claim, "exact"))
        assertTrue(guard.admission.isCurrent(entry))
        assertEquals("exact", dispatch.take(reserved))
        assertNull(dispatch.take(reserved))
    }

    @Test
    fun seededAdmissionAndClaimRetirementIsIndependentOfPublicationRevision() {
        val random = Random(0xB040653)
        repeat(512) {
            val epoch = DedicatedOwnerEpoch()
            val guard = ClientAuthObservationGuard(epoch)
            val dispatch = ClientAuthObservationGuard.Dispatch<String>(guard)
            val entry = guard.capture()
            val retirement = random.nextInt(4)
            val beforeBegin = random.nextBoolean()
            fun retire() {
                when (retirement) {
                    1 -> epoch.advance { }
                    2 -> guard.invalidate { }
                    3 -> {
                        val (page, _) = guard.beginPageStart { Unit }
                        guard.finishPageStart(page) { }
                    }
                }
            }
            repeat(random.nextInt(1, 8)) { assertTrue(guard.begin() != null) }
            if (beforeBegin) retire()
            val claim = guard.admission.beginClaim(entry, true)
            repeat(random.nextInt(1, 8)) { assertTrue(guard.begin() != null) }
            if (!beforeBegin) retire()
            assertEquals(retirement == 0, guard.admission.isCurrent(entry))
            val reserved = claim?.let { dispatch.reserveClaim(it, "exact") }
            assertEquals(retirement == 0, reserved != null)
            if (reserved != null) assertEquals("exact", dispatch.take(reserved))
        }
    }

    @Test
    fun epochAdvanceAndRevocationCannotInterleaveWithPublication() {
        val epoch = DedicatedOwnerEpoch()
        val guard = ClientAuthObservationGuard(epoch)
        val snapshot = checkNotNull(guard.begin())
        val entry = guard.capture()
        val publishing = CountDownLatch(1)
        val writerReady = CountDownLatch(1)
        val allowPublication = CountDownLatch(1)
        val retired = CountDownLatch(1)
        val mirrored = AtomicLong(0L)
        val pending = AtomicLong(-1L)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val reader = pool.submit {
                guard.ifCurrent(snapshot) {
                    publishing.countDown()
                    assertTrue(allowPublication.await(5, TimeUnit.SECONDS))
                    assertEquals(snapshot.epoch, epoch())
                    pending.set(snapshot.epoch)
                }
            }
            assertTrue(publishing.await(5, TimeUnit.SECONDS))
            val writer = pool.submit {
                writerReady.countDown()
                synchronized(epoch) {
                    epoch.advance(mirrored::set)
                    guard.invalidate { pending.set(-1L) }
                }
                retired.countDown()
            }
            assertTrue(writerReady.await(5, TimeUnit.SECONDS))
            assertFalse("Epoch retirement must wait for the publication lock", retired.await(100, TimeUnit.MILLISECONDS))
            allowPublication.countDown()
            reader.get(5, TimeUnit.SECONDS)
            writer.get(5, TimeUnit.SECONDS)
            assertEquals(1L, epoch())
            assertEquals(epoch(), mirrored.get())
            assertEquals(-1L, pending.get())
            assertNull(guard.begin(entry))
            assertNull(guard.ifCurrent(snapshot) { error("retired snapshot published") })
        } finally {
            allowPublication.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun seededConcurrentAdvanceAndPublicationAreLinearizable() {
        val random = Random(0xB040603)
        val pool = Executors.newFixedThreadPool(2)
        try {
            repeat(128) {
                val epoch = DedicatedOwnerEpoch()
                val guard = ClientAuthObservationGuard(epoch)
                val entry = guard.capture()
                val snapshot = checkNotNull(guard.begin(entry))
                val mirrored = AtomicLong(0L)
                val published = AtomicLong(-1L)
                val start = CountDownLatch(1)
                val yieldReader = random.nextBoolean()
                val yieldWriter = random.nextBoolean()
                val revoke = random.nextBoolean()
                val reader = pool.submit {
                    assertTrue(start.await(5, TimeUnit.SECONDS))
                    if (yieldReader) Thread.yield()
                    guard.ifCurrent(snapshot) {
                        assertEquals(snapshot.epoch, epoch())
                        assertEquals(snapshot.epoch, mirrored.get())
                        published.set(snapshot.epoch)
                    }
                }
                val writer = pool.submit {
                    assertTrue(start.await(5, TimeUnit.SECONDS))
                    if (yieldWriter) Thread.yield()
                    synchronized(epoch) {
                        epoch.advance(mirrored::set)
                        if (revoke) guard.invalidate { published.set(-1L) }
                    }
                }
                start.countDown()
                reader.get(5, TimeUnit.SECONDS)
                writer.get(5, TimeUnit.SECONDS)
                assertEquals(1L, epoch())
                assertEquals(epoch(), mirrored.get())
                if (revoke) assertEquals(-1L, published.get())
                else assertTrue(published.get() in listOf(-1L, 0L))
                assertNull(guard.begin(entry))
                assertNull(guard.ifCurrent(snapshot) { error("retired snapshot published") })
            }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun seededUnverifiedAndNonMainFrameEntriesCannotSupersedePostPublication() {
        val random = Random(0xB040601)
        repeat(256) {
            val epoch = DedicatedOwnerEpoch()
            val guard = ClientAuthObservationGuard(epoch)
            val post = checkNotNull(guard.begin(guard.capture()))
            repeat(random.nextInt(1, 16)) {
                assertNull(guard.begin(guard.capture(), eligible = false))
            }
            assertTrue(guard.isCurrent(post))
            assertEquals("POST", guard.ifCurrent(post) { "POST" })
        }
    }

    @Test
    fun pageStartPhaseRejectsPublicationEvenAfterEpochAdvance() {
        val epoch = DedicatedOwnerEpoch()
        val guard = ClientAuthObservationGuard(epoch)
        val old = checkNotNull(guard.begin())
        val (page, selected) = guard.beginPageStart { "selected POST" }
        epoch.advance { }
        val during = guard.capture()
        assertNull(guard.begin(during))
        assertNull(guard.begin())
        assertNull(guard.ifCurrent(old) { error("stale observation") })
        guard.finishPageStart(page) {
            assertEquals(1L, it)
            assertEquals("selected POST", selected)
            assertNull(guard.begin())
        }
        assertNull(guard.begin(during))
        assertTrue(guard.isCurrent(checkNotNull(guard.begin())))
    }

    @Test
    fun selectedGrantRevocationSurvivesTransferButNotReplacementOrSecondTransfer() {
        val epoch = DedicatedOwnerEpoch()
        val guard = ClientAuthObservationGuard(epoch)
        var pending: ClientAuthGrantIdentity? = ClientAuthGrantIdentity()
        val (entry, selected) = guard.capture { checkNotNull(pending) }
        val (page, _) = guard.beginPageStart { Unit }
        epoch.advance { }
        val during = guard.capture { checkNotNull(pending) }.second
        guard.finishPageStart(page) { pending = pending?.transferred() }
        assertNull(guard.begin(entry))
        assertTrue(checkNotNull(pending).matches(selected))
        guard.revokeSelected {
            if (pending?.matches(during) == true) pending = null
        }
        assertNull(pending)
        pending = ClientAuthGrantIdentity()
        assertFalse(checkNotNull(pending).matches(selected))
        assertFalse(selected.transferred().transferred().matches(selected))
    }

    @Test
    fun selectedRevocationWaitingOnFinishClearsTransferredGrant() {
        val epoch = DedicatedOwnerEpoch()
        val guard = ClientAuthObservationGuard(epoch)
        var pending: ClientAuthGrantIdentity? = ClientAuthGrantIdentity()
        val selected = guard.capture { checkNotNull(pending) }.second
        val (page, _) = guard.beginPageStart { Unit }
        epoch.advance { }
        val finishing = CountDownLatch(1)
        val revokerReady = CountDownLatch(1)
        val revoked = CountDownLatch(1)
        val pool = Executors.newSingleThreadExecutor()
        try {
            val worker = pool.submit {
                assertTrue(finishing.await(5, TimeUnit.SECONDS))
                revokerReady.countDown()
                guard.revokeSelected {
                    if (pending?.matches(selected) == true) pending = null
                }
                revoked.countDown()
            }
            guard.finishPageStart(page) {
                finishing.countDown()
                assertTrue(revokerReady.await(5, TimeUnit.SECONDS))
                assertFalse(revoked.await(100, TimeUnit.MILLISECONDS))
                pending = pending?.transferred()
            }
            worker.get(5, TimeUnit.SECONDS)
            assertNull(pending)
        } finally {
            finishing.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun seededGrantIdentityNeverRevokesUnselectedReplacement() {
        val random = Random(0xB040641)
        repeat(512) {
            val selected = ClientAuthGrantIdentity()
            val transfers = random.nextInt(5)
            val replaced = random.nextBoolean()
            var live = if (replaced) ClientAuthGrantIdentity() else selected
            repeat(transfers) { live = live.transferred() }
            assertEquals(!replaced && transfers <= 1, live.matches(selected))
        }
    }

    @Test
    fun seededPageStartTransactionNeverAdmitsLateEntries() {
        val random = Random(0xB040605)
        repeat(256) {
            val epoch = DedicatedOwnerEpoch()
            val guard = ClientAuthObservationGuard(epoch)
            val (page, _) = guard.beginPageStart { Unit }
            val entries = mutableListOf<ClientAuthObservationGuard.Entry>()
            repeat(random.nextInt(1, 8)) { entries += guard.capture() }
            if (random.nextBoolean()) epoch.advance { }
            repeat(random.nextInt(1, 8)) {
                val entry = guard.capture()
                entries += entry
                assertNull(guard.begin(entry))
            }
            guard.finishPageStart(page) { }
            entries.forEach {
                assertNull(guard.begin(it))
                assertFalse(guard.admission.isCurrent(it))
                assertNull(guard.admission.beginClaim(it, true))
            }
            assertTrue(guard.isCurrent(checkNotNull(guard.begin())))
        }
    }

    @Test
    fun validatedExternalActionCanReenterWhileOtherThreadRetiresEpoch() {
        val epoch = DedicatedOwnerEpoch()
        val guard = ClientAuthObservationGuard(epoch)
        val snapshot = checkNotNull(guard.begin())
        val pool = Executors.newSingleThreadExecutor()
        val actionEntered = CountDownLatch(1)
        val retired = CountDownLatch(1)
        try {
            val writer = pool.submit {
                assertTrue(actionEntered.await(5, TimeUnit.SECONDS))
                epoch.advance { }
                guard.invalidate { }
                retired.countDown()
            }
            assertTrue(guard.isCurrent(snapshot))
            assertFalse(Thread.holdsLock(epoch))
            actionEntered.countDown()
            assertTrue(retired.await(5, TimeUnit.SECONDS))
            guard.invalidate { } // Reentrant external callback must remain safe.
            assertFalse(guard.isCurrent(snapshot))
            writer.get(5, TimeUnit.SECONDS)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun invalidationAndNewerPageStartCompeteWithTransferExactlyOnce() {
        var epoch = 20L
        val guard = ClientAuthObservationGuard { epoch }
        val (stale, _) = guard.beginPageStart { "old" }
        guard.invalidate { }
        epoch++
        val (live, selected) = guard.beginPageStart { "new" }
        epoch++
        var transferred = false
        guard.finishPageStart(stale) { transferred = true }
        assertFalse(transferred)
        guard.finishPageStart(live) {
            assertEquals(22L, it)
            assertEquals("new", selected)
            transferred = true
        }
        assertTrue(transferred)
        guard.finishPageStart(live) { error("duplicate transfer") }
    }
}
