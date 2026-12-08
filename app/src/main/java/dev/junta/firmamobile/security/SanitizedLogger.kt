package dev.junta.firmamobile.security

import dev.junta.firmamobile.afirma.AfirmaRequest
import dev.junta.firmamobile.network.ProfileHttpFailure
import dev.junta.firmamobile.network.TunnelRouteEvent
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import java.net.URI
import java.security.MessageDigest
import java.time.Clock
import java.util.ArrayDeque
import java.util.Locale

enum class DiagnosticEventCode {
    EXTERNAL_NAVIGATION,
    PLAY_STORE_FALLBACK_INTERCEPTED,
    NAVIGATION_BLOCKED,
    WEB_MESSAGE_REJECTED,
    POPUP_CLEANUP_FAILED,
    WEB_MESSAGE_FEATURE_UNAVAILABLE,
    DOCUMENT_START_SCRIPT_UNAVAILABLE,
    SSL_ERROR_CANCELLED,
    SAFE_BROWSING_BLOCKED,
    NETWORK_ERROR,
    BLANK_DOCUMENT,
    AFIRMA_REQUEST_OBSERVED,
    MINIAPPLET_OBSERVED,
    MINIAPPLET_BRIDGE,
    PROTOCOL_CORRELATION_REJECTED,
    TUNNEL_ROUTE,
    NAVIGATION_ALLOWED,
    NETWORK_REQUEST,
    PAGE_STARTED,
    PAGE_FINISHED,
    PORTAL_CALLBACK,
}

fun interface SanitizedLogSink {
    fun emit(record: String)

    fun clear() = Unit
}

class SanitizedLogger(
    private val clock: Clock = Clock.systemUTC(),
    private val capacity: Int = DEFAULT_CAPACITY,
    private val sink: SanitizedLogSink = SanitizedLogSink {},
) {
    init {
        require(capacity in 1..MAX_CAPACITY)
    }

    private val records = ArrayDeque<String>(capacity)

    @Synchronized
    fun recordAfirmaRequest(request: AfirmaRequest) {
        val fields = mutableListOf(
            "timestamp=${clock.instant()}",
            "event=${DiagnosticEventCode.AFIRMA_REQUEST_OBSERVED.name}",
            "origin=${DiagnosticFields.host(request.origin.host)}",
            "operation=${request.operation.wireName}",
            "algorithm=${DiagnosticFields.token("algorithm", request.singleValue("algorithm"))}",
            "format=${DiagnosticFields.token("format", request.singleValue("format"))}",
        )
        // Only enumerate protocol-owned names; never echo caller-supplied keys.
        for (name in SIZE_FIELDS) {
            request.parameters[name].orEmpty().take(MAX_VALUES_PER_FIELD).forEachIndexed { index, parameter ->
                fields += "parameter.$name.$index.length=${parameter.decodedValue.length}"
                if (name == "dat") {
                    val digest = DiagnosticFingerprint.sha256Prefix(parameter.decodedValue)
                    fields += "parameter.$name.$index.sha256_8=$digest"
                }
            }
        }
        append(fields.joinToString(separator = " "))
    }

    @Synchronized
    fun recordBrowserEvent(code: DiagnosticEventCode, host: String? = null) {
        val record = buildString {
            append("timestamp=")
            append(clock.instant())
            append(" event=")
            append(code.name)
            if (host != null) {
                append(" host=")
                append(DiagnosticFields.host(host))
            }
        }
        append(record)
    }

    @Synchronized
    fun recordMiniAppletObservation(
        call: String,
        originHost: String,
        algorithm: String?,
        format: String?,
        argumentLengths: List<Int>,
        branch: String,
        correlation: String,
    ) {
        val fields = mutableListOf(
            "timestamp=${clock.instant()}",
            "event=${DiagnosticEventCode.MINIAPPLET_OBSERVED.name}",
            "origin=${DiagnosticFields.host(originHost)}",
            "call=${DiagnosticFields.token("call", call)}",
            "branch=${DiagnosticFields.token("branch", branch)}",
            "correlation=${DiagnosticFields.token("correlation", correlation)}",
            "algorithm=${DiagnosticFields.token("algorithm", algorithm)}",
            "format=${DiagnosticFields.token("format", format)}",
        )
        argumentLengths.take(MAX_OBSERVED_ARGUMENTS).forEachIndexed { index, length ->
            val safeLength = length.takeIf { it in 0..MAX_OBSERVED_ARGUMENT_LENGTH }
                ?: INVALID_LENGTH
            fields += "argument.$index.length=$safeLength"
        }
        append(fields.joinToString(separator = " "))
    }

    @Synchronized
    fun recordMiniAppletBridge(
        stage: String,
        originHost: String,
        algorithm: String? = null,
        format: String? = null,
        errorCode: String? = null,
    ) {
        val fields = mutableListOf(
            "timestamp=${clock.instant()}",
            "event=${DiagnosticEventCode.MINIAPPLET_BRIDGE.name}",
            "origin=${DiagnosticFields.host(originHost)}",
            "stage=${DiagnosticFields.token("stage", stage)}",
            "algorithm=${DiagnosticFields.token("algorithm", algorithm)}",
            "format=${DiagnosticFields.token("format", format)}",
        )
        if (errorCode != null) fields += "error=${DiagnosticFields.token("error", errorCode)}"
        append(fields.joinToString(separator = " "))
    }

    @Synchronized
    fun recordNavigationEvent(
        code: DiagnosticEventCode,
        rawUrl: String,
        reason: String? = null,
        isMainFrame: Boolean,
        method: String,
    ) {
        require(
            code == DiagnosticEventCode.NAVIGATION_ALLOWED ||
                code == DiagnosticEventCode.NAVIGATION_BLOCKED ||
                code == DiagnosticEventCode.PLAY_STORE_FALLBACK_INTERCEPTED ||
                code == DiagnosticEventCode.NETWORK_REQUEST ||
                code == DiagnosticEventCode.PAGE_STARTED ||
                code == DiagnosticEventCode.PAGE_FINISHED,
        )
        val parsed = rawUrl.takeIf { it.length <= DiagnosticFingerprint.MAX_INPUT_CHARS }?.let {
            runCatching { URI(it) }.getOrNull()
        }
        val host = DiagnosticFields.host(parsed?.host.orEmpty())
        val rawPath = DiagnosticFields.diagnosticPath(host, parsed?.rawPath)
        val fields = mutableListOf(
            "timestamp=${clock.instant()}",
            "event=${code.name}",
            "scheme=${DiagnosticFields.token("scheme", parsed?.scheme?.lowercase(Locale.ROOT))}",
            "host=$host",
            "method=${DiagnosticFields.method(method)}",
            "main_frame=$isMainFrame",
            "path_length=${rawPath?.length ?: 0}",
            "path_sha256_8=${rawPath?.let(DiagnosticFingerprint::sha256Prefix) ?: "omitted"}",
        )
        if (reason != null) fields += "reason=${DiagnosticFields.token("reason", reason)}"
        append(fields.joinToString(separator = " "))
    }

    @Synchronized
    fun recordPortalCallback(stage: String, host: String) {
        append(
            listOf(
                "timestamp=${clock.instant()}",
                "event=${DiagnosticEventCode.PORTAL_CALLBACK.name}",
                "stage=${DiagnosticFields.token("stage", stage)}",
                "host=${DiagnosticFields.host(host)}",
            ).joinToString(separator = " "),
        )
    }

    @Synchronized
    internal fun recordTunnelRouteEvent(event: TunnelRouteEvent) {
        append(
            listOf(
                "event=${DiagnosticEventCode.TUNNEL_ROUTE.name}",
                "route=${event.route.name}",
                "stage=${event.stage.name}",
                "phase=${event.phase?.name ?: NOT_AVAILABLE}",
                "result=${event.resultCode?.name ?: NOT_AVAILABLE}",
                "duration_bucket=${event.durationBucket.name}",
            ).joinToString(separator = " "),
        )
    }

    @Synchronized
    fun snapshot(): List<String> = records.toList()

    @Synchronized
    fun exportText(): String = records.joinToString(separator = "\n")

    @Synchronized
    fun clear() {
        records.clear()
        runCatching { sink.clear() }
    }

    private fun append(record: String) {
        while (records.size >= capacity) records.removeFirst()
        records.addLast(record)
        runCatching { sink.emit(record) }
    }

    private companion object {
        const val DEFAULT_CAPACITY = 200
        const val MAX_CAPACITY = 1000
        const val NOT_AVAILABLE = "NOT_AVAILABLE"
        const val INVALID_LENGTH = -1
        const val MAX_OBSERVED_ARGUMENTS = 32
        const val MAX_OBSERVED_ARGUMENT_LENGTH = 1_048_576
        const val MAX_VALUES_PER_FIELD = 2
        val SIZE_FIELDS = listOf("algorithm", "dat", "format", "properties", "ver")
    }
}

/** Only product-controlled vocabulary can leave the logger; syntax is not evidence that a string is public. */
internal object DiagnosticFields {
    const val INVALID = "invalid"
    private const val OTHER_HOST = "external"
    private const val MAX_TOKEN_CHARS = 64
    private const val MAX_HOST_CHARS = 253
    private val hostShape = Regex("[a-z0-9](?:[a-z0-9.-]{0,251}[a-z0-9])?")
    private val lugoHttp = Regex("LUGO_PROTOCOL_(?:PRE|POST)SIGN_HTTP_[1-5][0-9]{2}")
    // Static product metadata, not browsing history or the current user's trusted-host preferences.
    private val catalogHosts by lazy {
        runCatching {
            buildSet<String> {
                for (profile in BuiltInSiteProfiles.catalog.profiles) {
                    add(profile.startUrl.host)
                    val origins = profile.initiatorOrigins + profile.redirectOrigins +
                        profile.trustedBrowseOrigins + profile.clientAuthPolicy?.requestOrigins.orEmpty()
                    origins.mapTo(this) { it.host }
                }
            }
        }.getOrDefault(emptySet())
    }
    private val shimStages = words("""
        SCRIPT_INSTALLED MINIAPPLET_DOMCONTENTLOADED_REWRAP MINIAPPLET_LOAD_REWRAP AUTOSCRIPT_REWRAP
        SIGN_INTERCEPT_ENTRY SIGN_INTERCEPT_ACCEPTED SIGN_MESSAGE_POSTED BADAJOZ_LATE_REWRAP_STARTED
        BADAJOZ_SIGN_HOOK_READY BADAJOZ_CERT_BUTTON_CLICK BADAJOZ_PULSAR_SIGN_ENTRY BADAJOZ_FIRMAR_ENTRY
        BADAJOZ_GET_BASE64_ENTRY BADAJOZ_ECHO_ENTRY BADAJOZ_FORCE_WS_ENTRY DIAGNOSTIC_NON_MAIN_FRAME
    """).map { "SHIM_$it" }
    private val stages = words("""
        ACCEPTED REJECTED PREPARE_READY PREPARE_REJECTED OWNERSHIP_REJECTED
        RESULT_RECEIVED RESULT_IGNORED CALLBACK_STARTED CALLBACK_RETURNED CALLBACK_THROWN
        LUGO_BATCH_RECEIVED LUGO_BATCH_ACCEPTED LUGO_BATCH_REJECTED
        vea-auth-return-rescode vea-auth-return-shape vea-auth-success vea-auth-error
        client-auth-target-authorized client-auth-target-dropped-profile client-auth-pre-tls-timeout-retry
        client-auth-fallback-no-pending client-auth-fallback-epoch client-auth-fallback-profile
        client-auth-fallback-host client-auth-fallback-port client-auth-fallback-expired-lt15s
        client-auth-fallback-expired-15-30s client-auth-fallback-expired-30-60s client-auth-fallback-expired-gt60s
        client-auth-decline-source client-auth-decline-origin client-auth-decline-path client-auth-decline-ephemeral
        client-auth-decline-query-unexpected client-auth-decline-query-missing client-auth-decline-query-invalid
        client-auth-decline-query-keys client-auth-decline-fixed
        client-cert-received client-cert-proceeded client-cert-rejected-terminal client-cert-rejected-no-identity
        client-cert-rejected-epoch-ttl client-cert-rejected-host-port client-cert-rejected-algorithm
        client-cert-rejected-key-type client-cert-rejected-validity client-cert-rejected-key-usage
        client-cert-rejected-eku client-cert-rejected-issuer client-cert-rejected-exception
        LUGO_PROTOCOL_PRESIGN_PARSE LUGO_PROTOCOL_POSTSIGN_STATE
        LUGO_PROTOCOL_POSTSIGN_QUERY LUGO_PROTOCOL_POSTSIGN_RESULT
    """) + shimStages + listOf("PRESIGN", "POSTSIGN").flatMap { phase ->
        ProfileHttpFailure.entries.map { "LUGO_PROTOCOL_${phase}_${it.name}" }
    }
    private val values = mapOf(
        "call" to words("LOAD SIGN"),
        "branch" to words("AFIRMA INTENT WEBSOCKET DIRECT_NETWORK NONE"),
        "correlation" to words("REQUEST_ID ACTIVE_CALL_WINDOW NONE"),
        "stage" to stages,
        "algorithm" to words("""
            SHA1_WITH_RSA SHA256_WITH_RSA SHA384_WITH_RSA SHA512_WITH_RSA SHA1withRSA SHA256withRSA
            SHA384withRSA SHA512withRSA SHA256withECDSA SHA384withECDSA SHA512withECDSA
        """),
        "format" to words("CAdES PAdES XAdES CADES PADES XADES FacturaE FACTURAE"),
        "error" to words("""
            INVALID_REQUEST REQUEST_TOO_LARGE REQUEST_EXPIRED PROFILE_NOT_ACTIVE ORIGIN_NOT_ALLOWED
            NAVIGATION_CHANGED PAYLOAD_CHANGED CERTIFICATE_LOCKED UNSUPPORTED_PROTOCOL UNOBSERVED_CONTRACT
            SESSION_EXPIRED SIGNING_SERVICE_UNAVAILABLE NETWORK_RESULT_UNCERTAIN LOCAL_SIGNATURE_FAILED
            PROTOCOL_FAILED RESULT_DELIVERY_FAILED USER_CANCELLED UNSUPPORTED_CERTIFICATE_KEY
        """),
        "reason" to words("""
            INVALID_URL UNTRUSTED_AFIRMA_ORIGIN UNSUPPORTED_AFIRMA_FRAME UNTRUSTED_EXTERNAL_NAVIGATION
            INVALID_AFIRMA_URI PLAY_STORE_FALLBACK UNSUPPORTED_SCHEME UNSUPPORTED_EXTERNAL_INTENT
            CROSS_PROFILE_NAVIGATION INSECURE_HTTP
        """),
        "scheme" to words("http https afirma intent market about data blob file content ws wss"),
        "method" to words("GET HEAD POST PUT DELETE OPTIONS PATCH TRACE CONNECT UNKNOWN"),
    )

    fun host(raw: String): String {
        if (raw.length !in 1..MAX_HOST_CHARS) return INVALID
        val host = raw.lowercase(Locale.ROOT)
        return when {
            !hostShape.matches(host) -> INVALID
            host == INVALID || host == OTHER_HOST -> host
            host in catalogHosts -> host
            else -> OTHER_HOST
        }
    }

    // Only fingerprint routes printed in the bundled public profile catalog.
    // An arbitrary path, even on a known host, can contain a citizen ID or session token.
    fun diagnosticPath(safeHost: String, rawPath: String?): String? = rawPath?.takeIf {
        (safeHost to it) in catalogRoutes
    }

    // Only this exact host, length and fingerprint tuple is eligible for persistence.
    fun isPublishedRoute(host: String?, length: Int, fingerprint: String): Boolean =
        host != null && Triple(host, length, fingerprint) in publishedRouteStamps

    private val publishedRouteStamps by lazy {
        catalogRoutes.mapTo(hashSetOf()) { (host, path) ->
            Triple(host, path.length, DiagnosticFingerprint.sha256Prefix(path))
        }
    }

    private val catalogRoutes by lazy {
        runCatching {
            buildSet {
                for (profile in BuiltInSiteProfiles.catalog.profiles) {
                    add(profile.startUrl.host to profile.startUrl.rawPath)
                    profile.endpoints.values.mapTo(this) { it.url.host to it.url.rawPath }
                    val auth = profile.clientAuthPolicy ?: continue
                    auth.sourceUrls.mapTo(this) { it.host to it.rawPath }
                    auth.requestOrigins.mapTo(this) { it.host to auth.requestPath }
                }
            }
        }.getOrDefault(emptySet())
    }

    fun method(raw: String): String =
        token("method", raw.takeIf { it.length <= MAX_TOKEN_CHARS }?.uppercase(Locale.ROOT))

    fun token(key: String, raw: String?): String = when {
        raw == null -> INVALID
        key == "stage" && raw.startsWith("vea-auth-return-shape-") -> "vea-auth-return-shape"
        key == "stage" && raw.startsWith("client-auth-decline-query-keys-extra") -> "client-auth-decline-query-keys"
        key == "stage" && raw.startsWith("client-auth-decline-fixed-") -> "client-auth-decline-fixed"
        raw.length > MAX_TOKEN_CHARS -> INVALID
        raw in values[key].orEmpty() -> raw
        key == "stage" && lugoHttp.matches(raw) -> raw
        else -> INVALID
    }

    private fun words(text: String): Set<String> = text.trim().split(Regex("\\s+")).toSet()
}

private object DiagnosticFingerprint {
    const val MAX_INPUT_CHARS = 1_048_576
    private const val SHA256_PREFIX_BYTES = 4
    private const val HEX = "0123456789abcdef"
    private const val NIBBLE_BITS = 4
    private const val NIBBLE_MASK = 0x0f

    fun sha256Prefix(value: String): String {
        if (value.length > MAX_INPUT_CHARS) return "omitted"
        val bytes = value.encodeToByteArray()
        val digest = try {
            MessageDigest.getInstance("SHA-256").digest(bytes)
        } finally {
            bytes.fill(0)
        }
        return try {
            buildString(SHA256_PREFIX_BYTES * 2) {
                repeat(SHA256_PREFIX_BYTES) { index ->
                    append(HEX[(digest[index].toInt() ushr NIBBLE_BITS) and NIBBLE_MASK])
                    append(HEX[digest[index].toInt() and NIBBLE_MASK])
                }
            }
        } finally {
            digest.fill(0)
        }
    }
}
