package dev.junta.firmamobile.errordecoder

import java.lang.reflect.Modifier
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class PortalErrorBoundaryTest {
    @Test
    fun onlyKnownClaveSentencesMayEndInOnePeriod() {
        val source = ErrorSource.CLAVE_AEAT
        val sentences = mapOf(
            "Error en identificación 06" to Issue.IDENTITY_DATA,
            "Incidencia con su documento de identificación" to Issue.IDENTITY_DATA,
            "Introduzca soporte válido" to Issue.SUPPORT_NUMBER,
            "El PIN de acceso no es válido" to Issue.INVALID_PIN,
            "Se ha excedido el número máximo de intentos fallidos permitidos por día. Acceso bloqueado" to
                Issue.DAILY_LOCK,
        )
        for ((message, expected) in sentences) {
            assertSame(expected, decodePortalError(source, message))
            assertSame(expected, decodePortalError(source, "$message."))
            assertSame(Issue.UNKNOWN, decodePortalError(source, "$message.."))
        }
        for (code in listOf("06", "66", "(66)", "98")) {
            assertSame(Issue.UNKNOWN, decodePortalError(source, "$code."))
        }
    }

    @Test
    fun paddingMayFollowOneLineEndingButCannotHideASecondLineOrExceedTheWireLimit() {
        val source = ErrorSource.AF_LEGACY
        val code = "ERR-11"
        val padded = "$code\r\n ".padEnd(1_024)
        assertSame(Issue.CANCELLED, decodePortalError(source, padded))
        assertSame(Issue.UNKNOWN, decodePortalError(source, "$padded "))
        for (suffix in listOf("\r ", "\n \r\n ", "\r\n\r\n ", "\r\n\t ", "\r\n texto")) {
            assertSame(Issue.UNKNOWN, decodePortalError(source, code + suffix))
        }
    }

    @Test
    fun everyProtocolHonorsTheSameWireBoundaries() {
        val cases = mapOf(
            ErrorSource.AF_LEGACY to ("ERR-11:=fin" to Issue.CANCELLED),
            ErrorSource.AF_STORAGE to ("ERR-18:=fin" to Issue.DELIVERY_UNCERTAIN),
            ErrorSource.AF_RETRIEVE to ("ERR-07:=fin" to Issue.INVALID_DATA),
            ErrorSource.AF_TRIPHASE to ("ERR-11: detalle" to Issue.UNSUPPORTED_OPERATION),
            ErrorSource.AF_DESKTOP to ("SAF_05: detalle" to Issue.SAVE_FAILED),
            ErrorSource.AF_ANDROID to ("AA401200 - detalle" to Issue.DELIVERY_UNCERTAIN),
            ErrorSource.CLAVE_AEAT to ("Introduzca soporte válido." to Issue.SUPPORT_NUMBER),
            ErrorSource.SAML_STATUS to ("NoPassive" to Issue.INTERACTIVE_LOGIN),
            ErrorSource.FNMT_DOWNLOAD to ("El certificado no está en estado activo." to Issue.CERTIFICATE_INACTIVE),
            ErrorSource.WEBVIEW to ("-8" to Issue.TIMEOUT),
            ErrorSource.SITE_TLS to ("SSL_EXPIRED" to Issue.SITE_EXPIRED),
        )
        assertEquals(ErrorSource.entries.toSet(), cases.keys)
        val random = Random(44_017)
        for ((source, pair) in cases) {
            val (text, expected) = pair
            repeat(32) {
                val space = " ".repeat(random.nextInt(1, 10))
                val ending = if (random.nextBoolean()) "\r\n" else "\n"
                val wire = space + text + space + ending + space
                assertSame(expected, decodePortalError(source, wire))
                assertSame(Issue.UNKNOWN, decodePortalError(source, wire.padEnd(1_025)))
                assertSame(Issue.UNKNOWN, decodePortalError(source, "$text\u200e$ending$space"))
            }
        }
    }

    @Test
    fun protocolTablesExposeNoRawStringParserEvenToOtherCodeInTheAppModule() {
        val facades = listOf("AutoFirmaCodesKt", "AutoFirmaClientCodesKt", "IdentityCodesKt", "BrowserCodesKt")
        val exposed = facades
            .flatMap { Class.forName("dev.junta.firmamobile.errordecoder.$it").declaredMethods.toList() }
            .filter { !it.isSynthetic && !Modifier.isPrivate(it.modifiers) && String::class.java in it.parameterTypes }
        assertEquals(emptyList<String>(), exposed.map { it.name })
    }
}
