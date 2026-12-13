package dev.junta.firmamobile.docfiling

import dev.junta.firmamobile.spainid.SpainIdCheck
import dev.junta.firmamobile.spainid.SpainIdKind
import java.io.IOException
import java.time.LocalDate
import java.util.Locale

/** The caller already knows the document format. Neither a filename nor a label establishes it. */
internal enum class ArchiveFormat {
    PDF, XML, XSIG, CSIG, P7S, P7M, JPG, JPEG, PNG, TXT, CSV, ZIP,
}

/** Default paths do not require a tax identifier at all. A checksum does not prove ownership. */
internal class FilingNif private constructor(internal val segment: String) {
    override fun toString() = "FilingNif([redacted])"

    companion object {
        val masked = FilingNif("NIF-oculto")

        /** Only after the user opts into a visible identifier for this archive. */
        fun visible(kind: SpainIdKind, raw: String): FilingNif {
            require(kind == SpainIdKind.DNI || kind == SpainIdKind.NIE || kind == SpainIdKind.ENTITY_NIF)
            val check = kind.check(raw)
            require(check is SpainIdCheck.ChecksumMatch)
            return FilingNif(check.normalized)
        }
    }
}

internal enum class EntryCreation { CREATED, OCCUPIED, REFUSED }

/**
 * Local naming policy, not an authorization boundary. Use a distinct non-sensitive profile alias,
 * a short authority label and a document type, not a raw filename, user name or extracted text.
 * The caller owns profile isolation. Masking applies to [nif], not to the caller's free-text labels.
 */
internal class DocumentFiling(
    profile: String,
    date: LocalDate,
    authority: String,
    document: String,
    format: ArchiveFormat,
    nif: FilingNif = FilingNif.masked,
) {
    init {
        require(date.year in 1..LAST_YEAR)
    }

    private val agency = archiveFolder(authority)
    private val year = date.toString().substringBefore('-')
    private val directory = archiveFolder(profile, truncate = false) + "/$year/$agency"
    private val stem = listOf(date.toString(), agency, nif.segment, archiveTitle(document)).joinToString("_")
    private val extension = format.name.lowercase(Locale.ROOT)

    /** Display only. A preview is not a reservation. */
    fun preview() = Destination(this, 1)

    /**
     * Give a trusted writer one candidate at a time. It must atomically create a NEW entry under
     * its own archive root, never traverse links, never replace a source or existing entry, and
     * report OCCUPIED only for a collision before writing. Refuse unsupported storage providers.
     * Null means no confirmed placement; never retry an ambiguous write or log its exception.
     */
    fun createNew(write: (Destination) -> EntryCreation): Destination? = allocate(1, write)

    internal fun allocate(start: Int, write: (Destination) -> EntryCreation): Destination? {
        require(start > 0)
        for (version in start..MAX_VERSION) {
            val path = Destination(this, version)
            when (attempt(path, write)) {
                EntryCreation.CREATED -> return path
                EntryCreation.REFUSED -> break
                EntryCreation.OCCUPIED -> Unit
            }
        }
        return null
    }

    private fun attempt(path: Destination, write: (Destination) -> EntryCreation) = try {
        write(path)
    } catch (_: IOException) {
        EntryCreation.REFUSED
    } catch (_: SecurityException) {
        EntryCreation.REFUSED
    }

    override fun toString() = "DocumentFiling([redacted])"

    class Destination internal constructor(plan: DocumentFiling, val version: Int) {
        init {
            require(version in 1..MAX_VERSION)
        }

        val directory = plan.directory
        val fileName = plan.stem + (if (version == 1) "" else "_v$version") + "." + plan.extension
        val relativePath = "$directory/$fileName"

        override fun toString() = "Destination([redacted])"
    }

    private companion object {
        const val LAST_YEAR = 9999
        const val MAX_VERSION = 999
    }
}
