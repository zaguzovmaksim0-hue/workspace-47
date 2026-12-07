package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.PdfPreviewSource
import java.io.ByteArrayOutputStream
import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Locale

/** Pure syntax normalization, never origin authorization or network access.
 * Reference: clienteafirma 0d7f3cf01fb65d2be5b245622d2c8f490f36e718,
 * autoscript/UrlParameters and CAdESParameters. Default mode is EXPLICIT.
 */
internal object AfirmaServletInvocationParser {
    private const val HTTPS_PORT = 443
    fun parse(rawUri: String, pageUrl: String): AfirmaServletParseResult = safely {
            if (rawUri.length > MAX_URI || rawUri.any(Char::isISOControl)) invalid("invalid_uri_size_or_control")
            val page = URI(pageUrl)
            if (!AfirmaEndpointPolicy.accepts(URI(page.scheme,
                    page.userInfo, page.host, page.port, page.path, page.query, null)) ||
                page.rawUserInfo != null) {
                invalid("invalid_source_page")
            }
            val source = URI("https", null, page.host.lowercase(Locale.ROOT),
                if (page.port == HTTPS_PORT) -1 else page.port, null, null, null).toASCIIString()
            parseUri(rawUri, source, null)
    }

    /** External delivery syntax has no page URL and grants no execution authority. */
    fun parseExternal(rawUri: String): AfirmaServletParseResult = safely {
        if (rawUri.length > MAX_EXTERNAL_URI || rawUri.any(Char::isISOControl)) invalid("invalid_uri_size_or_control")
        parseUri(rawUri, null, ExternalAfirmaContext.from(rawUri))
    }

    private fun parseUri(rawUri: String, source: String?, external: ExternalAfirmaContext?): AfirmaServletParseResult {
            val uri = URI(rawUri)
            if (!hasProtocolAuthority(uri) || !hasProtocolPath(uri)) invalid("invalid_protocol_uri")
            val host = uri.host?.lowercase(Locale.ROOT)
            if (host == "save") return parseSaveUri(rawUri, uri, source)
            val op = when (host) {
                "signandsave" -> unsupported("signandsave_not_implemented")
                "sign" -> AfirmaServletOperation.SIGN
                "cosign" -> AfirmaServletOperation.COSIGN
                "countersign" -> AfirmaServletOperation.COUNTERSIGN
                "batch" -> AfirmaServletOperation.BATCH
                "selectcert" -> AfirmaServletOperation.SELECT_CERTIFICATE
                "websocket" -> unsupported("desktop_websocket_not_implemented")
                else -> unsupported("operation_not_implemented")
            }
            val values = parameters(uri.rawQuery ?: invalid("missing_parameters"))
            return build(op, source, values, allowIndirect = true, external = external)
    }

    private fun parseSaveUri(rawUri: String, uri: URI, source: String?): AfirmaServletParseResult {
        if (source == null) unsupported("external_save_not_implemented")
        if (rawUri.length > AfirmaSaveInvocation.MAX_URI_CHARS) invalid("save_uri_size")
        return parseSave(source, parameters(uri.rawQuery ?: invalid("missing_parameters"), save = true))
    }

    private fun parseSave(source: String, values: Map<String, String>): AfirmaServletParseResult {
        if (values.keys.any { it !in AfirmaSaveInvocation.PARAMETERS }) invalid("save_parameter_not_implemented")
        if (values["op"]?.equals("save", true) == false) invalid("conflicting_operation")
        val protocol = AfirmaSaveProtocol.parse(values["ver"], values["v"]) ?: invalid("save_protocol_version")
        val id = values["id"]
        val storage = values["stservlet"]?.let(::checkedEndpoint)
        if ((id == null) != (storage == null) || id != null && !SESSION_ID.matches(id)) invalid("invalid_save_reply")
        validateSaveMetadata(values, storage != null)
        val details = AfirmaSaveDetails.create(source, storage, values)
        val encoded = values["dat"] ?: invalid("missing_save_data")
        // Save accepts LF and CRLF, never a bare carriage return.
        if (encoded.indices.any { encoded[it] == '\r' && encoded.getOrNull(it + 1) != '\n' })
            invalid("invalid_base64")
        val data = payloadBase64(encoded, AfirmaSaveInvocation.MAX_BYTES)
        return try {
            AfirmaServletParseResult.Save(AfirmaSaveInvocation(details, id, storage, data, protocol))
        } finally { data.fill(0) }
    }

    /** AutoScript includes symmetric relay metadata even for unencrypted inline dat.
     * Validate it but do not retain it or create a signing operation. */
    private fun validateSaveMetadata(values: Map<String, String>, hasReply: Boolean) {
        if (values["mcv"].isNullOrBlank().not()) invalid("minimum_client_not_supported")
        if (values["jvc"]?.matches(Regex("[0-9]{1,10}")) == false) invalid("invalid_client_version")
        if (values["appname"]?.let { it.length > MAX_SAVE_APP_NAME || it.any(Char::isISOControl) } == true)
            invalid("invalid_app_name")
        if (values["aw"]?.equals("false", true) == false) invalid("active_wait_not_supported")
        if (values["dlgload"]?.lowercase(Locale.ROOT)?.let { it !in setOf("true", "false") } == true)
            invalid("invalid_boolean_metadata")
        validateSaveRelayCipher(values, hasReply)
    }

    private fun validateSaveRelayCipher(values: Map<String, String>, hasReply: Boolean) {
        val key = values["key"]
        val cipher = values["cipher"]
        if (!hasReply && (key != null || cipher != null)) invalid("cipher_without_reply")
        if (key != null && (key.length != 8 || key.any { it.code !in 0x20..0x7e }))
            invalid("invalid_legacy_key")
        cipher?.let {
            val fields = cipherFields(it)
            validateCipher(fields, key)
            cipherParameters(fields).close()
        }
    }

    private fun hasProtocolAuthority(uri: URI): Boolean =
        uri.scheme.equals("afirma", true) && !uri.isOpaque && uri.rawUserInfo == null && uri.port == -1

    private fun hasProtocolPath(uri: URI): Boolean =
        uri.rawFragment == null && uri.rawPath in setOf("", "/")

    /** XML values have already been form-decoded exactly once. Do not run them
     * through a synthetic URI and accidentally interpret '%' or '+' twice. */
    internal fun parseRetrieved(
        operation: AfirmaServletOperation,
        sourceOrigin: String?,
        values: Map<String, String>,
        external: ExternalAfirmaContext? = null,
    ): AfirmaServletParseResult = safely {
        if (values.size > 64 || values.keys.any { !NAME.matches(it) } ||
            values.entries.sumOf { it.key.length.toLong() + it.value.length } > MAX_URI
        ) invalid("invalid_retrieved_parameters")
        if (values.any { (name, value) -> hasParameterControl(name, value) })
            invalid("invalid_retrieved_parameters")
        build(operation, sourceOrigin, values, allowIndirect = false, external = external)
    }

    private class InvocationBuildState(
        val op: AfirmaServletOperation,
        val source: String?,
        val values: Map<String, String>,
        val allowIndirect: Boolean,
        val external: ExternalAfirmaContext?,
    ) {
        val key = values["key"]
        val pdfCoSign = op == AfirmaServletOperation.COSIGN
        var payload: ByteArray? = null
        var advancedCipher: AfirmaAesParameters? = null
        var certificateConstraint: NativeCertificateConstraint? = null
        var precalculatedHash: NativePrecalculatedHash? = null
        var cadesPolicy: NativeCadesPolicy? = null
        var cadesModeFromPolicy = false
        var counterSignTarget: NativeCounterSignTarget? = null
        lateinit var endpoint: URI
        var properties: Map<String, String> = emptyMap()
        var algorithm: SigningAlgorithm? = null
        var wireAlgorithm: NativeWireSignatureAlgorithm? = null
        var detached = true
        var padesOptions: NativePadesOptions? = null
        var xadesOptions: NativeXadesOptions? = null
        var remoteOptions: NativeRemoteOptions? = null
    }

    private fun build(op: AfirmaServletOperation, source: String?, values: Map<String, String>,
        allowIndirect: Boolean, external: ExternalAfirmaContext? = null): AfirmaServletParseResult =
        InvocationBuildState(op, source, values, allowIndirect, external).buildInvocation()

    private fun InvocationBuildState.buildInvocation(): AfirmaServletParseResult = try {
        validateMetadata()
        readCipher()
        deferredInvocation() ?: run {
            readStorage()
            readProperties()
            when (op) {
                AfirmaServletOperation.BATCH -> readBatch()
                AfirmaServletOperation.SELECT_CERTIFICATE -> readSelection()
                else -> readSignature()
            }
            val metadata = AfirmaServletMetadata(op, source, endpoint, sessionId(), key, algorithm, detached,
                padesOptions, xadesOptions, remoteOptions, precalculatedHash, cadesPolicy,
                external, wireAlgorithm, counterSignTarget)
            AfirmaServletParseResult.Accepted(AfirmaServletInvocation(metadata, checkNotNull(payload),
                advancedCipher, certificateConstraint))
        }
    } finally { payload?.fill(0); advancedCipher?.close(); certificateConstraint?.close() }

    private fun InvocationBuildState.validateMetadata() {
        if (values.keys.any { it !in KNOWN_PARAMETERS }) unsupported("unknown_parameter")
        if (values.keys.any { it in setOf("ksb64", "keystore", "defaultkeystore") }) {
            unsupported("indirect_data_or_cipher_or_keystore_variant")
        }
        values["op"]?.let {
            val expected = when (op) {
                AfirmaServletOperation.SELECT_CERTIFICATE -> "selectcert"
                else -> op.name.lowercase(Locale.ROOT)
            }
            if (!it.equals(expected, true)) invalid("conflicting_operation")
        }
        // cop belongs to sign-and-save, which is not this route. Retain
        // only the previously accepted redundant sign marker.
        values["cop"]?.let {
            if (!it.equals("sign", true) || op != AfirmaServletOperation.SIGN) unsupported("cosign_or_countersign")
        }

        validateVersionAndFlags()
        if (op != AfirmaServletOperation.BATCH && values.keys.any {
            it in setOf("batchpresignerurl", "batchpostsignerurl", "jsonbatch",
                "localBatchProcess", "needcert", "needData")
        }) invalid("batch_parameters_on_single_operation")
        if (op == AfirmaServletOperation.SELECT_CERTIFICATE && values.containsKey("serverurl"))
            invalid("service_on_certificate_selection")
    }

    private fun InvocationBuildState.validateVersionAndFlags() {
        for (name in listOf("ver", "v")) values[name]?.let {
            if (it !in SUPPORTED_VERSIONS) unsupported("protocol_version")
        }
        if (values["ver"] != null && values["v"] != null && values["ver"] != values["v"])
            invalid("conflicting_protocol_versions")
        validateMinimumVersion()
        if (!values["minkeysize"].isNullOrBlank()) unsupported("minimum_client_or_key_constraint")

        validateFlags()
    }

    private fun InvocationBuildState.validateMinimumVersion() {
        // Upstream mcv is the minimum *client* version, not the protocol version.
        // No desktop client version is claimed by this implementation.
        if (!values["mcv"].isNullOrBlank()) unsupported("minimum_client_or_key_constraint")
        values["minimumProtocolVersion"]?.let {
            if (it !in SUPPORTED_VERSIONS) unsupported("protocol_version")
        }
    }

    private fun InvocationBuildState.validateFlags() {
        // Request-local hints only: there is no cached certificate authorization to reuse or reset.
        for (name in listOf("sticky", "resetsticky", "aw", "dlgload", "needData")) values[name]?.let {
            if (it.lowercase(Locale.ROOT) !in BOOLEAN_VALUES) invalid("invalid_boolean_metadata")
        }
        values["stickycert"]?.let {
            if (!it.equals("false", true)) unsupported("sticky_certificate_constraint")
        }
    }

    private fun InvocationBuildState.readCipher() {
        if (key != null && (key.length != 8 || key.any { it.code !in 0x20..0x7e })) invalid("invalid_legacy_key")
        values["cipher"]?.let { config ->
            val fields = cipherFields(config)
            validateCipher(fields, key)
            advancedCipher = cipherParameters(fields)
        }
    }

    private fun validateCipher(fields: Map<String, String>, key: String?) {
        if (fields.keys.any { it !in setOf("algo", "key", "iv", "legDes", "legacydes") })
            unsupported("cipher_parameter")
        if (!fields["algo"].equals("AES", true)) unsupported("cipher_algorithm")
        if (fields["legDes"] != null && fields["legacydes"] != null && fields["legDes"] != fields["legacydes"]) {
            invalid("conflicting_legacy_keys")
        }
        (fields["legDes"] ?: fields["legacydes"])?.let { legacy ->
            if (legacy.length != 8 || legacy.any { it.code !in 0x20..0x7e } || key != null && key != legacy)
                invalid("conflicting_legacy_keys")
        }
    }

    private fun cipherFields(config: String): Map<String, String> {
        val bytes = strictBase64(config, MAX_CIPHER_CONFIG_BYTES)
        return try { AfirmaCipherJson.parse(decodeUtf8(bytes)) } finally { bytes.fill(0) }
    }

    private fun cipherParameters(fields: Map<String, String>): AfirmaAesParameters {
        val aesKey = strictBase64(fields["key"] ?: invalid("missing_cipher_key"), MAX_AES_KEY_BYTES)
        return try {
            val iv = strictBase64(fields["iv"] ?: invalid("missing_cipher_iv"), AES_IV_BYTES)
            try { AfirmaAesParameters(aesKey, iv) } finally { iv.fill(0) }
        } finally { aesKey.fill(0) }
    }

    private fun InvocationBuildState.deferredInvocation(): AfirmaServletParseResult? {
        if (values.containsKey("fileid")) {
            if (!allowIndirect) unsupported("recursive_retrieval")
            if (external != null && values.keys.any { it !in EXTERNAL_RETRIEVAL_FIELDS })
                invalid("unexpected_external_retrieval_parameter")
            if (values.keys.any { it in setOf("dat", "format", "algorithm", "properties", "cop") })
                invalid("mixed_inline_and_indirect")
            val fileId = values.getValue("fileid")
            if (!SESSION_ID.matches(fileId)) invalid("invalid_file_id")
            val retrieval = checkedEndpoint(values["rtservlet"] ?: invalid("missing_retrieval_url"))
            val expectedStorage = values["stservlet"]?.let(::checkedEndpoint)
            val responseId = values["rid"] ?: values["id"]
            if (responseId != null && !SESSION_ID.matches(responseId)) invalid("invalid_response_id")
            if (values["rid"] != null && values["id"] != null && values["rid"] != values["id"])
                invalid("conflicting_response_id")
            return AfirmaServletParseResult.Deferred(AfirmaDeferredInvocation(
                op, AfirmaDeferredOrigin(source, external?.withRetrieval(retrieval)),
                retrieval, fileId, AfirmaDeferredResult(responseId, expectedStorage),
                AfirmaDeferredCipher(key, advancedCipher),
            ))
        }
        return null
    }

    private fun InvocationBuildState.readStorage() {
        if (values.keys.any { it in setOf("rid", "rtservlet") }) unsupported("incomplete_indirect_envelope")
        sessionId()
        endpoint = URI(values["stservlet"] ?: invalid("missing_storage_url"))
        if (!AfirmaEndpointPolicy.accepts(endpoint)) invalid("invalid_storage_url")
        endpoint.rawQuery?.let { query ->
            val names = query.split('&').map { decodeComponent(it.substringBefore('=')).lowercase(Locale.ROOT) }
            if (names.any { it in setOf("op", "v", "id", "dat") }) invalid("ambiguous_storage_parameters")
        }
    }

    private fun InvocationBuildState.sessionId(): String {
        val sessionId = values["id"] ?: invalid("missing_session_id")
        if (!SESSION_ID.matches(sessionId)) invalid("invalid_session_id")
        return sessionId
    }

    private fun InvocationBuildState.readProperties() {
        val suppliedProperties = values["properties"]?.takeIf(String::isNotEmpty)?.let(::properties).orEmpty()
        rejectExternalConsentSuppression(suppliedProperties)
        readCertificateConstraint(suppliedProperties)
        // These are client certificate-selection parameters, not document
        // signature properties. Headless never suppresses native consent.
        properties = suppliedProperties.filterKeys {
            it !in setOf("filter", "filters", "headless") && !it.startsWith("filters.")
        }
    }

    private fun InvocationBuildState.rejectExternalConsentSuppression(properties: Map<String, String>) {
        if (external == null) return
        val suppressesConsent = properties.any { (name, value) ->
            name.lowercase(Locale.ROOT).replace("-", "").replace("_", "") in CONSENT_SUPPRESSION_FLAGS &&
                !value.equals("false", true)
        }
        if (suppressesConsent) unsupported("external_consent_suppression_not_allowed")
    }

    private fun InvocationBuildState.readCertificateConstraint(suppliedProperties: Map<String, String>) {
        val filterKeys = suppliedProperties.keys.filter { it == "filters" || it == "filter" }
        val numbered = suppliedProperties.keys.filter { it.startsWith("filters.") }
        if (filterKeys.size > 1 || filterKeys.isNotEmpty() && numbered.isNotEmpty())
            invalid("ambiguous_certificate_filter")
        if ("mandatoryCertSelection" in suppliedProperties || !validNumberedFilters(numbered)) {
            unsupported("certificate_filter_not_implemented")
        }
        suppliedProperties["headless"]?.let {
            if (!it.equals("true", true) && !it.equals("false", true)) invalid("invalid_headless_flag")
        }
        if (numbered.isNotEmpty()) {
            certificateConstraint = NativeCertificateConstraint.parseGroups(numbered.map(suppliedProperties::getValue))
                ?: unsupported("certificate_filter_not_implemented")
        } else filterKeys.singleOrNull()?.let { name ->
            certificateConstraint = NativeCertificateConstraint.parse(suppliedProperties.getValue(name))
                ?: unsupported("certificate_filter_not_implemented")
        }
    }

    private fun validNumberedFilters(names: List<String>): Boolean =
        names.toSet() == (1..names.size).map { "filters.$it" }.toSet()

    private fun InvocationBuildState.flag(name: String): Boolean = values[name]?.let {
        val normalized = it.lowercase(Locale.ROOT)
        if (normalized !in BOOLEAN_VALUES) invalid("invalid_batch_boolean")
        normalized == "true"
    } ?: false

    private fun InvocationBuildState.readBatch() {
        val bytes = payloadBase64(values["dat"] ?: invalid("missing_batch"), NativeAfirmaLimits.BATCH_DESCRIPTOR_BYTES)
        payload = bytes
        val batch = NativeBatchDescriptor.parse(bytes, flag("jsonbatch")) ?: invalid("invalid_batch_descriptor")
        batch.items.forEach { rejectExternalConsentSuppression(it.extraProperties) }
        algorithm = batch.algorithm
        wireAlgorithm = batch.wireAlgorithm
        values["algorithm"]?.let {
            if (NativeWireSignatureAlgorithm.parse(it) != wireAlgorithm) invalid("conflicting_batch_algorithm")
        }
        if (properties.isNotEmpty() || values.containsKey("serverurl"))
            unsupported("batch_properties_must_be_in_descriptor")
        val local = flag("localBatchProcess")
        if (local && values.keys.any { it in setOf("batchpresignerurl", "batchpostsignerurl") })
            invalid("conflicting_local_batch_services")
        if (local && batch.items.any(::requestsLocalVisiblePlacement))
            unsupported("local_batch_visible_placement_not_approved")
        if (local && batch.stopOnError) validateLocalCountersignBatch(batch)
        remoteOptions = batchServices(batch, local)
        detached = true
    }

    private fun validateLocalCountersignBatch(batch: NativeBatchDescriptor) {
        val invalidCounter = batch.items.filter { it.operation == "countersign" }.any {
            NativeBatchConsentReview.counterSignScope(it, batch.algorithm, true)?.targetCount == null
        }
        if (invalidCounter) invalid("invalid_local_countersign")
    }

    private fun InvocationBuildState.batchServices(batch: NativeBatchDescriptor, local: Boolean): NativeRemoteOptions {
        return NativeRemoteOptions("batch",
            if (local) null else checkedEndpoint(values["batchpresignerurl"] ?: invalid("missing_batch_pre")),
            if (local) null else checkedEndpoint(values["batchpostsignerurl"] ?: invalid("missing_batch_post")),
            emptyMap(), batch, flag("needcert"), local)
    }

    private fun InvocationBuildState.readSignature() {
        val requestedFormat = values["format"] ?: invalid("missing_format")
        if (requestedFormat.isBlank()) invalid("missing_format")
        val serviceValues = listOfNotNull(values["serverurl"],
            properties["serverUrl"], properties["serverurl"]).distinct()
        if (serviceValues.size > 1) invalid("conflicting_triphase_service")
        val remote = NativeRemoteOptions.isTriphaseFormat(requestedFormat) || serviceValues.isNotEmpty()
        val format = resolveFormat(requestedFormat)
        val pdf = NativePadesOptions.acceptsFormat(format)
        val xades = NativeXadesOptions.acceptsFormat(format)
        validateLocalFormat(format, remote, pdf, xades)
        readCounterSignTarget(remote)
        algorithm = signingAlgorithm()
        if (remote) {
            val service = checkedEndpoint(serviceValues.singleOrNull() ?: invalid("missing_triphase_service"))
            remoteOptions = NativeRemoteOptions(NativeRemoteOptions.wireFormat(format)
                    ?: unsupported("remote_signature_format"),
                service, service, properties.filterKeys { it !in setOf("serverUrl", "serverurl") })
            detached = true
        } else if (xades) {
            if (requestedFormat.equals("AUTO", true) &&
                !AutoFirmaXmlEncoding.supportsLocalSigning(checkNotNull(payload))
            ) unsupported("local_xml_encoding_not_implemented")
            xadesOptions = NativeXadesOptions.parse(format, properties)
                ?: unsupported("xades_constraint_not_implemented")
            detached = true
        } else if (pdf) {
            padesOptions = NativePadesOptions.parseWithPolicy(properties)
                ?: unsupported("pdf_signature_property_not_implemented")
            // Both request modes contain the PDF and an embedded CMS.
            // This must never produce a raw CAdES response to a PDF request.
            detached = true
        } else {
            readCadesOptions()
        }
        readSignatureData(pdf, remote, format)
    }

    private fun InvocationBuildState.resolveFormat(requested: String): String {
        if (!requested.equals("AUTO", true)) return requested
        val bytes = decodeSignatureData()
        payload = bytes
        val concrete = try {
            // External retrieved XML candidates must not silently become binary CAdES.
            AutoFirmaFormatResolver.resolve(bytes, rejectMalformedXml = external != null && !allowIndirect)
        } catch (error: AutoFirmaFormatResolver.Rejected) {
            when (error.failure) {
                AutoFirmaFormatResolver.Failure.EMPTY -> invalid("empty_auto_payload")
                AutoFirmaFormatResolver.Failure.FACTURAE -> unsupported("facturae_not_implemented")
                AutoFirmaFormatResolver.Failure.UNSAFE_XML -> unsupported("unsafe_auto_xml")
            }
        }
        // An attached CMS can contain a PDF header within its own prefix.
        // On co-sign or counter-sign, recognize an existing CMS container before treating it as a PDF.
        val possibleCms = concrete == AutoFirmaFormatResolver.Format.PADES
        val existingSignature = pdfCoSign || op == AfirmaServletOperation.COUNTERSIGN
        val format = if (existingSignature && possibleCms && NativeCadesHistory.isDetached(bytes) != null
        ) AutoFirmaFormatResolver.Format.CADES else concrete
        return format.label
    }

    private fun InvocationBuildState.readCounterSignTarget(remote: Boolean) {
        if (op != AfirmaServletOperation.COUNTERSIGN) return
        val target = NativeCounterSignTarget.parse(properties[NativeCounterSignTarget.PROPERTY])
            ?: unsupported("countersign_target_not_supported")
        if (target == NativeCounterSignTarget.SIGNERS)
            unsupported(if (remote) "countersign_target_not_supported"
                else "local_countersign_named_targets_not_implemented")
        if (remote) {
            properties = properties + (NativeCounterSignTarget.PROPERTY to target.wireName)
        } else {
            counterSignTarget = target
            properties = properties - NativeCounterSignTarget.PROPERTY
        }
    }

    private fun InvocationBuildState.validateLocalFormat(
        format: String,
        remote: Boolean,
        pdf: Boolean,
        xades: Boolean,
    ) {
        if (!remote && pdfCoSign && !pdf && !format.equals("CAdES", true))
            unsupported("local_cosign_format_not_implemented")
        if (!remote && op == AfirmaServletOperation.COUNTERSIGN && !format.equals("CAdES", true))
            unsupported("local_countersign_format_not_implemented")
        if (!remote && !pdf && !xades && !format.equals("cades", true)) unsupported("signature_format")
    }

    private fun InvocationBuildState.signingAlgorithm(): SigningAlgorithm {
        val name = values["algorithm"]?.takeIf(String::isNotEmpty) ?: invalid("missing_algorithm")
        val request = runCatching { NativeWireSignatureAlgorithm.parse(name) }
            .getOrElse { unsupported("signature_algorithm") }
        wireAlgorithm = request
        return request.nominal
    }

    private fun InvocationBuildState.readCadesOptions() {
        val options = cadesOptions(properties, op == AfirmaServletOperation.SIGN, checkNotNull(algorithm))
        cadesPolicy = options.policy
        cadesModeFromPolicy = options.modeFromPolicy
        precalculatedHash = options.hash
        detached = options.detached
    }

    internal class CadesOptions(
        val policy: NativeCadesPolicy?,
        val modeFromPolicy: Boolean,
        val hash: NativePrecalculatedHash?,
        val detached: Boolean,
    ) {
        fun detachedForSize(size: Int): Boolean =
            if (modeFromPolicy) size >= NativeSignaturePolicyExpansion.CADES_IMPLICIT_LIMIT_BYTES else detached
    }

    internal fun cadesOptions(
        properties: Map<String, String>,
        signing: Boolean,
        algorithm: SigningAlgorithm,
    ): CadesOptions {
        val allowed = setOf("mode", NativePrecalculatedHash.PROPERTY, NativeSignaturePolicyExpansion.PROPERTY) +
            NativeCadesPolicy.PROPERTY_NAMES
        if (properties.keys.any { it !in allowed }) unsupported("signature_property_not_implemented")
        val policyProperties = NativeSignaturePolicyExpansion.policyProperties(properties,
            NativeSignaturePolicyExpansion.Format.CADES) ?: unsupported("signature_policy_not_supported")
        val policy = try { NativeCadesPolicy.parse(policyProperties) }
            catch (_: Exception) { unsupported("cades_policy_parameters_not_supported") }
        val hash = properties[NativePrecalculatedHash.PROPERTY]?.let { digest ->
            if (!signing) unsupported("precalculated_hash_operation")
            val parsed = NativePrecalculatedHash.parse(digest) ?: unsupported("precalculated_hash_algorithm")
            if (!parsed.acceptsAlgorithm(algorithm)) unsupported("precalculated_hash_algorithm_mismatch")
            parsed
        }
        val detached = when (properties["mode"]?.lowercase(Locale.ROOT) ?: "explicit") {
            "explicit" -> true
            "implicit" -> false
            else -> unsupported("signature_mode")
        }
        return CadesOptions(policy, NativeSignaturePolicyExpansion.leavesCadesModeToPolicy(properties),
            hash, detached)
    }

    private fun InvocationBuildState.readSignatureData(pdf: Boolean, remote: Boolean, format: String) {
        val bytes = payload ?: decodeSignatureData()
        payload = bytes
        // Like AutoFirma, an expPolicy CAdES request without mode is implicit below 1 MiB.
        if (cadesModeFromPolicy) detached = bytes.size >= NativeSignaturePolicyExpansion.CADES_IMPLICIT_LIMIT_BYTES
        precalculatedHash?.let { hash ->
            if (!hash.accepts(bytes, algorithm)) invalid("precalculated_hash_length")
            // The official CAdES precomputed-hash form always omits
            // content, including when mode=implicit was supplied.
            detached = true
        }
        preserveCosignMode(bytes, remote, format)
        if (pdf && !remote) {
            requirePdf(bytes)
            padesOptions?.visiblePlacement?.let {
                if (NativePadesVisibleWidget.validate(bytes, it) == null) invalid("pdf_visible_placement")
            }
        }
    }

    private fun InvocationBuildState.decodeSignatureData(): ByteArray {
        val encoded = values["dat"] ?: unsupported("interactive_file_selection_required")
        if (encoded.startsWith("http:", true) || encoded.startsWith("https:", true)) unsupported("remote_data")
        return payloadBase64(encoded, NativeAfirmaLimits.DOCUMENT_BYTES)
    }

    private fun InvocationBuildState.preserveCosignMode(bytes: ByteArray, remote: Boolean, format: String) {
        val existingSignature = pdfCoSign || counterSignTarget != null
        if (!remote && existingSignature && format.equals("CAdES", true)) {
            val preservedMode = NativeCadesHistory.isDetached(bytes) ?: invalid("cades_signature_expected")
            if (properties.containsKey("mode") && detached != preservedMode)
                unsupported(if (counterSignTarget != null) "countersign_packaging_change_not_implemented"
                    else "cosign_packaging_change_not_implemented")
            detached = preservedMode
            if (pdfCoSign) {
                val history = NativeCadesHistory.inspect(bytes, NativeCadesEngine.MAX_INPUT_BYTES)
                    ?: invalid("invalid_local_cosign")
                history.close()
            }
            counterSignTarget?.let { target ->
                if (NativeCadesCounterSignEngine().preflight(bytes, checkNotNull(algorithm),
                        NativeCounterSignOptions(target, detached, cadesPolicy)) == null)
                    invalid("invalid_local_countersign")
            }
        }
    }

    private fun requirePdf(bytes: ByteArray) {
        if (!PdfPreviewSource.hasPdfHeaderInPrefix(bytes)) {
            invalid("pdf_data_expected")
        }
    }

    private fun InvocationBuildState.readSelection() {
        if (values.keys.any { it in setOf("dat", "format", "algorithm", "cop") })
            invalid("unexpected_signing_parameters")
        if (properties.isNotEmpty()) unsupported("certificate_filter_not_implemented")
        algorithm = null
        detached = true
        payload = ByteArray(0)
    }

    private fun safely(action: () -> AfirmaServletParseResult): AfirmaServletParseResult = try {
        action()
    } catch (error: UnsupportedInput) {
        AfirmaServletParseResult.Unsupported(error.code)
    } catch (error: InvalidInput) {
        AfirmaServletParseResult.Invalid(error.code)
    } catch (_: Exception) {
        AfirmaServletParseResult.Invalid("malformed_input")
    }

    private fun checkedEndpoint(raw: String): URI {
        val endpoint = URI(raw)
        if (!AfirmaEndpointPolicy.accepts(endpoint)) invalid("invalid_intermediate_url")
        endpoint.rawQuery?.let { query ->
            val names = query.split('&').map { decodeComponent(it.substringBefore('=')).lowercase(Locale.ROOT) }
            if (names.any { it in setOf("op", "v", "id", "dat") }) invalid("ambiguous_intermediate_parameters")
        }
        return endpoint
    }

    private fun parameters(query: String, save: Boolean = false): Map<String, String> {
        val values = linkedMapOf<String, String>()
        var position = 0
        while (position <= query.length) {
            if (values.size >= 64) invalid("too_many_parameters")
            val end = query.indexOf('&', position).let { if (it < 0) query.length else it }
            if (position == end) invalid("empty_parameter")
            val separator = query.indexOf('=', position).takeIf { it in position until end } ?: end
            val key = decodeComponent(query.substring(position, separator))
            if (!NAME.matches(key)) invalid("invalid_parameter_name")
            val value = if (separator == end) "" else
                decodeComponent(query.substring(separator + 1, end), key, save && key == "filename")
            if (values.put(key, value) != null) invalid("duplicate_parameter")
            position = end + 1
        }
        return values
    }

    internal fun properties(encoded: String): Map<String, String> {
        val bytes = payloadBase64(encoded, NativeJavaProperties.MAX_TEXT_CHARS)
        return try {
            NativeJavaProperties.decode(decodeUtf8(bytes))
        } catch (error: NativeJavaProperties.Invalid) {
            when (error.failure) {
                NativeJavaProperties.Failure.DUPLICATE -> invalid("duplicate_property")
                NativeJavaProperties.Failure.SIZE -> invalid("property_limits")
                NativeJavaProperties.Failure.SYNTAX -> invalid("property_syntax")
                NativeJavaProperties.Failure.CHARACTERS -> invalid("property_characters")
            }
        } finally { bytes.fill(0) }
    }

    internal fun hasParameterControl(name: String, value: String): Boolean =
        value.any { it.isISOControl() && !(name in PAYLOAD_FIELDS && it in "\r\n") }

    private fun decodeComponent(value: String, name: String = "", allowControls: Boolean = false): String {
        if (value.none { it == '%' || it.code !in 0x20..0x7e }) return value
        val content = percentDecodedBytes(value)
        return try {
            val decoded = decodeUtf8(content)
            if (!allowControls && hasParameterControl(name, decoded)) invalid("parameter_control")
            decoded
        } finally { content.fill(0) }
    }

    private fun percentDecodedBytes(value: String): ByteArray {
        val bytes = ByteArrayOutputStream(value.length)
        var index = 0
        while (index < value.length) {
            if (value[index] == '%') {
                bytes.write(percentByte(value, index))
                index += PERCENT_ESCAPE_CHARS
            } else {
                val end = nextPercent(value, index)
                bytes.write(value.substring(index, end).toByteArray(Charsets.UTF_8)); index = end
            }
        }
        return bytes.toByteArray()
    }

    private fun nextPercent(value: String, index: Int): Int {
        val next = value.indexOf('%', index)
        return if (next < 0) value.length else next
    }

    private fun percentByte(value: String, index: Int): Int {
        if (index + 2 >= value.length) invalid("malformed_percent")
        val first = value[index + 1].digitToIntOrNull(HEX_RADIX) ?: invalid("malformed_percent")
        val second = value[index + 2].digitToIntOrNull(HEX_RADIX) ?: invalid("malformed_percent")
        return first * HEX_RADIX + second
    }

    internal fun strictBase64(value: String, maxBytes: Int): ByteArray = try {
        BoundedBase64.decode(value, maxBytes)
    } catch (_: Exception) {
        invalid("invalid_base64")
    }

    internal fun payloadBase64(value: String, maxBytes: Int): ByteArray = try {
        BoundedBase64.decodeFolded(value, maxBytes)
    } catch (_: Exception) {
        invalid("invalid_base64")
    }

    private fun decodeUtf8(bytes: ByteArray): String = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes)).toString()

    private class InvalidInput(val code: String) : RuntimeException()
    private class UnsupportedInput(val code: String) : RuntimeException()
    private fun invalid(code: String): Nothing = throw InvalidInput(code)
    private fun unsupported(code: String): Nothing = throw UnsupportedInput(code)
    private const val MAX_SAVE_APP_NAME = 256
    private const val MAX_CIPHER_CONFIG_BYTES = 4096
    private const val MAX_AES_KEY_BYTES = 32
    private const val AES_IV_BYTES = 16
    private const val HEX_RADIX = 16
    private const val PERCENT_ESCAPE_CHARS = 3
    private const val MAX_URI = NativeAfirmaLimits.URI_CHARS
    private const val MAX_EXTERNAL_URI = 1_048_576
    private val BOOLEAN_VALUES = setOf("true", "false")
    private val SUPPORTED_VERSIONS = setOf("1", "2", "3", "4")
    private val PAYLOAD_FIELDS = setOf("dat", "properties")
    private val NAME = Regex("[A-Za-z][A-Za-z0-9_-]{0,63}")
    internal val SESSION_ID = Regex("[A-Za-z0-9_-]{1,128}")
    private val CONSENT_SUPPRESSION_FLAGS = setOf("headless", "silent", "autosign", "sticky", "stickycert",
        "resetsticky", "skipconsent", "suppressconsent")
    private val EXTERNAL_RETRIEVAL_FIELDS = setOf("fileid", "rtservlet", "stservlet", "id", "rid",
        "key", "cipher", "op", "v", "ver", "jvc", "appname", "aw", "dlgload", "mcv", "minimumProtocolVersion")
    private val KNOWN_PARAMETERS = setOf("id", "key", "dat", "properties", "algorithm", "format", "stservlet",
        "fileid", "rid", "cipher", "rtservlet", "serverurl", "op", "cop", "jvc", "ver", "v", "appname", "dlgload", "aw",
        "batchpresignerurl", "batchpostsignerurl", "jsonbatch", "localBatchProcess", "needcert",
        "sticky", "resetsticky", "stickycert", "keystore", "defaultkeystore", "ksb64", "mcv",
        "minimumProtocolVersion", "minkeysize", "needData")
}
