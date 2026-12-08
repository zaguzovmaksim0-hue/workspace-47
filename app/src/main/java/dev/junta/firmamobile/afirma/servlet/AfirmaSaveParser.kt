package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.afirma.servlet.AfirmaServletInvocationParser.SESSION_ID
import dev.junta.firmamobile.afirma.servlet.AfirmaServletInvocationParser.checkedEndpoint
import dev.junta.firmamobile.afirma.servlet.AfirmaServletInvocationParser.cipherFields
import dev.junta.firmamobile.afirma.servlet.AfirmaServletInvocationParser.cipherParameters
import dev.junta.firmamobile.afirma.servlet.AfirmaServletInvocationParser.invalid
import dev.junta.firmamobile.afirma.servlet.AfirmaServletInvocationParser.payloadBase64
import dev.junta.firmamobile.afirma.servlet.AfirmaServletInvocationParser.validateCipher
import java.util.Locale

/** Inline key-free save syntax, sharing the servlet parser's validation primitives. */
internal object AfirmaSaveParser {
    private const val MAX_SAVE_APP_NAME = 256
    private const val LEGACY_KEY_LENGTH = 8
    private const val PRINTABLE_ASCII_MIN = 0x20
    private const val PRINTABLE_ASCII_MAX = 0x7e

    fun parse(source: String, values: Map<String, String>): AfirmaServletParseResult {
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
        if (key != null && (key.length != LEGACY_KEY_LENGTH ||
                key.any { it.code !in PRINTABLE_ASCII_MIN..PRINTABLE_ASCII_MAX })) {
            invalid("invalid_legacy_key")
        }
        cipher?.let {
            val fields = cipherFields(it)
            validateCipher(fields, key)
            cipherParameters(fields).close()
        }
    }
}
