package dev.junta.firmamobile.signing

import android.util.JsonReader
import android.util.JsonToken
import dev.junta.firmamobile.afirma.servlet.NativeBatchProtocol
import dev.junta.firmamobile.network.BurgosBatchUrlPolicy
import dev.junta.firmamobile.network.ExtremaduraBatchUrlPolicy
import dev.junta.firmamobile.network.HuescaBatchUrlPolicy
import dev.junta.firmamobile.network.LaPalmaBatchUrlPolicy
import dev.junta.firmamobile.network.MelillaBatchUrlOperation
import dev.junta.firmamobile.network.MelillaBatchUrlPolicy
import dev.junta.firmamobile.network.MelillaBatchUrlValidation
import dev.junta.firmamobile.network.ProfileHttpCancellation
import dev.junta.firmamobile.network.ProfileHttpFailure
import dev.junta.firmamobile.network.ProfileHttpRequest
import dev.junta.firmamobile.network.ProfileHttpResult
import dev.junta.firmamobile.network.ProfileHttpTransport
import dev.junta.firmamobile.network.TrustedOrigin
import dev.junta.firmamobile.network.ValidatedNetworkUrl
import java.io.ByteArrayOutputStream
import java.io.StringReader
import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.security.cert.X509Certificate
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/**
 * Executes the public Melilla AutoFirma JSON batch presign/postsign contract.
 * Runtime URLs remain fixed to [MelillaBatchUrlPolicy].
 */
class MelillaBatchProtocolAdapter internal constructor(
    transport: ProfileHttpTransport,
    urlPolicy: MelillaBatchUrlPolicy = MelillaBatchUrlPolicy(),
) : BatchSigningProtocolAdapter {
    private val delegate = StaBatchProtocolAdapter(
        transport = transport,
        contract = StaBatchProtocolContract(
            id = ID,
            profileId = PROFILE_ID,
            profileVersion = PROFILE_VERSION,
            origin = TrustedOrigin("https", "sede.melilla.es", 443),
            urlValidator = StaBatchUrlValidator { rawUrl, operation, operationId, documentId ->
                urlPolicy.validate(rawUrl, operation, operationId, documentId)
            },
        ),
    )

    override val id: SigningProtocolId = ID

    override fun prepare(
        request: NormalizedBatchSigningRequest,
        certificateChain: List<X509Certificate>,
    ): BatchProtocolPrepareResult = delegate.prepare(request, certificateChain)

    override fun complete(
        request: NormalizedBatchSigningRequest,
        preSign: BatchPreSignResult,
        localSignatures: List<LocalSignature>,
    ): BatchProtocolCompletionResult = delegate.complete(request, preSign, localSignatures)

    companion object {
        val ID = SigningProtocolId("melilla-batch-autoscript-v1")
        private const val PROFILE_ID = "melilla-sede"
        private const val PROFILE_VERSION = 2
    }
}

/**
 * Executes the same observed STA batch wire contract for the fixed Extremadura profile.
 * Its protocol id, profile identity, origin, and runtime URL policy are independent from Melilla.
 */
class ExtremaduraBatchProtocolAdapter internal constructor(
    transport: ProfileHttpTransport,
    urlPolicy: ExtremaduraBatchUrlPolicy = ExtremaduraBatchUrlPolicy(),
) : BatchSigningProtocolAdapter {
    private val delegate = StaBatchProtocolAdapter(
        transport = transport,
        contract = StaBatchProtocolContract(
            id = ID,
            profileId = PROFILE_ID,
            profileVersion = PROFILE_VERSION,
            origin = TrustedOrigin("https", "tramites.juntaex.es", 443),
            urlValidator = StaBatchUrlValidator { rawUrl, operation, operationId, documentId ->
                urlPolicy.validate(rawUrl, operation, operationId, documentId)
            },
        ),
    )

    override val id: SigningProtocolId = ID

    override fun prepare(
        request: NormalizedBatchSigningRequest,
        certificateChain: List<X509Certificate>,
    ): BatchProtocolPrepareResult = delegate.prepare(request, certificateChain)

    override fun complete(
        request: NormalizedBatchSigningRequest,
        preSign: BatchPreSignResult,
        localSignatures: List<LocalSignature>,
    ): BatchProtocolCompletionResult = delegate.complete(request, preSign, localSignatures)

    companion object {
        val ID = SigningProtocolId("extremadura-batch-autoscript-v1")
        private const val PROFILE_ID = "extremadura-tramites"
        private const val PROFILE_VERSION = 2
    }
}

/**
 * Executes the observed STA batch wire contract for the fixed Cabildo de La Palma profile.
 * The protocol id, profile identity, origin, and runtime URL policy remain portal-specific.
 */
class LaPalmaBatchProtocolAdapter internal constructor(
    transport: ProfileHttpTransport,
    urlPolicy: LaPalmaBatchUrlPolicy = LaPalmaBatchUrlPolicy(),
) : BatchSigningProtocolAdapter {
    private val delegate = StaBatchProtocolAdapter(
        transport = transport,
        contract = StaBatchProtocolContract(
            id = ID,
            profileId = PROFILE_ID,
            profileVersion = PROFILE_VERSION,
            origin = TrustedOrigin("https", "sedeelectronica.cabildodelapalma.es", 443),
            urlValidator = StaBatchUrlValidator { rawUrl, operation, operationId, documentId ->
                urlPolicy.validate(rawUrl, operation, operationId, documentId)
            },
        ),
    )

    override val id: SigningProtocolId = ID

    override fun prepare(
        request: NormalizedBatchSigningRequest,
        certificateChain: List<X509Certificate>,
    ): BatchProtocolPrepareResult = delegate.prepare(request, certificateChain)

    override fun complete(
        request: NormalizedBatchSigningRequest,
        preSign: BatchPreSignResult,
        localSignatures: List<LocalSignature>,
    ): BatchProtocolCompletionResult = delegate.complete(request, preSign, localSignatures)

    companion object {
        val ID = SigningProtocolId("la-palma-batch-autoscript-v1")
        private const val PROFILE_ID = "la-palma-sede-electronica"
        private const val PROFILE_VERSION = 1
    }
}

/**
 * Executes the observed STA batch wire contract for Diputación de Huesca's fixed OVC profile.
 */
class HuescaBatchProtocolAdapter internal constructor(
    transport: ProfileHttpTransport,
    urlPolicy: HuescaBatchUrlPolicy = HuescaBatchUrlPolicy(),
) : BatchSigningProtocolAdapter {
    private val delegate = StaBatchProtocolAdapter(
        transport = transport,
        contract = StaBatchProtocolContract(
            id = ID,
            profileId = PROFILE_ID,
            profileVersion = PROFILE_VERSION,
            origin = TrustedOrigin("https", "ovc24.dphuesca.es", 443),
            urlValidator = StaBatchUrlValidator { rawUrl, operation, operationId, documentId ->
                urlPolicy.validate(rawUrl, operation, operationId, documentId)
            },
        ),
    )

    override val id: SigningProtocolId = ID

    override fun prepare(
        request: NormalizedBatchSigningRequest,
        certificateChain: List<X509Certificate>,
    ): BatchProtocolPrepareResult = delegate.prepare(request, certificateChain)

    override fun complete(
        request: NormalizedBatchSigningRequest,
        preSign: BatchPreSignResult,
        localSignatures: List<LocalSignature>,
    ): BatchProtocolCompletionResult = delegate.complete(request, preSign, localSignatures)

    companion object {
        val ID = SigningProtocolId("huesca-batch-autoscript-v1")
        private const val PROFILE_ID = "diputacion-huesca-portal"
        private const val PROFILE_VERSION = 2
    }
}


/** Executes the observed STA batch contract for the exact Burgos Registro profile. */
class BurgosBatchProtocolAdapter internal constructor(
    transport: ProfileHttpTransport,
    urlPolicy: BurgosBatchUrlPolicy = BurgosBatchUrlPolicy(),
) : BatchSigningProtocolAdapter {
    private val delegate = StaBatchProtocolAdapter(
        transport = transport,
        contract = StaBatchProtocolContract(
            id = ID,
            profileId = PROFILE_ID,
            profileVersion = PROFILE_VERSION,
            origin = TrustedOrigin("https", "registro.diputaciondeburgos.es", 443),
            urlValidator = StaBatchUrlValidator { rawUrl, operation, operationId, documentId ->
                urlPolicy.validate(rawUrl, operation, operationId, documentId)
            },
        ),
    )
    override val id: SigningProtocolId = ID
    override fun prepare(request: NormalizedBatchSigningRequest, certificateChain: List<X509Certificate>): BatchProtocolPrepareResult =
        delegate.prepare(request, certificateChain)
    override fun complete(
        request: NormalizedBatchSigningRequest,
        preSign: BatchPreSignResult,
        localSignatures: List<LocalSignature>,
    ): BatchProtocolCompletionResult = delegate.complete(request, preSign, localSignatures)

    companion object {
        val ID = SigningProtocolId("burgos-batch-autoscript-v1")
        private const val PROFILE_ID = "diputacion-burgos-portal"
        private const val PROFILE_VERSION = 2
    }
}

private data class StaBatchProtocolContract(
    val id: SigningProtocolId,
    val profileId: String,
    val profileVersion: Int,
    val origin: TrustedOrigin,
    val urlValidator: StaBatchUrlValidator,
)

private fun interface StaBatchUrlValidator {
    fun validate(
        rawUrl: String,
        expectedOperation: MelillaBatchUrlOperation,
        expectedOperationId: String?,
        expectedDocumentId: String?,
    ): MelillaBatchUrlValidation
}

private class StaBatchProtocolAdapter(
    private val transport: ProfileHttpTransport,
    private val contract: StaBatchProtocolContract,
) : BatchSigningProtocolAdapter {
    override val id: SigningProtocolId = contract.id

    override fun prepare(
        request: NormalizedBatchSigningRequest,
        certificateChain: List<X509Certificate>,
    ): BatchProtocolPrepareResult {
        if (!request.isOpen() || !request.matchesContract() || certificateChain.isEmpty() ||
            certificateChain.size > MAX_CERTIFICATES
        ) {
            return BatchProtocolPrepareResult.Failure(SigningErrorCode.INVALID_REQUEST)
        }
        val urls = validateUrls(request)
            ?: return BatchProtocolPrepareResult.Failure(SigningErrorCode.INVALID_REQUEST)
        val batchJson = try {
            buildBatchJson(request)
        } catch (_: Exception) {
            return BatchProtocolPrepareResult.Failure(SigningErrorCode.INVALID_REQUEST)
        }
        val jsonParameter = encodeUrlBase64(batchJson)
        batchJson.fill(0)
        val certsParameter = try {
            encodeCertificateChain(certificateChain)
        } catch (_: Exception) {
            jsonParameter.fill(0)
            return BatchProtocolPrepareResult.Failure(SigningErrorCode.INVALID_REQUEST)
        }

        val preBody = try {
            buildFormBody(
                "json" to jsonParameter,
                "certs" to certsParameter,
            )
        } catch (_: Exception) {
            jsonParameter.fill(0)
            certsParameter.fill(0)
            return BatchProtocolPrepareResult.Failure(SigningErrorCode.INVALID_REQUEST)
        }
        val networkResult = try {
            ProfileHttpRequest(ValidatedNetworkUrl(urls.preUrl), preBody).use { httpRequest ->
                post(httpRequest, request.cancellation)
            }
        } catch (_: Exception) {
            preBody.fill(0)
            jsonParameter.fill(0)
            certsParameter.fill(0)
            return BatchProtocolPrepareResult.Failure(SigningErrorCode.PROTOCOL_FAILED)
        }
        preBody.fill(0)

        return when (networkResult) {
            is ProfileHttpResult.Failure -> {
                jsonParameter.fill(0)
                certsParameter.fill(0)
                BatchProtocolPrepareResult.Failure(networkResult.toSigningError())
            }
            is ProfileHttpResult.Success -> networkResult.response.use { response ->
                response.withBody { body ->
                    val parsed = parsePreResponse(request, body)
                    if (parsed == null) {
                        jsonParameter.fill(0)
                        certsParameter.fill(0)
                        BatchProtocolPrepareResult.Failure(SigningErrorCode.PROTOCOL_FAILED)
                    } else {
                        val postJson = if (parsed.outcomes.hasPreErrors) {
                            jsonParameter.fill(0)
                            val rewritten = buildBatchJson(request, parsed.outcomes)
                            try { encodeUrlBase64(rewritten) } finally { rewritten.fill(0) }
                        } else jsonParameter
                        val state = StaBatchPreSignState(
                            urls.postUrl, postJson, certsParameter, parsed.triData, parsed.outcomes,
                        )
                        val result = BatchPreSignResult(request, parsed.inputs, state)
                        parsed.inputs.clearAndZero()
                        BatchProtocolPrepareResult.Success(result)
                    }
                }
            }
        }
    }

    override fun complete(
        request: NormalizedBatchSigningRequest,
        preSign: BatchPreSignResult,
        localSignatures: List<LocalSignature>,
    ): BatchProtocolCompletionResult {
        if (!request.isOpen() || !request.matchesContract() || localSignatures.size != preSign.inputCount) {
            localSignatures.forEach(LocalSignature::close)
            return BatchProtocolCompletionResult.Failure(SigningErrorCode.PROTOCOL_FAILED)
        }
        val owned = preSign.consumeState(request, localSignatures.size)
        if (owned !is StaBatchPreSignState) {
            owned?.close()
            localSignatures.forEach(LocalSignature::close)
            return BatchProtocolCompletionResult.Failure(SigningErrorCode.PROTOCOL_FAILED)
        }
        return try {
            owned.use { completeOwned(request.cancellation, it, localSignatures) }
        } catch (_: Exception) {
            BatchProtocolCompletionResult.Failure(SigningErrorCode.PROTOCOL_FAILED)
        } finally {
            localSignatures.forEach(LocalSignature::close)
        }
    }

    private fun completeOwned(
        cancellation: ProfileHttpCancellation,
        state: StaBatchPreSignState,
        signatures: List<LocalSignature>,
    ): BatchProtocolCompletionResult {
        if (signatures.isEmpty()) return state.outcomes.allErrorsReceipt()
        val body = state.buildPostBody(signatures)
        return try {
            val result = ProfileHttpRequest(ValidatedNetworkUrl(state.postUrl), body).use { post(it, cancellation) }
            completion(result, state.outcomes)
        } finally {
            body.fill(0)
        }
    }

    private fun completion(
        networkResult: ProfileHttpResult,
        outcomes: StaBatchOutcomes,
    ): BatchProtocolCompletionResult = when (networkResult) {
        is ProfileHttpResult.Failure -> BatchProtocolCompletionResult.Failure(networkResult.toSigningError())
        is ProfileHttpResult.Success -> networkResult.response.use { response ->
            response.withBody { body ->
                if (body.isEmpty() || body.size > MAX_WIRE_RESPONSE_BYTES || !isStrictJson(body)) {
                    BatchProtocolCompletionResult.Failure(SigningErrorCode.PROTOCOL_FAILED)
                } else outcomes.postReceipt(body)
            }
        }
    }

    private fun NormalizedBatchSigningRequest.matchesContract(): Boolean =
        protocolId == contract.id &&
            context.profileId == contract.profileId &&
            context.profileVersion == contract.profileVersion &&
            context.origin == contract.origin &&
            algorithm == SigningAlgorithm.SHA256_WITH_RSA &&
            format == BatchSigningFormat.CADES &&
            suboperation == SUBOPERATION_SIGN &&
            !stopOnError &&
            documents.isNotEmpty() &&
            documents.size <= MAX_BATCH_DOCUMENTS &&
            documents.map { it.id }.toSet().size == documents.size &&
            documents.all { document ->
                document.suboperation == null || document.suboperation == SUBOPERATION_SIGN
            }

    private fun validateUrls(request: NormalizedBatchSigningRequest): ValidatedUrls? {
        val pre = contract.urlValidator.validate(
            request.preSignerUrl,
            MelillaBatchUrlOperation.PRESIGN,
            request.operationId,
            null,
        ) as? MelillaBatchUrlValidation.Allowed ?: return null
        val post = contract.urlValidator.validate(
            request.postSignerUrl,
            MelillaBatchUrlOperation.POSTSIGN,
            request.operationId,
            null,
        ) as? MelillaBatchUrlValidation.Allowed ?: return null
        request.documents.forEach { document ->
            val data = contract.urlValidator.validate(
                document.dataReference,
                MelillaBatchUrlOperation.GETDATA,
                request.operationId,
                document.id,
            )
            if (data !is MelillaBatchUrlValidation.Allowed) return null
        }
        return ValidatedUrls(pre.url, post.url)
    }

    private fun buildBatchJson(request: NormalizedBatchSigningRequest, outcomes: StaBatchOutcomes? = null): ByteArray {
        val signs = JSONArray()
        request.documents.forEach { document ->
            outcomes?.failureRow(document.id)?.let { signs.put(it); return@forEach }
            val sign = JSONObject()
                .put("id", document.id)
                .put("datareference", document.dataReference)
                .put("format", document.format.wireName())
            document.suboperation?.let { sign.put("suboperation", it) }
            document.format.extraParams()?.let { extra ->
                val raw = extra.encodeToByteArray()
                val encoded = Base64.getEncoder().encode(raw)
                raw.fill(0)
                try {
                    sign.put("extraparams", String(encoded, StandardCharsets.US_ASCII))
                } finally {
                    encoded.fill(0)
                }
            }
            signs.put(sign)
        }
        return JSONObject()
            .put("algorithm", request.algorithm.wireName())
            .put("format", request.format.wireName())
            .put("suboperation", request.suboperation)
            .put("singlesigns", signs)
            .put("stoponerror", request.stopOnError)
            .toString()
            .encodeToByteArray()
    }

    private fun encodeCertificateChain(certificateChain: List<X509Certificate>): ByteArray {
        val output = ByteArrayOutputStream()
        certificateChain.forEachIndexed { index, certificate ->
            val der = certificate.encoded
            if (der.isEmpty() || der.size > MAX_CERTIFICATE_BYTES) {
                der.fill(0)
                throw IllegalArgumentException("Invalid certificate")
            }
            val encoded = Base64.getUrlEncoder().encode(der)
            der.fill(0)
            try {
                if (index > 0) output.write(';'.code)
                output.write(encoded)
            } finally {
                encoded.fill(0)
            }
            if (output.size() > MAX_CERTS_PARAMETER_BYTES) throw IllegalArgumentException("Certificate chain too large")
        }
        return output.toByteArray()
    }

    private fun parsePreResponse(
        request: NormalizedBatchSigningRequest,
        body: ByteArray,
    ): ParsedPreResponse? {
        if (body.isEmpty() || body.size > MAX_WIRE_RESPONSE_BYTES || !isStrictJson(body)) return null
        val raw = decodeUtf8(body) ?: return null
        val root = try {
            JSONObject(raw)
        } catch (_: Exception) {
            return null
        }
        if (root.keyNames().any { it !in ROOT_KEYS }) return null
        val outcomes = StaBatchOutcomes.from(root, request.documents.map { it.id }) ?: return null
        val triData = when {
            root.has("td") -> root.optJSONObject("td") ?: return null
            outcomes.readyIds.isEmpty() -> JSONObject().put("signinfo", JSONArray())
            else -> return null
        }
        if (triData.keyNames() != TRI_DATA_KEYS) return null
        val signInfo = triData.optJSONArray("signinfo") ?: return null
        if (signInfo.length() != outcomes.readyIds.size) return null

        val inputs = ArrayList<ByteArray>(signInfo.length())
        return try {
            outcomes.readyIds.forEachIndexed { index, id ->
                inputs += decodePre(signInfo.optJSONObject(index), id)
            }
            val triBytes = triData.toString().encodeToByteArray()
            if (triBytes.size > MAX_WIRE_RESPONSE_BYTES) {
                triBytes.fill(0)
                error("Invalid triphase length")
            }
            ParsedPreResponse(inputs, triBytes, outcomes)
        } catch (_: Exception) {
            inputs.clearAndZero()
            null
        }
    }

    private fun post(request: ProfileHttpRequest, cancellation: ProfileHttpCancellation): ProfileHttpResult {
        return try {
            transport.post(request, cancellation)
        } catch (_: Exception) {
            ProfileHttpResult.Failure(
                cancellation.snapshotFailure(ProfileHttpFailure.NETWORK_ERROR),
            )
        }
    }

    private data class ValidatedUrls(val preUrl: URI, val postUrl: URI)

    private data class ParsedPreResponse(
        val inputs: MutableList<ByteArray>,
        val triData: ByteArray,
        val outcomes: StaBatchOutcomes,
    )

    private class StaBatchPreSignState(
        val postUrl: URI,
        jsonParameter: ByteArray,
        certsParameter: ByteArray,
        triData: ByteArray,
        val outcomes: StaBatchOutcomes,
    ) : BatchPreSignState {
        private var jsonParameter: ByteArray? = jsonParameter
        private var certsParameter: ByteArray? = certsParameter
        private var triData: ByteArray? = triData

        @Synchronized
        fun buildPostBody(signatures: List<LocalSignature>): ByteArray {
            val json = checkNotNull(jsonParameter) { "Batch state is closed" }
            val certs = checkNotNull(certsParameter) { "Batch state is closed" }
            val triDataBytes = checkNotNull(triData) { "Batch state is closed" }
            val triDataJson = JSONObject(decodeUtf8(triDataBytes) ?: error("Invalid tri-data"))
            val signInfo = triDataJson.getJSONArray("signinfo")
            if (signInfo.length() != signatures.size) error("Signature count changed")
            signatures.forEachIndexed { index, signature ->
                val params = signInfo.getJSONObject(index).getJSONObject("params")
                val encoded = signature.withBytes { bytes -> Base64.getEncoder().encode(bytes) }
                try {
                    params.put("PK1", String(encoded, StandardCharsets.US_ASCII))
                } finally {
                    encoded.fill(0)
                }
                if (params.optString("NEED_PRE") != "true") {
                    params.remove("PRE")
                }
            }
            val serialized = triDataJson.toString().encodeToByteArray()
            val encodedTriData = encodeUrlBase64(serialized)
            serialized.fill(0)
            return try {
                buildFormBody(
                    "json" to json,
                    "certs" to certs,
                    "tridata" to encodedTriData,
                )
            } finally {
                encodedTriData.fill(0)
            }
        }

        @Synchronized
        override fun close() {
            jsonParameter?.fill(0)
            jsonParameter = null
            certsParameter?.fill(0)
            certsParameter = null
            triData?.fill(0)
            triData = null
        }
    }

    private companion object {
        private fun decodePre(item: JSONObject?, expectedId: String): ByteArray {
            require(item != null && item.keyNames() == SIGN_INFO_KEYS && item.opt("id") == expectedId)
            val params = item.getJSONObject("params")
            val pre = params.opt("PRE")
            require(pre is String && pre.length <= MAX_PRE_BASE64_CHARS)
            require(!params.has("NEED_PRE") || params.opt("NEED_PRE") in setOf("true", "false"))
            val decoded = Base64.getDecoder().decode(pre)
            if (decoded.isEmpty() || decoded.size > MAX_PRE_SIGN_BYTES) {
                decoded.fill(0)
                error("Invalid pre-sign length")
            }
            return decoded
        }

        const val SUBOPERATION_SIGN = "sign"
        private val ROOT_KEYS = setOf("td", "results")
        private val TRI_DATA_KEYS = setOf("signinfo")
        private val SIGN_INFO_KEYS = setOf("id", "params")
        private const val MAX_CERTIFICATES = 16
        private const val MAX_CERTIFICATE_BYTES = 128 * 1024
        private const val MAX_CERTS_PARAMETER_BYTES = 2 * 1024 * 1024
        private const val MAX_PRE_SIGN_BYTES = 1024 * 1024
        private const val MAX_PRE_BASE64_CHARS = ((MAX_PRE_SIGN_BYTES + 2) / 3) * 4
    }
}

/** PRE partitions the approved IDs: failed rows are reported, never signed or resubmitted. */
private class StaBatchOutcomes(
    private val approved: List<String>,
    private val failures: Map<String, NativeBatchProtocol.Outcome>,
) {
    val hasPreErrors = failures.isNotEmpty()
    val readyIds = approved.filterNot(failures::containsKey)

    fun failureRow(id: String): JSONObject? = failures[id]?.let { item ->
        JSONObject().put("id", id).put("result", item.status).apply {
            item.description?.let { put("description", it) }
        }
    }

    fun allErrorsReceipt(): BatchProtocolCompletionResult {
        check(readyIds.isEmpty())
        val rows = JSONArray()
        approved.forEach { rows.put(checkNotNull(failureRow(it))) }
        val bytes = JSONObject().put("signs", rows).toString().encodeToByteArray()
        return BatchProtocolCompletionResult.Success(BatchProtocolResponse(bytes, hasIncompleteDocuments = true))
    }

    fun postReceipt(bytes: ByteArray): BatchProtocolCompletionResult {
        // Delivery is not proof of completion: only a complete, unambiguous structured
        // receipt with a positive NativeBatchProtocol outcome for every approved ID is positive.
        val root = runCatching { JSONObject(bytes.decodeToString()) }.getOrNull()
            ?.takeIf { it.keyNames() == setOf("signs") }
        val rows = root?.optJSONArray("signs")
        val outcomes = rows?.let { parseReceipt(it) }
        if (root == null || rows == null || outcomes == null) {
            // Legacy opaque replies and incomplete reports remain deliverable when PRE
            // succeeded for every document, but cannot drive the completed UI state.
            return unverifiedReceipt(bytes)
        }
        return if (failures.any { (id, failure) -> outcomes[id]?.status != failure.status }) {
            BatchProtocolCompletionResult.Failure(SigningErrorCode.NETWORK_RESULT_UNCERTAIN)
        } else {
            val receipt = retainPreDescriptions(root, rows) ?: bytes.copyOf()
            val incomplete = NativeBatchProtocol.summary(outcomes.values.toList()).positive != approved.size
            boundedReceipt(receipt, incomplete)
        }
    }

    private fun boundedReceipt(bytes: ByteArray, incomplete: Boolean): BatchProtocolCompletionResult =
        if (bytes.size > MAX_WIRE_RESPONSE_BYTES) {
            bytes.fill(0)
            BatchProtocolCompletionResult.Failure(SigningErrorCode.NETWORK_RESULT_UNCERTAIN)
        } else {
            BatchProtocolCompletionResult.Success(BatchProtocolResponse(bytes, incomplete))
        }

    private fun unverifiedReceipt(bytes: ByteArray): BatchProtocolCompletionResult =
        if (hasPreErrors) BatchProtocolCompletionResult.Failure(SigningErrorCode.NETWORK_RESULT_UNCERTAIN)
        else BatchProtocolCompletionResult.Success(BatchProtocolResponse(bytes.copyOf(), hasIncompleteDocuments = true))

    private fun parseReceipt(rows: JSONArray): Map<String, NativeBatchProtocol.Outcome>? = runCatching {
        require(rows.length() == approved.size)
        val entries = (0 until rows.length()).map { parseReceiptEntry(rows.getJSONObject(it)) }
        val byId = entries.associateBy { it.id }
        require(byId.keys == approved.toSet() && byId.size == entries.size)
        byId
    }.getOrNull()

    private fun retainPreDescriptions(root: JSONObject, rows: JSONArray): ByteArray? {
        var changed = false
        for (index in 0 until rows.length()) {
            val row = rows.getJSONObject(index)
            val previous = failures[row.getString("id")]?.description
            if (previous != null && !row.has("description")) {
                row.put("description", previous)
                changed = true
            }
        }
        return if (changed) root.toString().encodeToByteArray() else null
    }

    companion object {
        private val PRE_FAILURES = setOf("ERROR_PRE", "SKIPPED", "NOT_STARTED")
        private val PRE_FIELDS = setOf("id", "result", "description")
        private const val MAX_DESCRIPTION = 4096
        private val RECEIPT_FIELDS = PRE_FIELDS + "signature"
        private val RECEIPT_STATUSES = PRE_FAILURES + setOf(
            "DONE_AND_SAVED", "OK", "DONE_BUT_NOT_SAVED_YET", "ERROR_POST",
            "DONE_BUT_ERROR_SAVING", "DONE_BUT_SAVED_SKIPPED", "SAVE_ROLLBACKED", "KO", "NP",
        )

        private fun parseReceiptEntry(row: JSONObject): NativeBatchProtocol.Outcome {
            require(row.keyNames().all(RECEIPT_FIELDS::contains))
            val id = row.get("id")
            val status = row.get("result")
            val description = row.opt("description")
            require(id is String && status is String && status in RECEIPT_STATUSES)
            require(description == null || description is String && description.length <= MAX_DESCRIPTION)
            require(!row.has("signature") || row.opt("signature") is String)
            return NativeBatchProtocol.Outcome(id, status, description as? String)
        }

        fun from(root: JSONObject, approved: List<String>): StaBatchOutcomes? = try {
            val rows = if (root.has("results")) root.getJSONArray("results") else JSONArray()
            require(rows.length() <= approved.size)
            val failures = (0 until rows.length()).map { parseFailure(rows.getJSONObject(it)) }.associateBy { it.id }
            require(rows.length() == failures.size && approved.containsAll(failures.keys))
            StaBatchOutcomes(approved, failures)
        } catch (_: Exception) {
            null
        }

        private fun parseFailure(row: JSONObject): NativeBatchProtocol.Outcome {
            require(row.keyNames().all(PRE_FIELDS::contains))
            val id = row.get("id")
            val status = row.get("result")
            require(id is String && status is String && status in PRE_FAILURES)
            val note = row.opt("description")
            require(note == null || note is String && note.length <= MAX_DESCRIPTION)
            return NativeBatchProtocol.Outcome(id, status, note as? String)
        }
    }
}

private fun BatchSigningFormat.wireName(): String = when (this) {
    BatchSigningFormat.CADES -> "CAdES"
    BatchSigningFormat.PADES -> "PAdES"
    BatchSigningFormat.XADES -> "XAdES"
}

private fun BatchSigningFormat.extraParams(): String? = when (this) {
    BatchSigningFormat.CADES -> null
    BatchSigningFormat.PADES -> "signatureSubFilter=ETSI.CAdES.detached"
    BatchSigningFormat.XADES -> "mode=implicit"
}

private fun SigningAlgorithm.wireName(): String = when (this) {
    SigningAlgorithm.SHA1_WITH_RSA -> "SHA1withRSA"
    SigningAlgorithm.SHA256_WITH_RSA -> "SHA256withRSA"
    SigningAlgorithm.SHA256_WITH_ECDSA -> "SHA256withECDSA"
    SigningAlgorithm.SHA384_WITH_RSA -> "SHA384withRSA"
    SigningAlgorithm.SHA384_WITH_ECDSA -> "SHA384withECDSA"
    SigningAlgorithm.SHA512_WITH_RSA -> "SHA512withRSA"
    SigningAlgorithm.SHA512_WITH_ECDSA -> "SHA512withECDSA"
}

private fun encodeUrlBase64(value: ByteArray): ByteArray = Base64.getUrlEncoder().encode(value)

private fun buildFormBody(vararg fields: Pair<String, ByteArray>): ByteArray {
    val output = ByteArrayOutputStream()
    fields.forEachIndexed { index, (name, value) ->
        if (index > 0) output.write('&'.code)
        output.write(name.toByteArray(StandardCharsets.US_ASCII))
        output.write('='.code)
        output.write(value)
        if (output.size() > ProfileHttpRequest.MAX_REQUEST_BYTES) {
            throw IllegalArgumentException("Batch form body too large")
        }
    }
    return output.toByteArray()
}

private fun decodeUtf8(bytes: ByteArray): String? = try {
    Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes))
        .toString()
} catch (_: Exception) {
    null
}

private fun isStrictJson(bytes: ByteArray): Boolean {
    val raw = decodeUtf8(bytes) ?: return false
    return try {
        JsonReader(StringReader(raw)).use { reader ->
            reader.isLenient = false
            readStrictJsonValue(reader, 0)
            reader.peek() == JsonToken.END_DOCUMENT
        }
    } catch (_: Exception) {
        false
    }
}

private fun readStrictJsonValue(reader: JsonReader, depth: Int) {
    require(depth <= MAX_BATCH_JSON_DEPTH)
    when (reader.peek()) {
        JsonToken.BEGIN_OBJECT -> {
            val names = linkedSetOf<String>()
            reader.beginObject()
            while (reader.hasNext()) {
                require(names.add(reader.nextName()))
                readStrictJsonValue(reader, depth + 1)
            }
            reader.endObject()
        }
        JsonToken.BEGIN_ARRAY -> {
            reader.beginArray()
            while (reader.hasNext()) readStrictJsonValue(reader, depth + 1)
            reader.endArray()
        }
        JsonToken.STRING -> reader.nextString()
        JsonToken.NUMBER -> reader.nextString()
        JsonToken.BOOLEAN -> reader.nextBoolean()
        JsonToken.NULL -> reader.nextNull()
        else -> error("Unexpected JSON token")
    }
}

private fun JSONObject.keyNames(): Set<String> = buildSet {
    val names = keys()
    while (names.hasNext()) add(names.next())
}

private fun MutableList<ByteArray>.clearAndZero() {
    forEach { it.fill(0) }
    clear()
}

private const val MAX_BATCH_JSON_DEPTH = 24
private const val MAX_WIRE_RESPONSE_BYTES = 2 * 1024 * 1024
