package dev.junta.firmamobile.certificate.dnie

/**
 * PKCS#15 CDF record subset from the DNIe 3.0 command manual p. 82 and CTT's CertificateObject.
 * Only role labels and file paths are compared. IDs, names, issuers and serials are skipped in place.
 */
internal object DnieDirectory {
    private const val SEQUENCE = 0x30
    private const val UTF8 = 0x0c
    private const val OCTETS = 0x04
    private const val BITS = 0x03
    private const val INTEGER = 0x02
    private const val X509 = 0xa1
    private const val ISSUER = 0xa0

    @Suppress("MagicNumber") // Exact PKCS#15 paths from the published certificate directory.
    private enum class Route(val label: String, val path: ByteArray) {
        AUTH("CertAutenticacion", byteArrayOf(0x60, 0x61, 0x70, 1)),
        SIGN("CertFirmaDigital", byteArrayOf(0x60, 0x61, 0x70, 2)),
        ISSUING_CA("CertCAIntermediaDGP", byteArrayOf(0x60, 0x61, 0x70, 3)),
    }

    fun verify(input: ByteArray) {
        expectDnie(input.size <= DnieFile.DIRECTORY.limit)
        val cdf = DnieTlv(input)
        val seen = mutableSetOf<Route>()
        while (cdf.nextIs(SEQUENCE)) {
            val entry = cdf.nested(SEQUENCE)
            val route = role(entry.nested(SEQUENCE))
            expectDnie(seen.add(route))
            val common = entry.nested(SEQUENCE)
            expectDnie(common.skip(OCTETS) > 0 && common.left == 0)
            val explicit = entry.nested(X509)
            checkPath(explicit.nested(SEQUENCE), route)
            expectDnie(explicit.left == 0 && entry.left == 0)
        }
        expectDnie(Route.AUTH in seen && Route.SIGN in seen)
        expectDnie(input.isBlankTail(cdf.offset))
    }

    private fun role(fields: DnieTlv): Route {
        val route = fields.take(UTF8).wiping { text ->
            Route.entries.singleOrNull { it.label.toByteArray(Charsets.US_ASCII).contentEquals(text) }
                ?: throw DnieFailure()
        }
        if (fields.nextIs(BITS)) fields.skip(BITS)
        if (fields.nextIs(OCTETS)) fields.skip(OCTETS)
        expectDnie(fields.left == 0)
        return route
    }

    private fun checkPath(fields: DnieTlv, route: Route) {
        val path = fields.nested(SEQUENCE)
        expectDnie(path.only(OCTETS).contentEquals(route.path))
        if (fields.nextIs(SEQUENCE)) fields.skip(SEQUENCE)
        if (fields.nextIs(ISSUER)) fields.skip(ISSUER)
        if (fields.nextIs(INTEGER)) fields.skip(INTEGER)
        expectDnie(fields.left == 0)
    }
}

private const val ERASED = 0xff

/** Fixed-size files can have a single uniform empty suffix, never additional objects. */
internal fun ByteArray.isBlankTail(start: Int): Boolean = start == size ||
    (this[start].unsigned() in setOf(0, ERASED) && (start until size).all { this[it] == this[start] })
