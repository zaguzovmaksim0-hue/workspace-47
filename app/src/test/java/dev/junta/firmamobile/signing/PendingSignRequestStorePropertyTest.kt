package dev.junta.firmamobile.signing

import dev.junta.firmamobile.browser.NavigationId
import dev.junta.firmamobile.network.TrustedOrigin
import java.security.MessageDigest
import java.time.Clock
import java.time.DateTimeException
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingSignRequestStorePropertyTest {
    @Test
    fun constructorEnforcesRetentionAndCapacityBounds() {
        val lifetime = Duration.ofSeconds(10)
        assertThrows(IllegalArgumentException::class.java) {
            PendingSignRequestStore(lifetime = lifetime, replayRetention = Duration.ofSeconds(9))
        }
        assertThrows(IllegalArgumentException::class.java) {
            PendingSignRequestStore(lifetime = Duration.ZERO, replayRetention = lifetime)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PendingSignRequestStore(lifetime = Duration.ofNanos(-1), replayRetention = lifetime)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PendingSignRequestStore(
                lifetime = Duration.ofSeconds(Long.MAX_VALUE),
                replayRetention = Duration.ofSeconds(Long.MAX_VALUE),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            PendingSignRequestStore(lifetime = lifetime, replayRetention = lifetime, maxReplayEntries = 0)
        }
        val equalRetention = PendingSignRequestStore(
            lifetime = lifetime,
            replayRetention = lifetime,
            monotonicNanos = { 100L },
        )
        assertNull(equalRetention.peek())
    }

    @Test
    fun putExceptionsWipeUnownedCopiesAndPreservePreviousPending() {
        val nowNanos = 1_000L
        val cleared = mutableListOf<Boolean>()
        val store = PendingSignRequestStore(
            clock = Clock.fixed(BASE_INSTANT, ZoneOffset.UTC),
            lifetime = Duration.ofSeconds(10),
            observer = SensitiveSigningCopyObserver(cleared::add),
            monotonicNanos = { nowNanos },
            replayRetention = Duration.ofSeconds(30),
        )
        val first = makeRequest(UUID(0L, 1L), nowNanos = nowNanos)
        val firstSummary = store.put(first)

        val overflowing = makeRequest(UUID(0L, 2L), nowNanos = nowNanos, observedAt = Instant.MAX)
        assertThrows(DateTimeException::class.java) { store.put(overflowing) }
        assertEquals(listOf(true, true), cleared)
        assertEquals(firstSummary, store.peek())

        val throwingClose = makeRequest(
            id = UUID(0L, 3L),
            nowNanos = nowNanos,
            payloadObserver = SensitiveSigningCopyObserver { throw IllegalStateException("close observer boom") },
        )
        assertThrows(IllegalStateException::class.java) { store.put(throwingClose) }
        assertEquals(listOf(true, true, true), cleared)
        assertEquals(firstSummary, store.peek())

        val accepted = store.consume(validationFor(first.requestId)) as PendingConsumeResult.Accepted
        accepted.request.use { it.withPayload { payload -> assertArrayEquals(DEFAULT_PAYLOAD, payload) } }
        assertTrue(cleared.all { it })
    }

    @Test
    fun clearPendingDetachesStateAndFinishesZeroizationWhenObserverThrows() {
        val cleared = mutableListOf<Boolean>()
        val store = PendingSignRequestStore(
            clock = Clock.fixed(BASE_INSTANT, ZoneOffset.UTC),
            lifetime = Duration.ofSeconds(10),
            observer = SensitiveSigningCopyObserver { allZero ->
                cleared.add(allZero)
                throw IllegalStateException("synthetic observer failure")
            },
            monotonicNanos = { 5_000L },
            replayRetention = Duration.ofSeconds(30),
        )
        val request = makeRequest(UUID(0L, 9L), nowNanos = 5_000L)
        store.put(request)

        store.clear(ConsumeError.CANCELLED)

        assertNull(store.peek())
        assertEquals(listOf(true, true), cleared)
        val replay = store.consume(validationFor(request.requestId)) as PendingConsumeResult.Rejected
        assertEquals(ConsumeError.ALREADY_CONSUMED, replay.error)
    }

    @Test
    fun seededStateMachineModelMatchesStoreInvariants() {
        val random = Random(13_005)
        runBoundaryPrefix()
        repeat(64) { iteration ->
            val startNanos = if (iteration % 4 == 0) Long.MAX_VALUE - 20L else 100L + iteration * 13L
            val harness = ModelHarness(startNanos)
            repeat(48) { step -> harness.runRandomStep(random, iteration, step) }
        }
    }

    private fun runBoundaryPrefix() {
        val harness = ModelHarness(Long.MAX_VALUE - 5L)
        val id1 = UUID(1L, 1L)
        harness.putFresh(id1, "prefix-1")
        harness.advance(9L)
        assertEquals(id1, harness.store.peek()?.requestId)
        harness.advance(1L)
        assertNull(harness.store.peek())
        val replay = harness.store.consume(validationFor(id1)) as PendingConsumeResult.Rejected
        assertEquals(ConsumeError.ALREADY_CONSUMED, replay.error)
        harness.syncPeek()
        repeat(3) { idx -> harness.putFresh(UUID(1L, idx + 2L), "prefix-fill-$idx") }
        assertThrows(IllegalStateException::class.java) {
            harness.store.put(makeRequest(UUID(1L, 99L), nowNanos = harness.nowNanos))
        }
        assertEquals(UUID(1L, 4L), harness.store.peek()?.requestId)
        harness.advance(30L)
        harness.putFresh(UUID(1L, 100L), "prefix-after-prune")
    }

    private inner class ModelHarness(var nowNanos: Long) {
        private var civilNow: Instant = BASE_INSTANT
        private val cleared = mutableListOf<Boolean>()
        val store = PendingSignRequestStore(
            clock = Clock.fixed(BASE_INSTANT, ZoneOffset.UTC),
            lifetime = Duration.ofNanos(LIFETIME_NANOS),
            observer = SensitiveSigningCopyObserver(cleared::add),
            monotonicNanos = { nowNanos },
            replayRetention = Duration.ofNanos(RETENTION_NANOS),
            maxReplayEntries = REPLAY_CAPACITY,
        )
        private var current: ModelPending? = null
        private val replay = LinkedHashMap<UUID, Long>()
        private val knownIds = mutableListOf<UUID>()

        fun advance(deltaNanos: Long) {
            nowNanos += deltaNanos
        }

        fun syncPeek() {
            val active = current
            if (active != null && isExpired(active.startNanos)) clearModelPending()
            assertEquals(current?.id, store.peek()?.requestId)
            assertTrue(cleared.all { it })
        }

        fun putFresh(id: UUID, trace: String) {
            pruneReplay()
            val summary = store.put(makeRequest(id, nowNanos = nowNanos, observedAt = civilNow))
            clearModelPending()
            replay[id] = nowNanos
            knownIds.add(id)
            current = ModelPending(id, nowNanos)
            assertEquals(trace, id, summary.requestId)
            syncPeek()
        }

        fun runRandomStep(random: Random, iteration: Int, step: Int) {
            val trace = "seed=13005 iter=$iteration step=$step"
            when (random.nextInt(10)) {
                0, 1 -> stepPut(random, trace)
                2 -> stepDuplicateCurrent(trace)
                3 -> stepConsumeMatching(trace)
                4 -> stepConsumeMismatch(random, trace)
                5 -> {
                    store.clear(ConsumeError.CANCELLED)
                    clearModelPending()
                    assertNull(trace, store.peek())
                    assertTrue(trace, cleared.all { it })
                }
                6 -> {
                    advance(longArrayOf(0L, 1L, 9L, 10L, 11L, 30L)[random.nextInt(6)])
                    syncPeek()
                }
                7 -> {
                    civilNow = if (random.nextBoolean()) civilNow.plusSeconds(3600) else civilNow.minusSeconds(3600)
                    syncPeek()
                }
                8 -> stepClockRollback(trace)
                else -> syncPeek()
            }
        }

        private fun stepPut(random: Random, trace: String) {
            val id = if (knownIds.isNotEmpty() && random.nextInt(4) == 0) {
                knownIds[random.nextInt(knownIds.size)]
            } else {
                UUID(random.nextLong(), random.nextLong())
            }
            val expiredReq = random.nextInt(5) == 0
            val observedNanos = if (expiredReq) nowNanos - LIFETIME_NANOS else nowNanos
            pruneReplay()
            val isCurrent = current?.id == id
            val req = makeRequest(id, nowNanos = observedNanos, observedAt = civilNow)
            when {
                isCurrent || id in replay -> {
                    assertThrows(trace, IllegalArgumentException::class.java) { store.put(req) }
                    if (isCurrent) clearModelPending()
                }
                expiredReq -> assertThrows(trace, IllegalArgumentException::class.java) { store.put(req) }
                replay.size >= REPLAY_CAPACITY -> {
                    assertThrows(trace, IllegalStateException::class.java) { store.put(req) }
                }
                else -> {
                    val summary = store.put(req)
                    clearModelPending()
                    replay[id] = nowNanos
                    knownIds.add(id)
                    current = ModelPending(id, nowNanos)
                    assertEquals(trace, id, summary.requestId)
                }
            }
            syncPeek()
        }

        private fun stepDuplicateCurrent(trace: String) {
            val active = current ?: return
            assertThrows(trace, IllegalArgumentException::class.java) {
                store.put(makeRequest(active.id, nowNanos = nowNanos, observedAt = civilNow))
            }
            clearModelPending()
            syncPeek()
        }

        private fun stepConsumeMatching(trace: String) {
            val targetId = current?.id ?: knownIds.lastOrNull() ?: UUID(0L, 42L)
            val result = store.consume(validationFor(targetId))
            val active = current
            when {
                active == null -> {
                    pruneReplay()
                    val expected = if (targetId in replay) ConsumeError.ALREADY_CONSUMED else ConsumeError.NOT_FOUND
                    assertEquals(trace, expected, (result as PendingConsumeResult.Rejected).error)
                }
                isExpired(active.startNanos) -> {
                    clearModelPending()
                    assertEquals(trace, ConsumeError.REQUEST_EXPIRED, (result as PendingConsumeResult.Rejected).error)
                }
                targetId != active.id -> assertEquals(
                    trace,
                    ConsumeError.NOT_FOUND,
                    (result as PendingConsumeResult.Rejected).error,
                )
                else -> {
                    (result as PendingConsumeResult.Accepted).request.use { owned ->
                        owned.withPayload { assertArrayEquals(trace, DEFAULT_PAYLOAD, it) }
                    }
                    clearModelPending()
                }
            }
            syncPeek()
        }

        private fun stepConsumeMismatch(random: Random, trace: String) {
            val active = current ?: return
            val kind = random.nextInt(5)
            val ctx = when (kind) {
                0 -> validationFor(UUID(active.id.mostSignificantBits xor 1L, active.id.leastSignificantBits))
                1 -> validationFor(active.id).copy(profileId = "other")
                2 -> validationFor(active.id).copy(origin = ORIGIN_B)
                3 -> validationFor(active.id).copy(navigationId = NavigationId("nav-other"))
                else -> validationFor(active.id).copy(payloadFingerprint = OTHER_FINGERPRINT)
            }
            val result = store.consume(ctx) as PendingConsumeResult.Rejected
            if (isExpired(active.startNanos)) {
                clearModelPending()
                assertEquals(trace, ConsumeError.REQUEST_EXPIRED, result.error)
            } else if (kind == 0) {
                assertEquals(trace, ConsumeError.NOT_FOUND, result.error)
            } else {
                val expected = when (kind) {
                    1 -> ConsumeError.PROFILE_CHANGED
                    2 -> ConsumeError.ORIGIN_CHANGED
                    3 -> ConsumeError.NAVIGATION_CHANGED
                    else -> ConsumeError.PAYLOAD_CHANGED
                }
                clearModelPending()
                assertEquals(trace, expected, result.error)
            }
            syncPeek()
        }

        private fun stepClockRollback(trace: String) {
            val saved = nowNanos
            nowNanos = saved - 5L
            val active = current
            if (active != null && (nowNanos - active.startNanos) < 0L) {
                assertNull(trace, store.peek())
                clearModelPending()
            }
            nowNanos = saved
            syncPeek()
        }

        private fun clearModelPending() {
            val active = current ?: return
            current = null
            pruneReplay()
            if (active.id in replay) replay[active.id] = nowNanos
        }

        private fun pruneReplay() {
            val it = replay.entries.iterator()
            while (it.hasNext()) {
                if ((nowNanos - it.next().value) >= RETENTION_NANOS) it.remove()
            }
        }

        private fun isExpired(startNanos: Long): Boolean {
            val elapsed = nowNanos - startNanos
            return elapsed < 0L || elapsed >= LIFETIME_NANOS
        }
    }

    private data class ModelPending(val id: UUID, val startNanos: Long)

    private fun makeRequest(
        id: UUID,
        nowNanos: Long,
        observedAt: Instant = BASE_INSTANT,
        payloadObserver: SensitiveSigningCopyObserver = SensitiveSigningCopyObserver {},
    ) = NormalizedSignRequest(
        requestId = id,
        protocolId = SigningProtocolId("junta-miniapplet-cades-v1"),
        context = SigningContext(
            profileId = "p1",
            profileVersion = 1,
            origin = ORIGIN_A,
            navigationId = NavigationId("nav-1"),
            observedAt = observedAt,
        ),
        algorithm = SigningAlgorithm.SHA256_WITH_RSA,
        format = SigningFormat.CADES,
        safeDescription = "Test signing request",
        payload = DEFAULT_PAYLOAD.copyOf(),
        observedAtMonotonicNanos = nowNanos,
        payloadObserver = payloadObserver,
    )

    private fun validationFor(id: UUID) = PendingValidationContext(
        requestId = id,
        profileId = "p1",
        profileVersion = 1,
        origin = ORIGIN_A,
        navigationId = NavigationId("nav-1"),
        payloadFingerprint = DEFAULT_FINGERPRINT,
    )

    private companion object {
        const val LIFETIME_NANOS = 10L
        const val RETENTION_NANOS = 30L
        const val REPLAY_CAPACITY = 4
        val BASE_INSTANT: Instant = Instant.parse("2030-01-01T00:00:00Z")
        val ORIGIN_A = TrustedOrigin("https", "www.juntadeandalucia.es", 443)
        val ORIGIN_B = TrustedOrigin("https", "sede.juntadeandalucia.es", 443)
        val DEFAULT_PAYLOAD = "synthetic-payload".encodeToByteArray()
        val DEFAULT_FINGERPRINT: ByteArray = MessageDigest.getInstance("SHA-256").digest(DEFAULT_PAYLOAD)
        val OTHER_FINGERPRINT: ByteArray = MessageDigest.getInstance("SHA-256").digest("other".encodeToByteArray())
    }
}
