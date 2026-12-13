package dev.junta.firmamobile.cosign

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CosignRouteTest {
    private val document = "Autorización para el trámite".toByteArray()
    private val version = 7L
    private val actors = List(3) { CosignActor(UUID(1, it.toLong()), UUID(2, it.toLong())) }
    private val signers = actors.mapIndexed { i, actor ->
        CosignSigner(actor, CosignRole.entries[i], keys[i].public)
    }

    @Test
    fun serialRequiresEachOriginalAndThePrecedingVerifiedReceipt() {
        val route = create(CosignMode.SERIAL)
        val first = actors.first()
        val second = actors[1]
        assertEquals(listOf(first), ready(route))
        assertDenied(CosignFailure.WAITING, route.challenge(second, version, document))
        val proof = sign(challenge(route, first), keys.first())
        assertDenied(CosignFailure.WAITING, route.record(second, version, document, proof))
        assertEquals(CosignResult.Recorded, route.record(first, version, document, proof))
        val next = challenge(route, second)
        val predecessor = hash(proof)
        proof.fill(0)
        assertTrue(next.decodeToString().contains("previous:$predecessor\n"))
        assertArrayEquals(next, challenge(route, second))
        val secondProof = sign(next, keys[1])
        assertDenied(CosignFailure.VERSION, route.record(second, version + 1L, document, secondProof))
        assertDenied(CosignFailure.CONTENT, route.record(second, version, document + 0, secondProof))
        assertDenied(CosignFailure.CONTENT, route.record(second, version, document.reversedArray(), secondProof))
        assertEquals(listOf(second), ready(route))
        assertEquals(CosignResult.Recorded, route.record(second, version, document, secondProof))
        assertEquals(listOf(actors.last()), ready(route))
        assertFalse(route.isComplete)
    }

    @Test
    fun parallelAcceptsDetachedReceiptsInReverseOrderWithoutReissuingChallenges() {
        val route = create(CosignMode.PARALLEL)
        val receipts = actors.mapIndexed { i, actor -> sign(challenge(route, actor), keys[i]) }
        for (i in actors.indices.reversed()) {
            assertEquals(actors.take(i + 1), ready(route))
            assertEquals(CosignResult.Recorded, route.record(actors[i], version, document.copyOf(), receipts[i]))
            assertDenied(CosignFailure.DUPLICATE, route.record(actors[i], version, document, receipts[i]))
        }
        assertTrue(route.isComplete)
        assertTrue(ready(route).isEmpty())
        assertFalse(route.cancel())
    }

    @Test
    fun receiptCoversExactlyThePinnedActorProfileDocumentAndRoute() {
        val route = create(CosignMode.PARALLEL)
        val actor = actors[0]
        val bytes = challenge(route, actor)
        val text = bytes.decodeToString()
        assertTrue(text.contains("sha256:${hash(document)}\n"))
        assertTrue(text.contains("version:$version\n"))
        assertTrue(text.contains("actor:${actor.person}\nprofile:${actor.profile}\n"))
        assertTrue(text.contains("role:${signers[0].role.name}\n"))
        val proof = sign(bytes, keys[0])
        val impostor = actor.copy(profile = actors[1].profile)
        assertDenied(CosignFailure.UNKNOWN_ACTOR, route.record(impostor, version, document, proof))
        assertDenied(CosignFailure.BAD_RECEIPT, route.record(actors[1], version, document, proof))
        val other = create(CosignMode.PARALLEL)
        assertDenied(CosignFailure.BAD_RECEIPT, other.record(actor, version, document, proof))
        val changed = text.replace("version:$version", "version:8").toByteArray()
        val invalid = listOf(
            sign(bytes, keys[1]), sign(changed, keys[0]), hash(bytes).toByteArray(),
            sign(document, keys[0]), proof.reversedArray(), byteArrayOf(), proof + 0
        )
        for (bad in invalid) assertDenied(CosignFailure.BAD_RECEIPT, route.record(actor, version, document, bad))
        assertEquals(actors, ready(route))
        assertEquals(CosignResult.Recorded, route.record(actor, version, document, proof))
    }

    @Test
    fun cancellationPreservesRecordedStepsButBlocksAlreadyIssuedRequests() {
        val route = create(CosignMode.PARALLEL)
        val proof = sign(challenge(route, actors[1]), keys[1])
        val first = sign(challenge(route, actors.first()), keys.first())
        assertEquals(CosignResult.Recorded, route.record(actors.first(), version, document, first))
        assertTrue(route.cancel())
        assertFalse(route.cancel())
        assertDenied(CosignFailure.CANCELLED, route.record(actors[1], version, document, proof))
        assertDenied(CosignFailure.CANCELLED, route.challenge(actors[2], version, document))
        val cancelled = CosignState.CANCELLED
        assertEquals(listOf(CosignState.RECORDED, cancelled, cancelled), route.progress().map { it.state })
        assertFalse(route.isComplete)
    }

    @Test
    fun enrollmentRejectsAmbiguousIdentitiesSharedOrWeakKeysAndInvalidBounds() {
        fun enroll(roster: List<CosignSigner>) = CosignRoute(CosignMode.SERIAL, roster, version, document)
        val first = signers.first()
        val duplicateKey = CosignSigner(actors[1], CosignRole.OTHER, keys.first().public)
        val samePerson = CosignSigner(actors[0].copy(profile = actors[1].profile), CosignRole.OTHER, keys[1].public)
        val weak = KeyPairGenerator.getInstance("RSA").run {
            initialize(1024)
            generateKeyPair().public
        }
        assertThrows(IllegalArgumentException::class.java) { CosignSigner(actors[1], CosignRole.OTHER, weak) }
        assertThrows(IllegalArgumentException::class.java) { CosignActor(UUID(0, 0), actors.first().profile) }
        val illegal = listOf(listOf(first), listOf(first, duplicateKey), listOf(first, samePerson), List(33) { first })
        for (roster in illegal) assertThrows(IllegalArgumentException::class.java) { enroll(roster) }
        assertThrows(IllegalArgumentException::class.java) { CosignRoute(CosignMode.SERIAL, signers, 0L, document) }
        assertThrows(IllegalArgumentException::class.java) {
            CosignRoute(CosignMode.SERIAL, signers, 1L, byteArrayOf())
        }
        assertThrows(IllegalArgumentException::class.java) {
            CosignRoute(CosignMode.SERIAL, signers, version, ByteArray(32 * 1024 * 1024 + 1))
        }
    }

    @Test
    fun changesToInputsAndChallengeDoNotReplacePinnedStateOrLeakToLogs() {
        val roster = signers.toMutableList()
        val original = document.copyOf()
        val route = CosignRoute(CosignMode.PARALLEL, roster, version, original)
        val actor = actors.first()
        val challenge = route.challenge(actor, version, original) as CosignResult.Ready
        val expected = challenge.payload.copyOf()
        challenge.payload.fill(0)
        original.fill(0)
        roster.clear()
        assertArrayEquals(expected, challenge(route, actor))
        assertDenied(CosignFailure.CONTENT, route.challenge(actor, version, original))
        assertEquals(actors, ready(route))
        val log = listOf(actor, signers.first(), route, challenge, route.progress()).joinToString()
        val ids = listOf(actor.person.toString(), actor.profile.toString(), hash(document), document.decodeToString())
        for (sensitive in ids) {
            assertFalse(log.contains(sensitive))
        }
    }

    @Test
    fun sameCompanyCanHaveTwoDirectorsWithSeparateKeysAndProfilesMustMatch() {
        val company = UUID(5, 9)
        val directors = actors.take(2).mapIndexed { i, actor ->
            CosignSigner(actor.copy(profile = company), CosignRole.DIRECTOR, keys[i].public)
        }
        val route = CosignRoute(CosignMode.SERIAL, directors, version, document)
        directors.forEachIndexed { i, director ->
            val proof = sign(challenge(route, director.actor), keys[i])
            assertDenied(CosignFailure.UNKNOWN_ACTOR, route.record(actors[i], version, document, proof))
            assertEquals(CosignResult.Recorded, route.record(director.actor, version, document, proof))
        }
        assertTrue(route.isComplete)
    }

    @Test
    fun racingCallbacksConsumeEachSlotOnlyOnce() {
        val route = create(CosignMode.PARALLEL)
        val receipts = actors.mapIndexed { i, actor -> sign(challenge(route, actor), keys[i]) }
        val go = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(6)
        try {
            val attempts = List(24) { n ->
                val i = n % actors.size
                pool.submit(Callable {
                    check(go.await(10, TimeUnit.SECONDS))
                    route.record(actors[i], version, document, receipts[i])
                })
            }
            go.countDown()
            val results = attempts.map { it.get(10, TimeUnit.SECONDS) }
            assertEquals(actors.size, results.count { it == CosignResult.Recorded })
            val duplicate = CosignResult.Rejected(CosignFailure.DUPLICATE)
            assertEquals(attempts.size - actors.size, results.count { it == duplicate })
            assertTrue(route.isComplete)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun seededSchedulesMatchAnIndependentReadinessModelAndRejectOneBitChanges() {
        val random = Random(44019)
        for (mode in CosignMode.entries) repeat(28) {
            val order = signers.shuffled(random)
            val input = random.nextBytes(random.nextInt(1, 8193))
            val revision = random.nextLong(1L, Long.MAX_VALUE)
            val route = CosignRoute(mode, order, revision, input)
            val pending = order.map { it.actor }.toMutableList()
            while (pending.isNotEmpty()) {
                val available = if (mode == CosignMode.PARALLEL) pending else pending.take(1)
                assertEquals(available, ready(route))
                val actor = available.random(random)
                if (mode == CosignMode.SERIAL && pending.size > 1) {
                    assertDenied(CosignFailure.WAITING, route.challenge(pending.last(), revision, input))
                }
                val payload = (route.challenge(actor, revision, input) as CosignResult.Ready).payload
                val proof = sign(payload, keys[actors.indexOf(actor)])
                val changed = flipBit(input, random)
                assertDenied(CosignFailure.CONTENT, route.record(actor, revision, changed, proof))
                assertDenied(CosignFailure.BAD_RECEIPT, route.record(actor, revision, input, flipBit(proof, random)))
                assertEquals(available, ready(route))
                assertEquals(CosignResult.Recorded, route.record(actor, revision, input, proof))
                pending.remove(actor)
                assertEquals(pending.isEmpty(), route.isComplete)
            }
            assertTrue(ready(route).isEmpty())
        }
    }

    private fun flipBit(input: ByteArray, random: Random): ByteArray {
        val i = random.nextInt(input.size)
        val changed = input.copyOf()
        changed[i] = (changed[i].toInt() xor (1 shl random.nextInt(Byte.SIZE_BITS))).toByte()
        return changed
    }

    @Test
    fun receiptWireFormatCommitsToEveryMemberAndRejectsASkippedPredecessor() {
        val route = create(CosignMode.SERIAL)
        val actor = actors.first()
        val input = challenge(route, actor)
        val routeId = UUID.fromString(input.decodeToString().lines()[1].removePrefix("route:"))
        val roster = actors.mapIndexed { i, member ->
            val pin = hash(keys[i].public.encoded)
            "${member.person}:${member.profile}:${signers[i].role.name}:$pin"
        }.joinToString("\n")
        val expected = listOf(
            "dev.junta.firmamobile/cosign-receipt/v1", "route:$routeId", "mode:SERIAL",
            "roster:${hash(roster.toByteArray())}", "version:$version", "bytes:${document.size}",
            "sha256:${hash(document)}", "step:1", "actor:${actor.person}", "profile:${actor.profile}",
            "role:SPOUSE", "previous:none"
        ).joinToString("\n", postfix = "\n")
        assertArrayEquals(expected.toByteArray(), input)
        assertEquals(CosignResult.Recorded, route.record(actor, version, document, sign(input, keys[0])))
        val next = challenge(route, actors[1]).decodeToString()
        val skipped = next.substringBefore("previous:") + "previous:none\n"
        val forged = sign(skipped.toByteArray(), keys[1])
        assertDenied(CosignFailure.BAD_RECEIPT, route.record(actors[1], version, document, forged))
        assertEquals(listOf(actors[1]), ready(route))
    }

    private fun create(mode: CosignMode) = CosignRoute(mode, signers, version, document)

    private fun challenge(route: CosignRoute, who: CosignActor): ByteArray =
        (route.challenge(who, version, document) as CosignResult.Ready).payload

    private fun ready(route: CosignRoute) =
        route.progress().filter { it.state == CosignState.READY }.map { it.actor }

    private fun assertDenied(expected: CosignFailure, result: CosignResult) {
        assertEquals(CosignResult.Rejected(expected), result)
    }

    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()

    private fun sign(bytes: ByteArray, key: KeyPair): ByteArray =
        Signature.getInstance("SHA256withRSA").run {
            initSign(key.private)
            update(bytes)
            sign()
        }

    private companion object {
        val keys: List<KeyPair> by lazy {
            val generator = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
            List(3) { generator.generateKeyPair() }
        }
    }
}
