package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.signing.LocalSignatureResult
import dev.junta.firmamobile.signing.PdfPreviewSource
import java.net.URI
import java.security.MessageDigest
import java.time.Clock
import java.util.Base64
import java.util.Date
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Generic single triphase, XML/JSON remote batch and local JSON batch. PRE
 * is supplied by the user-approved signing service. It is not represented as
 * independently reconstructed original document content on this device. */
internal class NativeMultiPhaseOperation(
    private val invocation: AfirmaServletInvocation,
    private val services: NativeSigningServiceTransport = NativeHttpsSigningService(),
    private val storage: AfirmaResultTransport = AfirmaServletTransport(),
    private val clock: Clock = Clock.systemUTC(),
) : PreparedAfirmaOperation {
    private val remote = checkNotNull(invocation.remoteOptions).also { options ->
        if (invocation.operation == AfirmaServletOperation.COUNTERSIGN) {
            requireNotNull(NativeCounterSignTarget.supported(options.properties[NativeCounterSignTarget.PROPERTY]))
        }
        require(!options.localBatch || options.batch?.items.orEmpty().none(::requestsLocalVisiblePlacement))
        options.batch?.items?.filter { it.operation == "countersign" }?.forEach {
            requireNotNull(NativeCounterSignTarget.supported(it.extraProperties[NativeCounterSignTarget.PROPERTY]))
        }
    }
    private val formatPresentation = when {
        remote.batch != null && remote.localBatch && remote.batch.items.any {
            it.operation == "cosign" && it.format.equals("CAdES", true)
        } -> NativeMultiPhaseFormat.LOCAL_CADES_COSIGN_BATCH
        remote.batch != null && remote.localBatch -> NativeMultiPhaseFormat.LOCAL_BATCH
        remote.batch != null -> NativeMultiPhaseFormat.REMOTE_BATCH
        else -> NativeMultiPhaseFormat.TRIPHASE
    }
    private val started = AtomicBoolean(false)
    @Volatile private var closed = false
    override val pdfPreviews: Map<Int, PdfPreviewSource?> = when {
        remote.batch != null -> remote.batch.items.mapIndexedNotNull { index, item ->
            if (NativePadesOptions.acceptsFormat(item.format)) {
                index to PdfPreviewSource.fromLocalInput(NativeAfirmaLimits.PDF_INPUT_BYTES) {
                    check(!closed && !started.get())
                    AfirmaServletInvocationParser.strictBase64(item.dataReference, NativeAfirmaLimits.PDF_INPUT_BYTES)
                }
            } else null
        }.toMap()
        NativeRemoteOptions.wireFormat(remote.format) == "pades" -> mapOf(
            0 to PdfPreviewSource.fromLocalInput(NativeAfirmaLimits.PDF_INPUT_BYTES, allowLeadingPrefix = true) {
                check(!closed && !started.get())
                invocation.payloadCopy()
            },
        )
        else -> emptyMap()
    }
    override var resultSummary: AfirmaResultSummary? = null
        private set
    @Volatile override var batchReceipt: NativeBatchReceipt? = null
        private set

    private fun recordBatch(outcomes: List<NativeBatchProtocol.Outcome>, origin: NativeBatchReceipt.Origin) {
        val snapshot = NativeBatchReceipt.from(checkNotNull(remote.batch), outcomes, origin)
        batchReceipt = snapshot
        resultSummary = NativeBatchProtocol.summary(outcomes)
    }

    private val batchReview = remote.batch?.let { batch ->
        NativeBatchConsentReview.from(batch, remote.localBatch).also { review ->
            require(!remote.localBatch || !batch.stopOnError || review.documents.none {
                it.operation == "countersign" && it.counterSignScope?.targetCount == null
            })
        }
    }

    override val details: AfirmaConsentDetails = invocation.payloadCopy().let { bytes ->
        try { AfirmaConsentDetails(invocation.sourceOrigin, destination(invocation.storageUrl),
            invocation.operation.name.lowercase(), if (remote.batch != null) "Batch" else remote.presentationFormat,
            checkNotNull(invocation.algorithm).let { with(NativeTriphaseCodec) { it.wireName() } }, bytes.size,
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) },
            externalContext = invocation.externalContext,
            multiPhaseFormat = formatPresentation,
            serviceDestinations = listOfNotNull(remote.preUrl, remote.postUrl).map(::destination).distinct(),
            batchItems = remote.batch?.items?.size, delegatedSigning = !remote.localBatch,
            counterSignScope = if (invocation.operation == AfirmaServletOperation.COUNTERSIGN)
                NativeCounterSignScope(checkNotNull(NativeCounterSignTarget.supported(
                    remote.properties[NativeCounterSignTarget.PROPERTY]))) else null,
            batchReview = batchReview,
            requiresExactCertificate = invocation.requiresExactCertificate,
            providedDigestItems = if (remote.localBatch) remote.batch?.items?.count {
                it.operation == "sign" && it.format.equals("CAdES", true) &&
                    it.extraProperties.containsKey(NativePrecalculatedHash.PROPERTY)
            } ?: 0 else 0,
            signaturePolicyItems = if (remote.localBatch) remote.batch?.items?.count {
                hasLocalPolicy(it)
            } ?: 0 else 0)
        } finally { bytes.fill(0) }
    }
    private val keyCheck = NativeIdentityKeyCheck()

    override fun detailsForIdentity(identity: UnlockedIdentity): AfirmaConsentDetails =
        details.copy(algorithm = invocation.resolveAlgorithm(identity.certificate)?.let {
            with(NativeTriphaseCodec) { it.wireName() }
        })

    override fun certificateCompatible(identity: UnlockedIdentity): Boolean = runCatching {
        if (!invocation.matchesCertificate(identity.certificate)) return@runCatching false
        identity.certificate.checkValidity(Date.from(clock.instant()))
        val usage = identity.certificate.keyUsage
        (usage == null || usage.getOrElse(0) { false } || usage.getOrElse(1) { false }) &&
            invocation.resolveAlgorithm(identity.certificate)?.let { keyCheck.accepts(identity, it) } == true
    }.getOrDefault(false)

    override suspend fun execute(identity: UnlockedIdentity, authorizeUpload: suspend () -> Unit): AfirmaDeliveryResult =
        executeWithCheckpoints(identity, {}, authorizeUpload)

    override suspend fun executeWithCheckpoints(identity: UnlockedIdentity, checkpoint: suspend () -> Unit,
        authorizeUpload: suspend () -> Unit): AfirmaDeliveryResult {
        check(started.compareAndSet(false, true) && !closed)
        val payload = invocation.payloadCopy(); val cipher = invocation.cipherCopy()
        val key = invocation.key; val endpoint = invocation.storageUrl; val id = invocation.sessionId
        var postStarted = false
        suspend fun checkOwner() { currentCoroutineContext().ensureActive(); check(!closed); checkpoint(); check(!closed && certificateCompatible(identity)) }
        try {
            checkOwner()
            val algorithm = checkNotNull(invocation.resolveAlgorithm(identity.certificate)) {
                "Unsupported certificate/digest combination"
            }
            val certificate = identity.certificate.encoded
            try {
                val certEncoded = cipher?.encode(certificate) ?: if (remote.batch != null && remote.needCertificate) {
                    AfirmaIntermediateCipher.encodeLast(certificate, key)
                } else {
                    AfirmaIntermediateCipher.encode(certificate, key)
                }
                val result: ByteArray
                if (remote.localBatch) {
                    result = localBatch(payload, identity, algorithm, ::checkOwner)
                    checkOwner(); authorizeUpload()
                } else if (remote.batch != null) {
                    val batch = remote.batch
                    val label = if (batch.json) "json" else "xml"
                    val certs = identity.chain.ifEmpty { listOf(identity.certificate) }.joinToString(";") { url64(it.encoded) }
                    checkOwner()
                    val descriptor = batch.resolvedPayload(payload, algorithm)
                    val preBytes = try {
                        services.exchange(
                            checkNotNull(remote.preUrl), mapOf(label to url64(descriptor), "certs" to certs),
                        ).use { it.take() }
                    } finally { descriptor.fill(0) }
                    val pre = try { NativeBatchProtocol.pre(preBytes, batch) } finally { preBytes.fill(0) }
                    if (pre.session == null || batch.stopOnError && pre.errors.isNotEmpty()) {
                        val outcomes = batch.items.map { item ->
                            pre.errors.singleOrNull { it.id == item.id }
                                ?: NativeBatchProtocol.Outcome(item.id, "SKIPPED")
                        }
                        result = NativeBatchProtocol.jsonReport(outcomes)
                        recordBatch(outcomes, NativeBatchReceipt.Origin.SERVICE)
                        checkOwner(); authorizeUpload()
                    } else {
                        val signed = NativeTriphaseCodec.sign(pre.session, identity, algorithm, ::checkOwner)
                        // Capture actual completed local contributions before
                        // POST. Repeated counter-signature targets share an ID.
                        val signedIds = signed.signs.map { it.id }.toSet()
                        val td = if (batch.json) NativeTriphaseCodec.encodeJson(signed) else checkNotNull(NativeTriphaseXml.encode(signed))
                        val resolved = batch.resolvedPayload(payload, algorithm)
                        val postDescriptor = try {
                            if (batch.json) NativeBatchProtocol.descriptorForPost(resolved, pre.errors)
                            else resolved.copyOf()
                        } finally { resolved.fill(0) }
                        try {
                            checkOwner(); authorizeUpload(); checkOwner(); postStarted = true
                            result = services.exchange(checkNotNull(remote.postUrl),
                                mapOf(label to url64(postDescriptor), "certs" to certs, "tridata" to url64(td)),
                            ).use { it.take() }
                        } finally { td.fill(0); postDescriptor.fill(0) }
                        try {
                            val outcomes = NativeBatchProtocol.results(result, batch, pre.errors, signedIds)
                            recordBatch(outcomes, NativeBatchReceipt.Origin.SERVICE)
                        } catch (error: Exception) {
                            result.fill(0)
                            throw error
                        }
                    }
                } else {
                    val operation = when (invocation.operation) {
                        AfirmaServletOperation.SIGN -> "sign"; AfirmaServletOperation.COSIGN -> "cosign"
                        AfirmaServletOperation.COUNTERSIGN -> "countersign"; else -> error("Invalid single operation")
                    }
                    val certs = identity.chain.ifEmpty { listOf(identity.certificate) }.joinToString(",") { url64(it.encoded) }
                    val parameters = NativeJavaProperties.encode(remote.properties)
                    val common = linkedMapOf("cop" to operation, "format" to remote.format,
                        "algo" to with(NativeTriphaseCodec) { algorithm.wireName() }, "cert" to certs,
                        "doc" to url64(payload), "params" to url64(parameters))
                    parameters.fill(0)
                    checkOwner()
                    val pre = services.exchange(checkNotNull(remote.preUrl), common + ("op" to "pre")).use { it.take() }
                    val session = try {
                        val xml = AfirmaServletInvocationParser.strictBase64(
                            pre.toString(Charsets.UTF_8).trim(), NativeAfirmaLimits.PHASE_METADATA_BYTES,
                        )
                        try { NativeTriphaseXml.parse(xml) ?: error("Invalid pre-signature") } finally { xml.fill(0) }
                    } finally { pre.fill(0) }
                    session.format?.let { require(it.equals(remote.format, true)) }
                    val signed = NativeTriphaseCodec.sign(session, identity, algorithm, ::checkOwner)
                    val xml = checkNotNull(NativeTriphaseXml.encode(signed))
                    val response = try {
                        checkOwner(); authorizeUpload(); checkOwner(); postStarted = true
                        services.exchange(checkNotNull(remote.postUrl), common + mapOf("op" to "post", "session" to url64(xml))).use { it.take() }
                    } finally { xml.fill(0) }
                    result = try {
                        val text = response.toString(Charsets.UTF_8).trim(); require(text.startsWith("OK NEWID="))
                        AfirmaServletInvocationParser.strictBase64(
                            text.removePrefix("OK NEWID="), NativeAfirmaLimits.resultBytes(remote.format),
                        )
                    } finally { response.fill(0) }
                    resultSummary = AfirmaResultSummary.ServiceResult
                }
                try {
                    checkOwner()
                    val encoded = cipher?.encode(result) ?: if (remote.batch == null || !remote.needCertificate) {
                        AfirmaIntermediateCipher.encodeLast(result, key)
                    } else {
                        AfirmaIntermediateCipher.encode(result, key)
                    }
                    val wire = if (remote.batch != null) encoded + if (remote.needCertificate) "|$certEncoded" else "" else "$certEncoded|$encoded"
                    val delivered = storage.store(endpoint, id, wire)
                    // POST may have saved individual signatures even when the
                    // final browser-facing receipt did not reach its servlet.
                    return if (postStarted && delivered != AfirmaDeliveryResult.ACKNOWLEDGED &&
                        delivered != AfirmaDeliveryResult.HANDED_TO_PAGE
                    ) AfirmaDeliveryResult.UNCERTAIN else delivered
                } finally { result.fill(0) }
            } finally { certificate.fill(0) }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) {
            if (postStarted) return AfirmaDeliveryResult.UNCERTAIN
            throw error
        } finally { payload.fill(0); cipher?.close() }
    }

    private suspend fun localBatch(payload: ByteArray, identity: UnlockedIdentity,
        algorithm: dev.junta.firmamobile.signing.SigningAlgorithm, checkpoint: suspend () -> Unit): ByteArray {
        val batch = checkNotNull(remote.batch); require(batch.json)
        val rows = mutableListOf<MutableMap<String, Any?>>()
        var failed = false
        var retainedSignatureChars = 0L
        for (item in batch.items) {
            checkpoint()
            if (failed && batch.stopOnError) { rows += linkedMapOf("id" to item.id, "result" to "SKIPPED"); continue }
            var bytes: ByteArray? = null
            try {
                if (item.operation == "countersign") {
                    requireNotNull(batchReview?.documents?.get(rows.size)?.counterSignScope?.targetCount)
                }
                bytes = AfirmaServletInvocationParser.strictBase64(
                    item.dataReference, NativeAfirmaLimits.DOCUMENT_BYTES,
                )
                val input = bytes
                val signed = withContext(Dispatchers.Default) { signLocal(input, item, identity, algorithm) }
                check(signed is LocalSignatureResult.Success)
                val encoded = signed.signature.use { it.withBytes { data -> Base64.getEncoder().encodeToString(data) } }
                checkpoint()
                require(retainedSignatureChars + encoded.length <= NativeAfirmaLimits.BATCH_SIGNATURE_CHARS) {
                    "Local batch result exceeds budget"
                }
                retainedSignatureChars += encoded.length
                rows += linkedMapOf("id" to item.id, "result" to "DONE_AND_SAVED", "signature" to encoded)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                failed = true
                if (batch.stopOnError) markSkipped(rows)
                rows += linkedMapOf("id" to item.id, "result" to "ERROR_PRE", "description" to "Local signing failed or requires an unsupported constraint")
            } finally { bytes?.fill(0) }
        }
        val result = NativeProtocolJson.encodeBatchResult(mapOf("signs" to rows))
        recordBatch(NativeBatchProtocol.localResults(result, batch), NativeBatchReceipt.Origin.LOCAL)
        return result
    }
    private fun signLocal(bytes: ByteArray, item: NativeBatchItem, identity: UnlockedIdentity,
        algorithm: dev.junta.firmamobile.signing.SigningAlgorithm): LocalSignatureResult {
        if (item.operation == "countersign") return signLocalCounter(bytes, item, identity, algorithm, clock)
        if (NativePadesOptions.acceptsFormat(item.format)) {
            val options = requireNotNull(NativePadesOptions.parseWithPolicy(item.extraProperties))
            // Until per-document placement is surfaced in batch review, do not broaden batch consent.
            require(options.visiblePlacement == null)
            return NativePadesEngine(clock).sign(bytes, identity, algorithm, options, item.operation == "cosign")
        }
        NativeXadesOptions.parse(item.format, item.extraProperties)?.let {
            require(item.operation == "sign")
            return NativeXadesEngine(clock).sign(bytes, identity, algorithm, it)
        }
        require(item.format.equals("CAdES", true))
        val options = AfirmaServletInvocationParser.cadesOptions(item.extraProperties,
            item.operation == "sign", algorithm)
        options.hash?.let { hash ->
            require(hash.accepts(bytes, algorithm))
            return NativeCadesEngine(clock = clock).signDigestWithPolicy(bytes, identity, algorithm, options.policy)
        }
        if (item.operation == "cosign") {
            val mode = options.detached.takeIf { "mode" in item.extraProperties }
            return NativeCadesCoSignEngine(clock).cosignWithPolicy(bytes, identity, algorithm, mode, options.policy)
        }
        require(item.operation == "sign")
        return NativeCadesEngine(clock = clock).signWithPolicy(bytes, identity, algorithm,
            options.detachedForSize(bytes.size), options.policy)
    }

    override suspend fun notifyCancellation(authorizeUpload: suspend () -> Unit): AfirmaDeliveryResult {
        check(started.compareAndSet(false, true) && !closed)
        val endpoint = invocation.storageUrl; val id = invocation.sessionId
        invocation.close(); authorizeUpload(); currentCoroutineContext().ensureActive(); check(!closed)
        return storage.store(endpoint, id, "CANCEL")
    }
    override fun close() {
        closed = true
        keyCheck.clear()
        invocation.close()
        batchReceipt = null
        pdfPreviews.values.forEach { it?.close() }
    }
    private fun url64(bytes: ByteArray) = Base64.getUrlEncoder().encodeToString(bytes)
}

private fun destination(uri: URI) = AfirmaEndpointPolicy.recipient(uri)

private fun markSkipped(rows: List<MutableMap<String, Any?>>) {
    rows.forEach { it["result"] = "SKIPPED"; it.remove("signature") }
}

private fun hasLocalPolicy(item: NativeBatchItem): Boolean {
    val supported = when {
        item.format.equals("CAdES", true) -> item.operation in setOf("sign", "cosign", "countersign")
        NativePadesOptions.acceptsFormat(item.format) -> item.operation in setOf("sign", "cosign")
        NativeXadesOptions.acceptsFormat(item.format) -> item.operation == "sign"
        else -> false
    }
    return supported && item.extraProperties.keys.any { name ->
        name in NativeCadesPolicy.PROPERTY_NAMES || name == NativeSignaturePolicyExpansion.PROPERTY
    }
}


internal fun nativeOperation(
    invocation: AfirmaServletInvocation,
    resultTransport: AfirmaResultTransport = AfirmaServletTransport(),
    clock: Clock = Clock.systemUTC(),
): PreparedAfirmaOperation = if (invocation.input != null) {
    PendingDocumentOperation(invocation, resultTransport, clock)
} else if (invocation.remoteOptions != null) {
    NativeMultiPhaseOperation(invocation, storage = resultTransport, clock = clock)
} else {
    NativeAfirmaOperation(invocation, transport = resultTransport, clock = clock)
}

private fun signLocalCounter(bytes: ByteArray, item: NativeBatchItem, identity: UnlockedIdentity,
    algorithm: dev.junta.firmamobile.signing.SigningAlgorithm, clock: java.time.Clock): LocalSignatureResult {
    require(item.format.equals("CAdES", true))
    val target = checkNotNull(NativeCounterSignTarget.parse(item.extraProperties[NativeCounterSignTarget.PROPERTY]))
    require(target != NativeCounterSignTarget.SIGNERS)
    val properties = item.extraProperties - NativeCounterSignTarget.PROPERTY
    val options = AfirmaServletInvocationParser.cadesOptions(properties, false, algorithm)
    val mode = options.detached.takeIf { "mode" in item.extraProperties }
    return NativeCadesCounterSignEngine(clock).countersign(
        bytes, identity, algorithm, NativeCounterSignOptions(target, mode, options.policy))
}

/** Batch review has no placement approval; reject even incomplete placement requests. */
internal fun requestsLocalVisiblePlacement(item: NativeBatchItem): Boolean =
    NativePadesOptions.acceptsFormat(item.format) &&
        item.extraProperties.keys.any { it in NativePadesVisiblePlacement.properties }
