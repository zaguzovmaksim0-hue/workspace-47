package dev.junta.firmamobile.afirma.servlet

import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal fun interface AfirmaRequestResolver {
    suspend fun resolve(request: AfirmaDeferredInvocation): PreparedAfirmaOperation
}

/** A consumed configuration can produce a reviewable operation, never consent.
 * Retrieval and result cipher configurations are independent, as in the pinned
 * launcher, which reparses the complete downloaded XML instead of merging it.
 */
internal class AfirmaDeferredResolver(
    private val transport: AfirmaRequestTransport = AfirmaServletTransport(),
    private val operationFactory: suspend (AfirmaServletInvocation) -> PreparedAfirmaOperation = {
        nativeOperation(it)
    },
    private val parsingDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AfirmaRequestResolver {
    override suspend fun resolve(request: AfirmaDeferredInvocation): PreparedAfirmaOperation {
        request.begin()
        var parsed: AfirmaServletInvocation? = null
        var prepared: PreparedAfirmaOperation? = null
        var delivered = false
        var encoded: ByteArray? = null
        try {
            val wire = transport.retrieve(request.retrievalUrl, request.fileId).use { it.take() }
            encoded = wire
            withContext(parsingDispatcher) {
                currentCoroutineContext().ensureActive()
                parsed = parseResponse(request, wire)
                currentCoroutineContext().ensureActive()
            }
            currentCoroutineContext().ensureActive()
            val invocation = checkNotNull(parsed)
            val operation = operationFactory(invocation)
            prepared = operation
            // The operation factory takes ownership only after return.
            parsed = null
            require(invocation.externalContext == null || matchesReview(invocation, operation.details))
            currentCoroutineContext().ensureActive()
            delivered = true
            return operation
        } catch (e: CancellationException) { throw e }
        catch (e: AfirmaRetrievalException) { throw e }
        catch (_: Exception) { throw AfirmaRetrievalException(AfirmaRetrievalProblem.INVALID) }
        finally {
            encoded?.fill(0)
            if (!delivered) { parsed?.close(); prepared?.close() }
            request.close()
        }
    }

    private fun parseResponse(request: AfirmaDeferredInvocation, encoded: ByteArray): AfirmaServletInvocation {
        checkWire(encoded)
        val plain = request.decodeResponse(encoded)
        return try {
            val document = AfirmaConfigurationXml.parse(plain)
            checkBindings(request, document)
            acceptedInvocation(AfirmaServletInvocationParser.parseRetrieved(
                document.operation, request.sourceOrigin, document.values, request.externalContext,
            ))
        } finally { plain.fill(0) }
    }

    private fun acceptedInvocation(result: AfirmaServletParseResult): AfirmaServletInvocation {
        if (result is AfirmaServletParseResult.Accepted) return result.invocation
        if (result is AfirmaServletParseResult.Deferred) result.invocation.close()
        if (result is AfirmaServletParseResult.Save) result.invocation.close()
        throw AfirmaRetrievalException(
            if (result is AfirmaServletParseResult.Invalid) AfirmaRetrievalProblem.INVALID
            else AfirmaRetrievalProblem.UNSUPPORTED,
        )
    }

    private fun checkWire(encoded: ByteArray) {
        if (encoded.size > AfirmaDeferredInvocation.MAX_WIRE_BYTES)
            throw AfirmaRetrievalException(AfirmaRetrievalProblem.TOO_LARGE)
        if (hasErrorPrefix(encoded)) throw AfirmaRetrievalException(AfirmaRetrievalProblem.UNAVAILABLE)
    }

    private fun checkBindings(request: AfirmaDeferredInvocation, document: AfirmaXmlParameters) {
        require(document.operation == request.operation)
        val responseId = request.expectedResponseId
        require(responseId == null || document.values["id"] == responseId)
        request.expectedStorageUrl?.let { expected ->
            val returned = document.values["stservlet"]
            require(returned != null && sameEndpoint(expected, returned))
        }
    }

    private fun hasErrorPrefix(bytes: ByteArray): Boolean {
        val prefix = "ERR-"
        return bytes.size >= prefix.length && prefix.indices.all {
            bytes[it].toInt().toChar().equals(prefix[it], ignoreCase = true)
        }
    }

    private fun sameEndpoint(expected: URI, actual: String): Boolean = runCatching {
        AfirmaEndpointPolicy.canonical(expected) == AfirmaEndpointPolicy.canonical(URI(actual))
    }.getOrDefault(false)
}
