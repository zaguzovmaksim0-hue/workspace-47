package dev.junta.firmamobile.afirma.servlet

import java.net.URI

internal class RelayResultTransport(
    private val store: AfirmaRelayStore,
    private val lease: AfirmaRelayStore.ReservationLease,
    private val fallback: AfirmaResultTransport,
    private val consumeTimeoutMillis: Long = 15_000,
) : AfirmaResultTransport {
    override suspend fun store(endpoint: URI, sessionId: String, result: String): AfirmaDeliveryResult {
        val relayed = relayResult(endpoint, sessionId, result)
        return relayed ?: fallback.store(endpoint, sessionId, result)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private suspend fun relayResult(
        endpoint: URI,
        sessionId: String,
        result: String,
    ): AfirmaDeliveryResult? {
        val origin = relayServletOrigin(endpoint) ?: return null
        val blocked = sessionId == lease.sessionId && store.isBlocked(lease.scope, origin)
        val receipt = if (blocked) store.offerResult(lease, result, origin) else null
        return when {
            receipt == null -> null
            store.awaitReceipt(receipt, consumeTimeoutMillis) -> AfirmaDeliveryResult.HANDED_TO_PAGE
            else -> {
                val withdrawn = store.withdraw(lease)
                if (!withdrawn && receipt.isCompleted && receipt.getCompleted()) {
                    AfirmaDeliveryResult.HANDED_TO_PAGE
                } else {
                    null
                }
            }
        }
    }
}

internal class RelayRequestTransport(
    private val store: AfirmaRelayStore,
    private val scope: AfirmaRelayStore.Scope,
    private val fallback: AfirmaRequestTransport,
) : AfirmaRequestTransport {
    override suspend fun retrieve(endpoint: URI, fileId: String): AfirmaRetrievedBytes {
        val data = store.takeUpload(scope, fileId)
        return data?.let { AfirmaRetrievedBytes(it.toByteArray(Charsets.UTF_8)) }
            ?: fallback.retrieve(endpoint, fileId)
    }
}
