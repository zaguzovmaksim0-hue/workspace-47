package dev.junta.firmamobile.profileguard

import dev.junta.firmamobile.certhealth.PolicyHint
import dev.junta.firmamobile.signatureverify.CertificateClaims
import org.junit.Assert.assertEquals
import org.junit.Test

class HolderAdviceTest {
    @Test
    fun unknownOrContradictoryEvidenceCannotAuthorizeAnything() {
        val unknown = CertificateClaims("FNMT", null, null)
        PolicyHint.entries.forEach { hint ->
            val advisory = ProfileGuard.compareHolder("12345678Z", unknown, hint)
            assertEquals(false, advisory == HolderAdvice.SAME_FIELDS)
        }
    }

    @Test
    fun signerOfACompanyIsNotTheRepresentedCompany() {
        val claims = CertificateClaims(null, "12345678Z", "B12345674")
        val hint = PolicyHint.FNMT_REPRESENTATIVE
        assertEquals(HolderAdvice.DIFFERENT_KIND, ProfileGuard.compareHolder("12345678Z", claims, hint))
        assertEquals(HolderAdvice.SAME_FIELDS, ProfileGuard.compareHolder("B12345674", claims, hint))
        assertEquals(
            HolderAdvice.DIFFERENT_HOLDER,
            ProfileGuard.compareHolder("00000000T", claims, PolicyHint.FNMT_PERSONAL),
        )
    }
}
