package dev.junta.firmamobile.errordecoder

import dev.junta.firmamobile.errordecoder.ErrorSource.CLAVE_AEAT
import dev.junta.firmamobile.errordecoder.ErrorSource.FNMT_DOWNLOAD
import dev.junta.firmamobile.errordecoder.ErrorSource.SAML_STATUS
import org.junit.Assert.assertSame
import org.junit.Test

class IdentityIssueTest {
    @Test
    fun claveDistinguishesDocumentLevelPinAndUnavailableService() {
        listOf(
            "Se ha excedido el número máximo de intentos fallidos permitidos por día. Acceso bloqueado" to
                Issue.DAILY_LOCK,
            "06" to Issue.IDENTITY_DATA,
            "Error en identificación 06" to Issue.IDENTITY_DATA,
            "Introduzca soporte válido" to Issue.SUPPORT_NUMBER,
            "66" to Issue.REGISTRATION_LEVEL,
            "(66)" to Issue.REGISTRATION_LEVEL,
            "98" to Issue.VALIDATION_UNAVAILABLE,
            "El PIN de acceso no es válido." to Issue.INVALID_PIN,
        ).forEach { (message, expected) ->
            assertSame(expected, decodePortalError(CLAVE_AEAT, message))
            assertSame(Issue.UNKNOWN, decodePortalError(FNMT_DOWNLOAD, message))
            assertSame(Issue.UNKNOWN, decodePortalError(SAML_STATUS, message))
        }
        for (text in listOf("006", "6", "66A", "98!", "Usuario 06", "DNI 98", "El PIN de acceso no es válido: 01")) {
            assertSame(Issue.UNKNOWN, decodePortalError(CLAVE_AEAT, text))
        }
    }

    @Test
    fun fnmtUsesKnownDownloadMessagesNotFaqNumbersOrInferredRevocation() {
        for ((text, expected) in listOf(
            "No se ha encontrado la clave privada" to Issue.PRIVATE_KEY_NOT_FOUND,
            "El código de solicitud y el NIF no están asociados" to Issue.REQUEST_MISMATCH,
            "El certificado no está en estado activo" to Issue.CERTIFICATE_INACTIVE,
        )) {
            assertSame(expected, decodePortalError(FNMT_DOWNLOAD, text))
            assertSame(expected, decodePortalError(FNMT_DOWNLOAD, "Error: $text."))
            assertSame(Issue.UNKNOWN, decodePortalError(CLAVE_AEAT, text))
        }
        val fullMessage = "El certificado no está en estado activo. " +
            "Por tanto, no es posible realizar la descarga del mismo."
        assertSame(Issue.CERTIFICATE_INACTIVE, decodePortalError(FNMT_DOWNLOAD, fullMessage))
        assertSame(NextStep.ORIGINAL_DEVICE, Issue.PRIVATE_KEY_NOT_FOUND.nextStep)
        assertSame(Issue.UNKNOWN, decodePortalError(FNMT_DOWNLOAD, "1634"))
        assertSame(Issue.UNKNOWN, decodePortalError(FNMT_DOWNLOAD, "certificado"))
    }

    @Test
    fun samlStatusValuesAreExactNeverInferredFromXmlOrAnErrorDescription() {
        val prefix = "urn:oasis:names:tc:SAML:2.0:status:"
        mapOf(
            "Requester" to Issue.BAD_REQUEST,
            "Responder" to Issue.SERVICE_ERROR,
            "VersionMismatch" to Issue.SERVICE_VERSION,
            "AuthnFailed" to Issue.LOGIN_FAILED,
            "NoAuthnContext" to Issue.LOGIN_METHOD,
            "NoAvailableIDP" to Issue.PROVIDER_UNAVAILABLE,
            "NoSupportedIDP" to Issue.LOGIN_METHOD,
            "NoPassive" to Issue.INTERACTIVE_LOGIN,
            "RequestDenied" to Issue.REQUEST_DENIED,
            "PartialLogout" to Issue.PARTIAL_LOGOUT,
            "InvalidNameIDPolicy" to Issue.LOGIN_DATA_FORMAT,
            "ProxyCountExceeded" to Issue.LOGIN_ROUTING,
            "ResourceNotRecognized" to Issue.BAD_REQUEST,
            "TooManyResponses" to Issue.RESPONSE_LIMIT,
            "UnknownAttrProfile" to Issue.LOGIN_DATA_FORMAT,
            "UnsupportedBinding" to Issue.LOGIN_ROUTING,
        ).forEach { (status, expected) ->
            assertSame(expected, decodePortalError(SAML_STATUS, prefix + status))
            assertSame(expected, decodePortalError(SAML_STATUS, status))
        }
        listOf(
            "Success", "authnfailed", "AuthnFailedXYZ", "urn:other:AuthnFailed", prefix + "Success",
            "<StatusCode Value='" + prefix + "AuthnFailed'/>", prefix + prefix + "AuthnFailed",
        ).forEach { assertSame(Issue.UNKNOWN, decodePortalError(SAML_STATUS, it)) }
    }
}
