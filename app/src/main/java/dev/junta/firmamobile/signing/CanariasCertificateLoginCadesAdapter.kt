package dev.junta.firmamobile.signing

import java.security.Provider
import java.time.Clock
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
import java.util.Locale

/** Local detached CAdES adapter for the exact public Gobierno de Canarias certificate-login challenge. */
class CanariasCertificateLoginCadesAdapter internal constructor(
    clock: Clock = Clock.systemUTC(),
    provider: Provider = BundledBouncyCastle.provider,
) : SigningProtocolAdapter by ParameterizedCadesDetachedAdapter(
    contract = CadesDetachedContract(
        id = ID,
        profileId = PROFILE_ID,
        profileVersion = PROFILE_VERSION,
        initiatorOrigin = INITIATOR_ORIGIN,
        algorithm = SigningAlgorithm.SHA1_WITH_RSA,
        contentBytes = CHALLENGE_BYTES,
        extraProperties = EXPECTED_EXTRA_PROPERTIES,
        safeDescription = SAFE_DESCRIPTION,
        pageUrls = SIGNING_PAGE_URLS,
        revalidatePayloadOnComplete = true,
        contentValidator = ::isExactChallenge,
    ),
    clock = clock,
    provider = provider,
) {
    companion object {
        val ID = SigningProtocolId("canarias-certificate-login-cades-v1")
        const val PROFILE_ID = "canarias-sede"
        const val PROFILE_VERSION = 2
        const val INITIATOR_ORIGIN = "https://sede.gobiernodecanarias.org"
        const val PUBLIC_START_URL = "$INITIATOR_ORIGIN/sede/la_sede"
        const val SIGNING_PAGE_URL = "$INITIATOR_ORIGIN/sede/identificacion"
        const val MOBILE_SIGNING_PAGE_URL = "$INITIATOR_ORIGIN/sede/movil/identificacion"
        val SIGNING_PAGE_URLS = setOf(SIGNING_PAGE_URL, MOBILE_SIGNING_PAGE_URL)
        const val SERVER_URL = "$INITIATOR_ORIGIN/platino/servlet_afirma/SignatureService"
        const val SAFE_DESCRIPTION =
            "Acceso con certificado a la Sede electrónica del Gobierno de Canarias"
        const val EXPECTED_EXTRA_PROPERTIES =
            "format=CAdES Detached\n" +
                "serverUrl=$SERVER_URL\n" +
                "referencesDigestMethod=http://www.w3.org/2001/04/xmlenc#sha512\n" +
                "filters=nonexpired:true;signingCert:true;issuer.rfc2254:" +
                "(&(!(CN=CiberCentro*))(!(CN=GobCanCA))(!(O=Gobierno de Canarias))" +
                "(!(O=PKI))(!(O=DO_NOT_TRUST*)))"
        internal val EXPECTED_FIXED_EXTRA_PROPERTIES = linkedMapOf(
            "format" to "CAdES Detached",
            "serverUrl" to SERVER_URL,
            "referencesDigestMethod" to "http://www.w3.org/2001/04/xmlenc#sha512",
            "filters" to "nonexpired:true;signingCert:true;issuer.rfc2254:" +
                "(&(!(CN=CiberCentro*))(!(CN=GobCanCA))(!(O=Gobierno de Canarias))" +
                "(!(O=PKI))(!(O=DO_NOT_TRUST*)))",
        )
        internal const val CHALLENGE_BYTES = 29
        private val GMT_CHALLENGE = DateTimeFormatter.ofPattern("EEE, dd MMM uuuu HH:mm:ss 'GMT'", Locale.ENGLISH)
            .withResolverStyle(ResolverStyle.STRICT)

        internal fun isExactChallenge(data: ByteArray): Boolean {
            if (data.size != CHALLENGE_BYTES) return false
            return try {
                LocalDateTime.parse(data.toString(Charsets.US_ASCII), GMT_CHALLENGE)
                true
            } catch (_: DateTimeParseException) {
                false
            }
        }
    }
}
