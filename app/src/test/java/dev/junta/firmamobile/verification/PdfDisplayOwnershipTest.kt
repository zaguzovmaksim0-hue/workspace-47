package dev.junta.firmamobile.verification

import com.tom_roush.pdfbox.pdmodel.PDDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PdfDisplayOwnershipTest {
    @Test
    fun pageTreeIncludesInheritedResourcesAndTransitiveReferences() {
        val snapshot = displaySnapshot()
        assertEquals((2L..10L).toSet(), snapshot.pageObjNums)
    }

    @Test
    fun evidenceCannotAuthoriseAChangedOrMissingDisplayObject() {
        // Exercise the policy on abstract ownership sets only; the PDF itself is an ordinary unmodified page.
        val page = displaySnapshot()
        for (id in 2L..10L) {
            val shared = page.withEvidence(id, page.objectHashes)
            val changed = page.objectHashes + (id to ByteArray(32))
            for (hashes in listOf(changed, page.objectHashes - id)) {
                val target = page.withEvidence(id, hashes)
                assertFalse("display object $id", PdfIncrementalUpdatePolicy.isAllowedDssAndTimestampUpdate(shared, target))
            }
        }
    }

    private fun PdfDocSnapshot.withEvidence(id: Long, hashes: Map<Long, ByteArray>) = PdfDocSnapshot(
        pageCount, catalogObjNum, catalogNonDssAcroHash, acroFormNonFieldsHash, acroFormFieldObjNums,
        infoHash, setOf(id), pageObjNums, docTimestampObjNums, docTimestampWidgetObjNums, hashes,
    )

    private fun displaySnapshot(): PdfDocSnapshot {
        val objects = listOf(
            2 to "<< /Type /Pages /Kids [3 0 R] /Count 1 /Resources 5 0 R >>",
            3 to "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 100 100] /Contents 4 0 R /Annots 9 0 R >>",
            4 to "<< /Length 3 >>\nstream\nq Q\nendstream",
            5 to "<< /Font << /F1 6 0 R >> /XObject << /Fm1 7 0 R >> >>",
            6 to "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
            7 to "<< /Type /XObject /Subtype /Form /BBox [0 0 10 10] /Resources 8 0 R /Length 3 >>\nstream\nq Q\nendstream",
            8 to "<< /Font << /F1 6 0 R >> >>",
            9 to "[10 0 R]",
            10 to "<< /Type /Annot /Subtype /Text /Rect [0 0 10 10] /P 3 0 R /Contents (Note) >>",
        )
        val pdf = OfflinePadesVerifierTest.appendRevision(OfflinePadesVerifierTest.fixture(), objects, "", 11)
        return PDDocument.load(pdf).use { PdfIncrementalUpdatePolicy.captureSnapshot(it, emptySet()) }
    }
}
