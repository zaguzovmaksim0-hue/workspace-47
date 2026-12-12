package dev.junta.firmamobile.pdfacheck

import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.io.RandomAccessBuffer
import com.tom_roush.pdfbox.io.ScratchFile
import com.tom_roush.pdfbox.pdfparser.PDFParser
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import java.io.IOException
import java.util.Collections
import java.util.EnumSet
import javax.xml.parsers.ParserConfigurationException

internal enum class PdfAProfile { A1B, A2B }

internal enum class PdfAIssue {
    ENCRYPTED, XMP_IDENTIFICATION, FILTERED_XMP, FORBIDDEN_ACTION, UNEMBEDDED_FONT, A1_TRANSPARENCY, OUTPUT_PROFILE,
}

internal enum class PdfAGap {
    OTHER_PROFILE, UNREADABLE_PDF, UNREADABLE_XMP, LIMIT, BLENDING_SPACE, CONTENT, UNSUPPORTED_FILTER,
    DEVICE_COLOR,
}

internal enum class PdfAVerdict { NO_ISSUES_DETECTED, CANNOT_ASSESS, ISSUES_FOUND }

internal data class PdfAReport(
    val profile: PdfAProfile?,
    val issues: Set<PdfAIssue>,
    val gaps: Set<PdfAGap>,
) {
    val verdict: PdfAVerdict
        get() = when {
            issues.isNotEmpty() -> PdfAVerdict.ISSUES_FOUND
            profile == null || gaps.isNotEmpty() -> PdfAVerdict.CANNOT_ASSESS
            else -> PdfAVerdict.NO_ISSUES_DETECTED
        }
}

/**
 * Read-only checks for common registration blockers, not an ISO certificate or a portal acceptance check.
 * Call on a worker with a stable buffer. No output file, text, action payload or exception message is retained.
 * A finding wins over inconclusive checks; callers must still show any gaps in coverage.
 *
 * Scope: catalog XMP identification, encryption, selected actions, transparency indicators, basic output
 * profile structure and font embedding for page text and invoked forms. No glyph-level, visual, full ICC,
 * accessibility, signature, or exhaustive ISO 19005 conformance judgment.
 */
internal object PdfAPreflight {
    const val MAX_BYTES = 10_000_000
    private const val SCRATCH_BYTES = 24_000_000L
    private const val MAX_OBJECTS = 20_000
    private val header = "%PDF-".toByteArray()
    private val eof = "%%EOF".toByteArray()
    private const val WHITESPACE = "\u0000\t\n\u000C\r "

    fun inspect(bytes: ByteArray): PdfAReport {
        val result = Preflight()
        try {
            checkBudget(bytes.size <= MAX_BYTES)
            require(hasEnvelope(bytes))
            read(bytes, result)
        } catch (_: InvalidPasswordException) {
            result.issues += PdfAIssue.ENCRYPTED
        } catch (stop: PreflightStop) {
            result.gaps += stop.reason
        } catch (_: IOException) {
            result.gaps += PdfAGap.UNREADABLE_PDF
        } catch (_: ParserConfigurationException) {
            result.gaps += PdfAGap.UNREADABLE_XMP
        } catch (_: RuntimeException) {
            result.gaps += PdfAGap.UNREADABLE_PDF
        } catch (_: StackOverflowError) {
            result.gaps += PdfAGap.LIMIT
        } catch (_: OutOfMemoryError) {
            result.gaps += PdfAGap.LIMIT
        }
        return result.snapshot()
    }

    private fun hasEnvelope(bytes: ByteArray): Boolean {
        val end = bytes.indexOfLast { it.toInt().toChar() !in WHITESPACE } + 1
        return end >= header.size + eof.size && header.indices.all { header[it] == bytes[it] } &&
            eof.indices.all { eof[it] == bytes[end - eof.size + it] }
    }

    private fun read(bytes: ByteArray, result: Preflight) {
        RandomAccessBuffer(bytes).use { source ->
            ScratchFile(MemoryUsageSetting.setupMainMemoryOnly(SCRATCH_BYTES)).use { scratch ->
                val parser = PDFParser(source, scratch)
                parser.isLenient = false
                parser.parse()
                parser.pdDocument.use { inspectCatalog(it, result) }
            }
        }
    }

    private fun inspectCatalog(document: PDDocument, result: Preflight) {
        if (document.isEncrypted || document.document.trailer.containsKey("Encrypt")) {
            result.issues += PdfAIssue.ENCRYPTED
            return
        }
        checkBudget(document.document.xrefTable.size <= MAX_OBJECTS)
        val root = document.documentCatalog.cosObject
        result.identify(root)
        result.checkOutputIntent(root)
        result.checkDictionaries(root)
        PageTextInspection(result).checkPages(root)
    }
}

internal class Preflight {
    var profile: PdfAProfile? = null
    val issues: MutableSet<PdfAIssue> = EnumSet.noneOf(PdfAIssue::class.java)
    val gaps: MutableSet<PdfAGap> = EnumSet.noneOf(PdfAGap::class.java)
    val streams = StreamBudget()
    var outputColorSpace: String? = null
    var transparency = false

    fun snapshot() = PdfAReport(
        profile, Collections.unmodifiableSet(issues.toSet()), Collections.unmodifiableSet(gaps.toSet()),
    )
}

internal class PreflightStop(val reason: PdfAGap) : IOException()
internal fun checkBudget(fits: Boolean) {
    if (!fits) throw PreflightStop(PdfAGap.LIMIT)
}
