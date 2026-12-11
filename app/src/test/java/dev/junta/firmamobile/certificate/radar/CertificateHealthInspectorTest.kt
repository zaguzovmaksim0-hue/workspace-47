package dev.junta.firmamobile.certificate.radar

import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Date
import java.util.concurrent.atomic.AtomicLong
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CertificateHealthInspectorTest {
    private val madrid: ZoneId = FnmtRenewalWindowPolicy.SPAIN_ZONE_ID
    private val now: Instant = Instant.parse("2026-12-11T10:00:00Z")

    @Test
    fun healthyFnmtCertificateProducesGreenAdvisoryWithUncheckedCryptoScope() {
        val cert = buildSelfSignedCert(
            issuerDn = "CN=AC FNMT Usuarios,OU=Ceres,O=FNMT-RCM,C=ES",
            notBefore = now.minus(Duration.ofDays(180)),
            notAfter = now.plus(Duration.ofDays(200)),
            keyUsageBits = KeyUsage.digitalSignature or KeyUsage.nonRepudiation,
        )

        val report = CertificateHealthInspector.inspect(cert, now = now, zoneId = madrid)

        assertEquals(CertificateHealthTrafficLight.GREEN, report.trafficLight)
        assertEquals(RecognizedCertificateIssuer.FNMT_RCM, report.recognizedIssuer)
        assertFalse(report.isExpired)
        assertNotNull(report.renewalAssessment)
        assertEquals(FnmtRenewalWindowStatus.HEALTHY, report.renewalAssessment?.status)
        assertEquals(
            CryptographicVerificationStatus.NOT_CHECKED_LOCALLY,
            report.verificationScope.trustChainStatus,
        )
        assertEquals(
            CryptographicVerificationStatus.NOT_CHECKED_LOCALLY,
            report.verificationScope.revocationStatus,
        )
        assertTrue(report.verificationScope.advisoryOnly)
        assertFalse(report.verificationScope.isCryptographicallyVerified)
        assertTrue(report.keyUsage.extensionPresent)
        assertTrue(report.keyUsage.digitalSignature)
        assertTrue(report.keyUsage.nonRepudiation)
        assertTrue(report.keyUsage.canSign)
        assertFalse(report.clockSkew.hasWarning)
        assertTrue(report.findings.isEmpty())
        assertNull(report.renewalUrl)
    }

    @Test
    fun sameDayBeforeAndAtNotAfterRemainsAmberNotRed() {
        val morningNow = ZonedDateTime.of(2026, 5, 1, 9, 0, 0, 0, madrid).toInstant()
        val eveningNotAfter = ZonedDateTime.of(2026, 5, 1, 18, 0, 0, 0, madrid).toInstant()
        val cert = buildSelfSignedCert(
            issuerDn = "CN=AC FNMT Usuarios,O=FNMT-RCM,C=ES",
            notBefore = morningNow.minus(Duration.ofDays(365)),
            notAfter = eveningNotAfter,
            keyUsageBits = KeyUsage.digitalSignature,
        )

        val morningReport = CertificateHealthInspector.inspect(cert, now = morningNow, zoneId = madrid)
        assertEquals(CertificateHealthTrafficLight.AMBER, morningReport.trafficLight)
        assertFalse(morningReport.isExpired)
        assertEquals(0L, morningReport.daysRemaining)
        assertEquals(setOf(CertificateHealthActionCode.RENEW_ONLINE_FNMT_WINDOW), morningReport.actionCodes)
        assertEquals(FnmtRenewalWindowPolicy.OFFICIAL_FNMT_RENEWAL_URL, morningReport.renewalUrl)

        val exactBoundaryReport = CertificateHealthInspector.inspect(cert, now = eveningNotAfter, zoneId = madrid)
        assertEquals(CertificateHealthTrafficLight.AMBER, exactBoundaryReport.trafficLight)
        assertFalse(exactBoundaryReport.isExpired)
        assertEquals(setOf(CertificateHealthActionCode.RENEW_ONLINE_FNMT_WINDOW), exactBoundaryReport.actionCodes)
        assertEquals(FnmtRenewalWindowPolicy.OFFICIAL_FNMT_RENEWAL_URL, exactBoundaryReport.renewalUrl)

        val expiredReport = CertificateHealthInspector.inspect(
            cert,
            now = eveningNotAfter.plusSeconds(1),
            zoneId = madrid,
        )
        assertEquals(CertificateHealthTrafficLight.RED, expiredReport.trafficLight)
        assertTrue(expiredReport.isExpired)
        assertTrue(CertificateHealthActionCode.CERTIFICATE_EXPIRED in expiredReport.actionCodes)
        assertNull(expiredReport.renewalUrl)
    }

    @Test
    fun fnmtCertificateIn60DayWindowWithoutTaxOverlapProducesAmberAndRenewalUrl() {
        val checkNow = Instant.parse("2026-05-01T10:00:00Z")
        val cert = buildSelfSignedCert(
            issuerDn = "CN=AC FNMT Usuarios,O=Fábrica Nacional de Moneda y Timbre,C=ES",
            notBefore = checkNow.minus(Duration.ofDays(300)),
            notAfter = checkNow.plus(Duration.ofDays(30)),
            keyUsageBits = KeyUsage.digitalSignature,
        )

        val report = CertificateHealthInspector.inspect(cert, now = checkNow, zoneId = madrid)

        assertEquals(CertificateHealthTrafficLight.AMBER, report.trafficLight)
        assertEquals(RecognizedCertificateIssuer.FNMT_RCM, report.recognizedIssuer)
        assertEquals(
            setOf(CertificateHealthActionCode.RENEW_ONLINE_FNMT_WINDOW),
            report.actionCodes,
        )
        assertEquals(FnmtRenewalWindowPolicy.OFFICIAL_FNMT_RENEWAL_URL, report.renewalUrl)
    }

    @Test
    fun fnmtCertificateIn60DayWindowOverlappingTaxCampaignEmitsApproximateIndicatorFinding() {
        val cert = buildSelfSignedCert(
            issuerDn = "CN=AC FNMT Usuarios,O=FNMT-RCM,C=ES",
            notBefore = now.minus(Duration.ofDays(300)),
            notAfter = Instant.parse("2027-01-15T10:00:00Z"),
            keyUsageBits = KeyUsage.digitalSignature or KeyUsage.nonRepudiation,
        )

        val report = CertificateHealthInspector.inspect(cert, now = now, zoneId = madrid)

        assertEquals(CertificateHealthTrafficLight.AMBER, report.trafficLight)
        assertEquals(
            setOf(
                CertificateHealthActionCode.RENEW_ONLINE_FNMT_WINDOW,
                CertificateHealthActionCode.RENEW_URGENT_TAX_WINDOW_OVERLAP,
            ),
            report.actionCodes,
        )
        val taxFinding = report.findings.first {
            it.code == CertificateHealthActionCode.RENEW_URGENT_TAX_WINDOW_OVERLAP
        }
        assertTrue(taxFinding.detail.contains("approximate seasonal AEAT", ignoreCase = true))
        assertTrue(taxFinding.detail.contains("not official statutory deadlines", ignoreCase = true))
        assertEquals(FnmtRenewalWindowPolicy.OFFICIAL_FNMT_RENEWAL_URL, report.renewalUrl)
    }

    @Test
    fun expiredFnmtCertificateProducesRedReportWithNoRenewalUrlAndClarifiesAlternatives() {
        val cert = buildSelfSignedCert(
            issuerDn = "CN=AC FNMT Usuarios,O=FNMT-RCM,C=ES",
            notBefore = now.minus(Duration.ofDays(400)),
            notAfter = now.minus(Duration.ofDays(1)),
            keyUsageBits = KeyUsage.digitalSignature or KeyUsage.nonRepudiation,
        )

        val report = CertificateHealthInspector.inspect(cert, now = now, zoneId = madrid)

        assertEquals(CertificateHealthTrafficLight.RED, report.trafficLight)
        assertTrue(report.isExpired)
        assertTrue(CertificateHealthActionCode.CERTIFICATE_EXPIRED in report.actionCodes)
        assertFalse(CertificateHealthActionCode.RENEW_ONLINE_FNMT_WINDOW in report.actionCodes)
        assertEquals(-1L, report.daysRemaining)
        assertEquals(-1L, report.renewalAssessment?.daysRemaining)
        assertNull(report.renewalAssessment?.renewalUrl)
        assertNull(report.renewalUrl)
        val expiredDetail = report.findings.first {
            it.code == CertificateHealthActionCode.CERTIFICATE_EXPIRED
        }.detail
        assertTrue(expiredDetail.contains("video-ID", ignoreCase = true))
        assertTrue(expiredDetail.contains("DNIe", ignoreCase = true))
    }

    @Test
    fun nonFnmtExpiringCertificatesNeverReceiveFnmtRenewalActionOrUrl() {
        val checkNow = Instant.parse("2026-05-01T10:00:00Z")
        val nonFnmtIssuers = listOf(
            "CN=AC DNIE 004,O=Dirección General de la Policía,C=ES",
            "CN=ACCVCA-120,O=ACCV,C=ES",
            "CN=Example Private CA,O=Unknown Corp,C=US",
            "CN=AC Representación,OU=Ceres,O=FNMT-RCM,C=ES",
        )

        for (issuerDn in nonFnmtIssuers) {
            val cert = buildSelfSignedCert(
                issuerDn = issuerDn,
                notBefore = checkNow.minus(Duration.ofDays(300)),
                notAfter = checkNow.plus(Duration.ofDays(20)),
                keyUsageBits = KeyUsage.digitalSignature,
            )
            val report = CertificateHealthInspector.inspect(cert, now = checkNow, zoneId = madrid)

            assertEquals(
                "Expected AMBER for expiring $issuerDn",
                CertificateHealthTrafficLight.AMBER,
                report.trafficLight,
            )
            assertNull("Expected null renewalAssessment for $issuerDn", report.renewalAssessment)
            assertNull("Expected null renewalUrl for $issuerDn", report.renewalUrl)
            assertFalse(
                "Must not emit FNMT action for $issuerDn",
                CertificateHealthActionCode.RENEW_ONLINE_FNMT_WINDOW in report.actionCodes,
            )
            assertTrue(
                "Expected generic expiring-soon action for $issuerDn",
                CertificateHealthActionCode.CERTIFICATE_EXPIRING_SOON in report.actionCodes,
            )
        }
    }

    @Test
    fun futureDatedFnmtCertWithin60DaysNeverReceivesFnmtRenewalActionOrUrl() {
        val checkNow = Instant.parse("2026-05-01T10:00:00Z")
        val cert = buildSelfSignedCert(
            issuerDn = "CN=AC FNMT Usuarios,O=FNMT-RCM,C=ES",
            notBefore = checkNow.plus(Duration.ofDays(5)),
            notAfter = checkNow.plus(Duration.ofDays(35)),
            keyUsageBits = KeyUsage.digitalSignature,
        )

        val report = CertificateHealthInspector.inspect(cert, now = checkNow, zoneId = madrid)

        assertEquals(CertificateHealthTrafficLight.RED, report.trafficLight)
        assertNull(report.renewalAssessment)
        assertNull(report.renewalUrl)
        assertTrue(CertificateHealthActionCode.CERTIFICATE_NOT_YET_VALID in report.actionCodes)
        assertFalse(CertificateHealthActionCode.RENEW_ONLINE_FNMT_WINDOW in report.actionCodes)
        assertFalse(CertificateHealthActionCode.RENEW_URGENT_TAX_WINDOW_OVERLAP in report.actionCodes)
    }

    @Test
    fun nonSigningKeyUsageProducesRedReport() {
        val cert = buildSelfSignedCert(
            issuerDn = "CN=AC FNMT Usuarios,O=FNMT-RCM,C=ES",
            notBefore = now.minus(Duration.ofDays(30)),
            notAfter = now.plus(Duration.ofDays(300)),
            keyUsageBits = KeyUsage.keyEncipherment,
        )

        val report = CertificateHealthInspector.inspect(cert, now = now, zoneId = madrid)

        assertEquals(CertificateHealthTrafficLight.RED, report.trafficLight)
        assertTrue(report.keyUsage.extensionPresent)
        assertFalse(report.keyUsage.digitalSignature)
        assertFalse(report.keyUsage.nonRepudiation)
        assertFalse(report.keyUsage.canSign)
        assertTrue(CertificateHealthActionCode.KEY_USAGE_NOT_FOR_SIGNING in report.actionCodes)
    }

    @Test
    fun missingKeyUsageExtensionProducesAmberWarning() {
        val cert = buildSelfSignedCert(
            issuerDn = "CN=AC FNMT Usuarios,O=FNMT-RCM,C=ES",
            notBefore = now.minus(Duration.ofDays(30)),
            notAfter = now.plus(Duration.ofDays(300)),
            keyUsageBits = null,
        )

        val report = CertificateHealthInspector.inspect(cert, now = now, zoneId = madrid)

        assertEquals(CertificateHealthTrafficLight.AMBER, report.trafficLight)
        assertFalse(report.keyUsage.extensionPresent)
        assertTrue(report.keyUsage.canSign)
        assertEquals(setOf(CertificateHealthActionCode.KEY_USAGE_MISSING), report.actionCodes)
    }

    @Test
    fun nonRepudiationOnlyKeyUsageIsAcceptedAsGreen() {
        val cert = buildSelfSignedCert(
            issuerDn = "CN=AC DNIE 001,O=Dirección General de la Policía,C=ES",
            notBefore = now.minus(Duration.ofDays(30)),
            notAfter = now.plus(Duration.ofDays(300)),
            keyUsageBits = KeyUsage.nonRepudiation,
        )

        val report = CertificateHealthInspector.inspect(cert, now = now, zoneId = madrid)

        assertEquals(CertificateHealthTrafficLight.GREEN, report.trafficLight)
        assertEquals(RecognizedCertificateIssuer.DNIE, report.recognizedIssuer)
        assertNull(report.renewalAssessment)
        assertNull(report.renewalUrl)
        assertFalse(report.keyUsage.digitalSignature)
        assertTrue(report.keyUsage.nonRepudiation)
        assertTrue(report.keyUsage.canSign)
    }

    @Test
    fun recognizesAllSpanishQualifiedIssuersAndFlagsUnknown() {
        val expectedByDn = mapOf(
            "CN=AC FNMT Usuarios,O=FNMT-RCM,C=ES" to RecognizedCertificateIssuer.FNMT_RCM,
            "CN=AC DNIE 004,O=Dirección General de la Policía,C=ES" to RecognizedCertificateIssuer.DNIE,
            "CN=ACCVCA-120,O=ACCV,C=ES" to RecognizedCertificateIssuer.ACCV,
            "CN=AC Camerfirma S.A.,O=Camerfirma,C=ES" to RecognizedCertificateIssuer.CAMERFIRMA,
            "CN=Herritarren Ziurtagiria,O=IZENPE S.A.,C=ES" to RecognizedCertificateIssuer.IZENPE,
            "CN=EC-Ciutadania,O=Consorci AOC,C=ES" to RecognizedCertificateIssuer.CATCERT,
            "CN=CatCert,O=Agència Catalana de Certificació,C=ES" to RecognizedCertificateIssuer.CATCERT,
            "CN=Example Private CA,O=Unknown Corp,C=US" to RecognizedCertificateIssuer.UNKNOWN,
        )

        for ((dn, expectedIssuer) in expectedByDn) {
            val cert = buildSelfSignedCert(
                issuerDn = dn,
                notBefore = now.minus(Duration.ofDays(30)),
                notAfter = now.plus(Duration.ofDays(300)),
                keyUsageBits = KeyUsage.digitalSignature,
            )
            val report = CertificateHealthInspector.inspect(cert, now = now, zoneId = madrid)
            assertEquals("Failed issuer recognition for $dn", expectedIssuer, report.recognizedIssuer)
            if (expectedIssuer == RecognizedCertificateIssuer.UNKNOWN) {
                assertEquals(CertificateHealthTrafficLight.AMBER, report.trafficLight)
                assertTrue(CertificateHealthActionCode.UNRECOGNIZED_ISSUER in report.actionCodes)
            } else {
                assertEquals(CertificateHealthTrafficLight.GREEN, report.trafficLight)
            }
        }
    }

    @Test
    fun explicitClockSkewBeyondToleranceEmitsAmberWarning() {
        val cert = buildSelfSignedCert(
            issuerDn = "CN=AC FNMT Usuarios,O=FNMT-RCM,C=ES",
            notBefore = now.minus(Duration.ofDays(30)),
            notAfter = now.plus(Duration.ofDays(300)),
            keyUsageBits = KeyUsage.digitalSignature,
        )
        val referenceTime = now.minus(Duration.ofMinutes(12))

        val report = CertificateHealthInspector.inspect(
            certificate = cert,
            now = now,
            zoneId = madrid,
            referenceTime = referenceTime,
        )

        assertEquals(CertificateHealthTrafficLight.AMBER, report.trafficLight)
        assertTrue(report.clockSkew.detected)
        assertEquals(720L, report.clockSkew.skewSeconds)
        assertEquals(setOf(CertificateHealthActionCode.CLOCK_SKEW_DETECTED), report.actionCodes)
    }

    @Test
    fun explicitClockSkewWithinToleranceStaysGreen() {
        val cert = buildSelfSignedCert(
            issuerDn = "CN=AC FNMT Usuarios,O=FNMT-RCM,C=ES",
            notBefore = now.minus(Duration.ofDays(30)),
            notAfter = now.plus(Duration.ofDays(300)),
            keyUsageBits = KeyUsage.digitalSignature,
        )
        val referenceTime = now.minus(Duration.ofMinutes(2))

        val report = CertificateHealthInspector.inspect(
            certificate = cert,
            now = now,
            zoneId = madrid,
            referenceTime = referenceTime,
        )

        assertEquals(CertificateHealthTrafficLight.GREEN, report.trafficLight)
        assertFalse(report.clockSkew.detected)
        assertFalse(report.clockSkew.hasWarning)
    }

    @Test
    fun certificateNotYetValidWithin24HoursEmitsRedAndSuspectedClockSkew() {
        val cert = buildSelfSignedCert(
            issuerDn = "CN=AC FNMT Usuarios,O=FNMT-RCM,C=ES",
            notBefore = now.plus(Duration.ofHours(3)),
            notAfter = now.plus(Duration.ofDays(365)),
            keyUsageBits = KeyUsage.digitalSignature,
        )

        val report = CertificateHealthInspector.inspect(cert, now = now, zoneId = madrid)

        assertEquals(CertificateHealthTrafficLight.RED, report.trafficLight)
        assertNull(report.renewalAssessment)
        assertNull(report.renewalUrl)
        assertTrue(report.clockSkew.suspected)
        assertEquals(
            setOf(
                CertificateHealthActionCode.CERTIFICATE_NOT_YET_VALID,
                CertificateHealthActionCode.CLOCK_SKEW_SUSPECTED,
            ),
            report.actionCodes,
        )
    }


    @Test
    fun isApplicableFnmtCitizenProfileDistinguishesCitizenFromRepresentativeLegalEntityAndUnknown() {
        assertTrue(
            CertificateHealthInspector.isApplicableFnmtCitizenProfile(
                recognizedIssuer = RecognizedCertificateIssuer.FNMT_RCM,
                issuerDistinguishedName = "CN=AC FNMT Usuarios,OU=Ceres,O=FNMT-RCM,C=ES",
                subjectDistinguishedName = "CN=CIUDADANO PRUEBA - 12345678Z,C=ES",
            ),
        )
        assertTrue(
            CertificateHealthInspector.isApplicableFnmtCitizenProfile(
                recognizedIssuer = RecognizedCertificateIssuer.FNMT_RCM,
                issuerDistinguishedName = "CN=FNMT Clase 2 CA,O=FNMT-RCM,C=ES",
            ),
        )
        assertFalse(
            CertificateHealthInspector.isApplicableFnmtCitizenProfile(
                recognizedIssuer = RecognizedCertificateIssuer.FNMT_RCM,
                issuerDistinguishedName = "CN=AC Representación,OU=Ceres,O=FNMT-RCM,C=ES",
            ),
        )
        assertFalse(
            CertificateHealthInspector.isApplicableFnmtCitizenProfile(
                recognizedIssuer = RecognizedCertificateIssuer.FNMT_RCM,
                issuerDistinguishedName = "CN=AC FNMT Representante de Persona Jurídica,O=FNMT-RCM,C=ES",
            ),
        )
        assertFalse(
            CertificateHealthInspector.isApplicableFnmtCitizenProfile(
                recognizedIssuer = RecognizedCertificateIssuer.FNMT_RCM,
                issuerDistinguishedName = "CN=AC FNMT Persona Jurídica,O=FNMT-RCM,C=ES",
            ),
        )
        assertFalse(
            CertificateHealthInspector.isApplicableFnmtCitizenProfile(
                recognizedIssuer = RecognizedCertificateIssuer.FNMT_RCM,
                issuerDistinguishedName = "O=FNMT-RCM,C=ES",
            ),
        )
        assertFalse(
            CertificateHealthInspector.isApplicableFnmtCitizenProfile(
                recognizedIssuer = RecognizedCertificateIssuer.FNMT_RCM,
                issuerDistinguishedName = "CN=AC FNMT Usuarios,O=FNMT-RCM,C=ES",
                subjectDistinguishedName = "CN=ACME SL - REPRESENTANTE PERSONA JURIDICA,C=ES",
            ),
        )
        assertFalse(
            CertificateHealthInspector.isApplicableFnmtCitizenProfile(
                recognizedIssuer = RecognizedCertificateIssuer.UNKNOWN,
                issuerDistinguishedName = "CN=Example Private CA,O=Unknown Corp,C=US",
            ),
        )
        assertFalse(
            CertificateHealthInspector.isApplicableFnmtCitizenProfile(
                recognizedIssuer = RecognizedCertificateIssuer.DNIE,
                issuerDistinguishedName = "CN=AC DNIE 004,O=Dirección General de la Policía,C=ES",
            ),
        )
    }

    @Test
    fun fnmtPersonaJuridicaAndRepresentanteReceiveNeutralIssuerCheckGuidanceOnly() {
        val checkNow = Instant.parse("2026-05-01T10:00:00Z")
        val excludedIssuers = listOf(
            "CN=AC Representación,OU=Ceres,O=FNMT-RCM,C=ES",
            "CN=AC FNMT Representante,O=FNMT-RCM,C=ES",
            "CN=AC FNMT Persona Jurídica,O=FNMT-RCM,C=ES",
            "O=FNMT-RCM,C=ES",
        )

        for (issuerDn in excludedIssuers) {
            val cert = buildSelfSignedCert(
                issuerDn = issuerDn,
                notBefore = checkNow.minus(Duration.ofDays(300)),
                notAfter = checkNow.plus(Duration.ofDays(25)),
                keyUsageBits = KeyUsage.digitalSignature,
            )
            val report = CertificateHealthInspector.inspect(cert, now = checkNow, zoneId = madrid)

            assertEquals(RecognizedCertificateIssuer.FNMT_RCM, report.recognizedIssuer)
            assertNull(report.renewalAssessment)
            assertNull(report.renewalUrl)
            assertFalse(CertificateHealthActionCode.RENEW_ONLINE_FNMT_WINDOW in report.actionCodes)
            assertTrue(CertificateHealthActionCode.CERTIFICATE_EXPIRING_SOON in report.actionCodes)
            val detail = report.findings.first {
                it.code == CertificateHealthActionCode.CERTIFICATE_EXPIRING_SOON
            }.detail
            assertTrue(detail.contains("issuing authority", ignoreCase = true))
            assertTrue(detail.contains("not cryptographic trust", ignoreCase = true))
        }
    }

    private companion object {
        private val provider = BouncyCastleProvider()
        private val serialCounter = AtomicLong(100)
        private val sharedKeyPair: KeyPair by lazy {
            val generator = KeyPairGenerator.getInstance("RSA", provider)
            generator.initialize(2048, SecureRandom())
            generator.generateKeyPair()
        }

        private fun buildSelfSignedCert(
            issuerDn: String,
            notBefore: Instant,
            notAfter: Instant,
            keyUsageBits: Int?,
        ): X509Certificate {
            val issuer = X500Name(issuerDn)
            val subject = X500Name("CN=CIUDADANO PRUEBA - 12345678Z,C=ES")
            val builder = JcaX509v3CertificateBuilder(
                issuer,
                BigInteger.valueOf(serialCounter.incrementAndGet()),
                Date.from(notBefore),
                Date.from(notAfter),
                subject,
                sharedKeyPair.public,
            )
            if (keyUsageBits != null) {
                builder.addExtension(Extension.keyUsage, true, KeyUsage(keyUsageBits))
            }
            val signer = JcaContentSignerBuilder("SHA256withRSA")
                .setProvider(provider)
                .build(sharedKeyPair.private)
            return JcaX509CertificateConverter()
                .setProvider(provider)
                .getCertificate(builder.build(signer))
        }
    }
}
