package dev.junta.firmamobile.afirma.servlet

import java.util.Locale

/** AutoFirma extra parameter. Only omission selects the default; malformed
 * or unknown values must not silently expand the signing scope. */
internal enum class NativeCounterSignTarget(val wireName: String) {
    LEAFS("leafs"),
    TREE("tree"),
    SIGNERS("signers");

    companion object {
        const val PROPERTY = "target"

        fun supported(value: String?): NativeCounterSignTarget? =
            parse(value)?.takeUnless { it == SIGNERS }

        fun parse(value: String?): NativeCounterSignTarget? =
            if (value == null) LEAFS else entries.singleOrNull { it.wireName == value.lowercase(Locale.ROOT) }
    }
}
