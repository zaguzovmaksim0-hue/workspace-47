package dev.junta.firmamobile.browser

import kotlin.random.Random
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

class InteractiveTlsDownloadLeaseTest {
    private val owner = Any()
    private val issued = 100L
    private val duration = InteractiveTlsDownloadLease.LIFETIME_NANOS
    private val fingerprint = "a".repeat(64)
    private val selection = InteractiveTlsSelection(fingerprint, 0L)

    private val endpoint = InteractiveTlsEndpoint("sede.example.es", 8443)

    private fun lease() = InteractiveTlsDownloadLease(owner, 7L, endpoint, fingerprint, issued)

    @Test fun exactEndpointAndOwnerAreRequired() {
        val lease = lease()
        assertTrue(lease.permits(owner, 7, InteractiveTlsEndpoint("SEDE.example.es", 8443), selection, issued))
        assertFalse(lease.permits(Any(), 7, endpoint, selection, issued))
        assertFalse(lease.permits(owner, 8, endpoint, selection, issued))
        assertFalse(lease.permits(owner, 7, InteractiveTlsEndpoint("other.example.es", 8443), selection, issued))
        assertFalse(lease.permits(owner, 7, InteractiveTlsEndpoint("sede.example.es", 443), selection, issued))
        assertTrue(lease.permits(owner, 7, endpoint, selection, issued))
        val target = URI("https://sede.example.es:8443/receipt?ticket=1")
        val transfer = checkNotNull(lease.reserve(target, "GET"))
        assertNull(lease.reserve(target, "GET"))
        assertFalse(transfer.isActive())
        assertFalse(transfer.begin(URI("https://sede.example.es:8443/other"), "GET"))
        assertFalse(transfer.begin(target, "POST"))
        assertTrue(transfer.begin(target, "GET"))
        assertTrue(transfer.isActive())
        assertFalse(transfer.begin(target, "GET"))
        assertTrue(transfer.finish())
        assertFalse(transfer.isActive())
        assertFalse(transfer.begin(target, "GET"))
        assertNotNull(lease.reserve(target, "GET"))
    }

    @Test fun expiryBoundaryAndRollbackAreTerminal() {
        val lease = lease()
        assertTrue(lease.permits(owner, 7, endpoint, selection, issued + duration - 1))
        assertFalse(lease.permits(owner, 7, endpoint, selection, issued + duration))
        assertFalse(lease.permits(owner, 7, endpoint, selection, issued))
        val rolledBack = lease()
        assertFalse(rolledBack.permits(owner, 7, endpoint, selection, issued - 1))
        assertFalse(rolledBack.permits(owner, 7, endpoint, selection, issued))
    }

    @Test fun lockReplacementAndExplicitRevocationCannotBeUndone() {
        for (replacement in listOf(null, "b".repeat(64))) {
            val lease = lease()
            assertFalse(lease.permits(owner, 7, endpoint, InteractiveTlsSelection(replacement, 0L), issued))
            assertFalse(lease.permits(owner, 7, endpoint, selection, issued))
        }
        val lease = lease()
        lease.revoke()
        assertFalse(lease.permits(owner, 7, endpoint, selection, issued))
    }

    @Test fun concurrentReservationHasExactlyOneWinnerAndRevocationCancelsIt() {
        val lease = lease()
        val target = URI("https://sede.example.es:8443/receipt")
        val start = CountDownLatch(1)
        val winners = AtomicInteger()
        val canceled = AtomicInteger()
        val workers = List(16) {
            Thread {
                check(start.await(5, TimeUnit.SECONDS))
                lease.reserve(target, "GET")?.let { transfer ->
                    if (transfer.begin(target, "GET")) {
                        winners.incrementAndGet()
                        transfer.watchCancellation { canceled.incrementAndGet() }
                    }
                }
            }.apply { start() }
        }
        start.countDown()
        workers.forEach { it.join(5000); assertFalse(it.isAlive) }
        assertEquals(1, winners.get())
        lease.revoke()
        assertEquals(1, canceled.get())
        assertNull(lease.reserve(target, "GET"))
    }

    @Test fun seeded500CaseProperty() {
        val random = Random(467688)
        repeat(500) { index ->
            val owner = Any()
            val epoch = random.nextLong(1, Long.MAX_VALUE - 1)
            val host = "sede-${random.nextInt(1, 100000)}.example.es"
            val port = random.nextInt(1, 65535)
            val fingerprint = List(64) { "0123456789abcdef"[random.nextInt(16)] }.joinToString("")
            val issued = random.nextLong(0, Long.MAX_VALUE - duration)
            val endpoint = InteractiveTlsEndpoint(host, port)
            val generation = random.nextLong(1, Long.MAX_VALUE - 1)
            val lease = InteractiveTlsDownloadLease(owner, epoch, endpoint, fingerprint, issued, generation)
            // Stratification guarantees both allowed and denied examples for every dimension.
            val mutation = index % 11
            val candidateOwner = if (mutation == 1) Any() else owner
            val candidateEpoch = if (mutation == 2) epoch + 1 else epoch
            val candidateHost = if (mutation == 3) "other.$host" else host.uppercase(java.util.Locale.ROOT)
            val candidatePort = if (mutation == 4) port + 1 else port
            val candidateFingerprint = when (mutation) {
                5 -> null
                6 -> "x$fingerprint"
                else -> fingerprint
            }
            val now = when (mutation) {
                7 -> issued + duration
                8 -> issued - 1
                else -> issued + random.nextLong(duration)
            }
            if (mutation == 9) lease.revoke()
            val result = lease.permits(candidateOwner, candidateEpoch,
                InteractiveTlsEndpoint(candidateHost, candidatePort),
                InteractiveTlsSelection(candidateFingerprint, if (mutation == 10) generation + 1 else generation), now)
            if (mutation == 0) assertTrue("case $index", result) else assertFalse("case $index", result)
            val after = lease.permits(owner, epoch, endpoint, InteractiveTlsSelection(fingerprint, generation), issued)
            if (mutation in 5..10) assertFalse("terminal case $index", after)
            else assertTrue("scope mismatch must not renew or revoke case $index", after)
        }
    }
}
