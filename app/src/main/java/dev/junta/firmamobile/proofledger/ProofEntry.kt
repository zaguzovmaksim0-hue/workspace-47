package dev.junta.firmamobile.proofledger

import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/** Local observations, NOT a promise that an authority received or approved a submission. */
internal enum class ProofKind(val wire: String) {
    SUBMISSION("presentación"),
    RECEIPT("justificante"),
}

/**
 * v1 is a closed canonical JSON subset: sorted ASCII member names, no whitespace, lower-case hex,
 * safe unsigned decimal integers with no leading zeros and two literal UTF-8 action names.
 * No paths, identity fields, free-form strings, escaping, Unicode normalization or ambient timezone.
 * The link hashes the inner object only, prefixed with the UTF-8 entry domain and a zero byte.
 */
internal class ProofEntry(
    val kind: ProofKind,
    val observedAtMillis: Long,
    content: ProofContent,
    previous: ProofCheckpoint,
) {
    val byteCount = content.byteCount
    val fileHash = content.hash
    val sequence = previous.count + 1
    val prevHash = previous.headHash

    init {
        require(sequence <= ProofLedger.MAX_ENTRIES)
        require(observedAtMillis in 0..LAST_MILLIS)
    }

    val hash = proofHash("entry\u0000" + payload())

    private fun payload(): String =
        """{"action":"${kind.wire}","bytes":$byteCount,"fileHash":"$fileHash","prevHash":"$prevHash",""" +
            """"sequence":$sequence,"timeMs":$observedAtMillis,"v":1}"""

    fun canonicalLine(): String = """{"entry":${payload()},"hash":"$hash"}"""

    /** Re-open and hash a local file separately; chain verification alone does not check original bytes. */
    @Throws(IOException::class)
    fun matchesFile(file: InputStream): Boolean {
        val actual = file.use(ProofContent::read)
        return byteCount == actual.byteCount && fileHash == actual.hash
    }

    companion object {
        const val LAST_MILLIS = 253_402_300_799_999L // End of year 9999 UTC.
    }
}

private const val DOMAIN = "dev.junta.firmamobile.proofledger/v1/"

internal fun proofHash(value: String): String =
    MessageDigest.getInstance("SHA-256").digest((DOMAIN + value).toByteArray(Charsets.UTF_8)).toHexString()
