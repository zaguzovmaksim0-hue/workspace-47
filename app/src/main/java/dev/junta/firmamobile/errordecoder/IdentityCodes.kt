package dev.junta.firmamobile.errordecoder

internal val claveDecoder = PortalDecoder(::claveIssue)
internal val samlDecoder = PortalDecoder(::samlIssue)
internal val fnmtDecoder = PortalDecoder(::fnmtIssue)

// AEAT > Ayuda > Cl@ve > Incidencias técnicas: error-identificacion-06,
// calidad-servicio-mayor-que-censada, error-006-usuario-bloqueado. The last slug is NOT a wire code.
private fun claveIssue(text: String): Issue? = when (text) {
    "06" -> Issue.IDENTITY_DATA
    "66", "(66)" -> Issue.REGISTRATION_LEVEL
    "98" -> Issue.VALIDATION_UNAVAILABLE
    // Sentence punctuation is optional, but a bare identification code must match exactly.
    else -> when (text.removeSuffix(".")) {
        "Error en identificación 06", "Incidencia con su documento de identificación" -> Issue.IDENTITY_DATA
        "Introduzca soporte válido" -> Issue.SUPPORT_NUMBER
        "Se ha excedido el número máximo de intentos fallidos permitidos por día. Acceso bloqueado" -> Issue.DAILY_LOCK
        "El PIN de acceso no es válido" -> Issue.INVALID_PIN
        else -> null
    }
}

// OASIS SAML Core 2.0 §3.2.2.2. Input is the extracted StatusCode Value or its exact local identifier.
// Do not inspect assertions, StatusMessage or arbitrary XML. Success is not evidence of an error.
private const val SAML_STATUS_PREFIX = "urn:oasis:names:tc:SAML:2.0:status:"

private val saml = mapOf(
    "Requester" to Issue.BAD_REQUEST,
    "Responder" to Issue.SERVICE_ERROR,
    "VersionMismatch" to Issue.SERVICE_VERSION,
    "AuthnFailed" to Issue.LOGIN_FAILED,
    "InvalidAttrNameOrValue" to Issue.BAD_REQUEST,
    "InvalidNameIDPolicy" to Issue.LOGIN_DATA_FORMAT,
    "NoAuthnContext" to Issue.LOGIN_METHOD,
    "NoAvailableIDP" to Issue.PROVIDER_UNAVAILABLE,
    "NoPassive" to Issue.INTERACTIVE_LOGIN,
    "NoSupportedIDP" to Issue.LOGIN_METHOD,
    "PartialLogout" to Issue.PARTIAL_LOGOUT,
    "ProxyCountExceeded" to Issue.LOGIN_ROUTING,
    "RequestDenied" to Issue.REQUEST_DENIED,
    "RequestUnsupported" to Issue.UNSUPPORTED_OPERATION,
    "RequestVersionDeprecated" to Issue.SERVICE_VERSION,
    "RequestVersionTooHigh" to Issue.SERVICE_VERSION,
    "RequestVersionTooLow" to Issue.SERVICE_VERSION,
    "ResourceNotRecognized" to Issue.BAD_REQUEST,
    "TooManyResponses" to Issue.RESPONSE_LIMIT,
    "UnknownAttrProfile" to Issue.LOGIN_DATA_FORMAT,
    "UnknownPrincipal" to Issue.LOGIN_FAILED,
    "UnsupportedBinding" to Issue.LOGIN_ROUTING,
)

private fun samlIssue(text: String): Issue? = saml[text.removePrefix(SAML_STATUS_PREFIX)]

// www.sede.fnmt.gob.es/preguntas-frecuentes/errores-mas-comunes/errores-en-la-descarga
// Article numbers are not diagnostic codes. Inactive for download does not imply revoked.
private const val INACTIVE = "El certificado no está en estado activo"

private fun fnmtIssue(text: String): Issue? = when (text.removePrefix("Error: ").removeSuffix(".")) {
    "No se ha encontrado la clave privada" -> Issue.PRIVATE_KEY_NOT_FOUND
    "El código de solicitud y el NIF no están asociados" -> Issue.REQUEST_MISMATCH
    INACTIVE, "$INACTIVE. Por tanto, no es posible realizar la descarga del mismo" -> Issue.CERTIFICATE_INACTIVE
    else -> null
}
