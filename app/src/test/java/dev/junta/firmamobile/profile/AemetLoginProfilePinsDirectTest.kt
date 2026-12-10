package dev.junta.firmamobile.profile

import java.net.URI
import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.assertThrows
import org.junit.Test

class AemetLoginProfilePinsDirectTest {
    @Test
    fun acceptsExactPinnedAemetLoginProfile() {
        validateAemetLoginProfile(validPinnedProfile())
    }

    @Test
    fun ignoresNonAemetProfilesAndNavigationOnlyAemetProfile() {
        val otherProfile = validPinnedProfile().copy(
            profileId = ProfileId("other-sede-profile"),
            profileVersion = 99,
            displayName = "Completely Different Portal",
            capabilities = setOf(Capability.SIGN),
        )
        validateAemetLoginProfile(otherProfile)

        val browseOnlyAemet = validPinnedProfile().copy(
            profileVersion = 1,
            displayName = "AEMET Browse Only",
            capabilities = emptySet(),
            clientAuthPolicy = null,
            operationPolicies = emptyMap(),
            evidence = emptyList(),
        )
        validateAemetLoginProfile(browseOnlyAemet)
    }

    @Test
    fun rejectsEveryTopLevelPinnedFieldMutation() {
        val base = validPinnedProfile()
        val foreignOrigin = ExactOrigin.parse("https://foreign.example")
        val mutations = listOf(
            base.copy(profileVersion = 1),
            base.copy(profileVersion = 3),
            base.copy(displayName = "AEMET Login"),
            base.copy(compatibilityStatus = CompatibilityStatus.VERIFIED_E2E),
            base.copy(activation = ProfileActivation.ENABLED),
            base.copy(startUrl = URI("https://sede.aemet.gob.es/AEMET/es/other")),
            base.copy(initiatorOrigins = setOf(foreignOrigin)),
            base.copy(initiatorOrigins = base.initiatorOrigins + foreignOrigin),
            base.copy(redirectOrigins = setOf(foreignOrigin)),
            base.copy(trustedBrowseOrigins = setOf(foreignOrigin)),
            base.copy(endpoints = mapOf(EndpointId("ep-1") to dummyEndpoint())),
            base.copy(clientAuthPolicy = dummyClientAuthPolicy()),
            base.copy(capabilities = emptySet(), clientAuthPolicy = dummyClientAuthPolicy()),
            base.copy(capabilities = setOf(Capability.SIGN)),
            base.copy(capabilities = base.capabilities + Capability.SELECT_CERTIFICATE),
            base.copy(certificateRules = CertificateFilterRules(setOf("EC"), true)),
            base.copy(certificateRules = CertificateFilterRules(setOf("RSA"), false)),
        )
        for (mutated in mutations) {
            assertThrows(IllegalArgumentException::class.java) {
                validateAemetLoginProfile(mutated)
            }
        }
    }

    @Test
    fun rejectsEveryOperationPolicyFieldMutation() {
        val base = validPinnedProfile()
        val op = base.operationPolicies.getValue(ProtocolOperation.SIGN)
        val mutatedOps = listOf(
            op.copy(operation = ProtocolOperation.SELECT_CERTIFICATE),
            op.copy(safeDescription = "Altered description"),
            op.copy(inputAdapterId = ProtocolInputAdapterId("other-adapter-v1")),
            op.copy(callbackContractId = CallbackContractId("other-callback-v1")),
            op.copy(capabilities = setOf(Capability.SIGN)),
            op.copy(endpointId = EndpointId("ep-1")),
            op.copy(algorithms = setOf(SignatureAlgorithm.SHA256_WITH_RSA)),
            op.copy(algorithms = setOf(SignatureAlgorithm.SHA1_WITH_RSA, SignatureAlgorithm.SHA256_WITH_RSA)),
            op.copy(format = SignatureFormat.PADES),
            op.copy(format = null),
            op.copy(packaging = SignaturePackaging.ATTACHED),
            op.copy(packaging = null),
            op.copy(mode = SignatureMode.IMPLICIT),
            op.copy(mode = null),
            op.copy(fixedExtraProperties = mapOf("mode" to "implicit")),
            op.copy(allowedExtraProperties = setOf("format")),
        )
        for (badOp in mutatedOps) {
            assertThrows(IllegalArgumentException::class.java) {
                validateAemetLoginProfile(base.copy(operationPolicies = mapOf(ProtocolOperation.SIGN to badOp)))
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateAemetLoginProfile(base.copy(operationPolicies = emptyMap()))
        }
        val extraOp = op.copy(operation = ProtocolOperation.SELECT_CERTIFICATE)
        assertThrows(IllegalArgumentException::class.java) {
            validateAemetLoginProfile(
                base.copy(
                    operationPolicies = base.operationPolicies + (ProtocolOperation.SELECT_CERTIFICATE to extraOp),
                ),
            )
        }
    }

    @Test
    fun rejectsDuplicateMissingExtraOrWrongDateEvidence() {
        val base = validPinnedProfile()
        val first = base.evidence.first()
        val mutations = listOf(
            base.copy(evidence = base.evidence + first),
            base.copy(evidence = base.evidence + first.copy(reviewedOn = LocalDate.of(2026, 8, 16))),
            base.copy(evidence = base.evidence.drop(1)),
            base.copy(
                evidence = base.evidence + EvidenceReference(
                    URI("https://sede.aemet.gob.es/AEMET/extra"),
                    LocalDate.of(2026, 11, 8),
                ),
            ),
            base.copy(
                evidence = listOf(first.copy(reviewedOn = LocalDate.of(2026, 11, 8))) + base.evidence.drop(1),
            ),
        )
        for (mutated in mutations) {
            assertThrows(IllegalArgumentException::class.java) {
                validateAemetLoginProfile(mutated)
            }
        }
    }

    @Test
    fun propertyEvidenceOrderAndUnpinnedMetadataInvarianceSeeded13025() {
        val rng = Random(13025)
        val base = validPinnedProfile()
        repeat(25) {
            val shuffledEvidence = base.evidence.shuffled(rng)
            val verifiedOn = if (rng.nextBoolean()) LocalDate.of(2026, 11, rng.nextInt(1, 28)) else null
            val candidate = base.copy(
                evidence = shuffledEvidence,
                lastVerifiedOn = verifiedOn,
                shimFeatures = if (rng.nextBoolean()) emptySet() else null,
            )
            validateAemetLoginProfile(candidate)
        }
    }

    @Test
    fun propertyRandomSingleFieldTamperingAlwaysRejectedSeeded13025() {
        val rng = Random(13025)
        val base = validPinnedProfile()
        repeat(30) {
            val mutated = when (rng.nextInt(5)) {
                0 -> base.copy(profileVersion = rng.nextInt(3, 100))
                1 -> {
                    val idx = rng.nextInt(base.evidence.size)
                    val altered = base.evidence.toMutableList()
                    altered[idx] = altered[idx].copy(reviewedOn = altered[idx].reviewedOn.plusDays(1))
                    base.copy(evidence = altered)
                }
                2 -> base.copy(
                    startUrl = URI("https://sede.aemet.gob.es/AEMET/es/GestionPeticiones/home?x=${rng.nextInt(100)}"),
                )
                3 -> {
                    val op = base.operationPolicies.getValue(ProtocolOperation.SIGN)
                    base.copy(
                        operationPolicies = mapOf(
                            ProtocolOperation.SIGN to op.copy(
                                fixedExtraProperties = mapOf("k${rng.nextInt(10)}" to "v"),
                            ),
                        ),
                    )
                }
                else -> base.copy(
                    initiatorOrigins = setOf(ExactOrigin.parse("https://host-${rng.nextInt(100)}.example")),
                )
            }
            assertThrows(IllegalArgumentException::class.java) {
                validateAemetLoginProfile(mutated)
            }
        }
    }

    private fun validPinnedProfile(): SiteProfile = SiteProfile(
        profileId = ProfileId("aemet-public-solicitud-navigation"),
        profileVersion = 2,
        displayName = "AEMET — Solicitud certificados y datos",
        compatibilityStatus = CompatibilityStatus.VERIFIED_CONTRACT,
        activation = ProfileActivation.QA_ONLY,
        startUrl = URI("https://sede.aemet.gob.es/AEMET/es/GestionPeticiones/home"),
        initiatorOrigins = setOf(ExactOrigin.parse("https://sede.aemet.gob.es")),
        redirectOrigins = emptySet(),
        trustedBrowseOrigins = emptySet(),
        endpoints = emptyMap(),
        operationPolicies = mapOf(
            ProtocolOperation.SIGN to OperationPolicy(
                operation = ProtocolOperation.SIGN,
                safeDescription = "Acceso con certificado a la Sede electrónica de AEMET",
                inputAdapterId = ProtocolInputAdapterId("miniapplet-autoscript-v1"),
                callbackContractId = CallbackContractId("miniapplet-sign-callback-v1"),
                capabilities = setOf(Capability.SIGN, Capability.LEGACY_SHA1),
                endpointId = null,
                algorithms = setOf(SignatureAlgorithm.SHA1_WITH_RSA),
                format = SignatureFormat.CADES,
                packaging = SignaturePackaging.DETACHED,
                mode = SignatureMode.EXPLICIT,
                fixedExtraProperties = emptyMap(),
                allowedExtraProperties = emptySet(),
            ),
        ),
        capabilities = setOf(Capability.SIGN, Capability.LEGACY_SHA1),
        clientAuthPolicy = null,
        certificateRules = CertificateFilterRules(setOf("RSA"), true),
        evidence = listOf(
            "https://www.aemet.es/es/sede_electronica" to LocalDate.of(2026, 8, 23),
            "https://sede.aemet.gob.es/AEMET/es/GestionPeticiones/home" to LocalDate.of(2026, 8, 23),
            "https://sede.aemet.gob.es/AEMET/es/GestionPeticiones/solicitudes" to LocalDate.of(2026, 8, 23),
            "https://sede.aemet.gob.es/AEMET/es/GestionPeticiones/nuevaSolicitud" to LocalDate.of(2026, 8, 23),
            "https://sede.aemet.gob.es/AEMET/es/GestionPeticiones/formularioSolicitud?tipoSolicitud=L1" to
                LocalDate.of(2026, 8, 23),
            "https://sede.aemet.gob.es/AEMET/es/GestionPeticiones/sso" to LocalDate.of(2026, 8, 23),
            "https://sede.aemet.gob.es/AEMET/es/GestionPeticiones/selectLogin" to LocalDate.of(2026, 11, 8),
            "https://sede.aemet.gob.es/AEMET/htdocs/web/js/firma.js" to LocalDate.of(2026, 11, 8),
            "https://sede.aemet.gob.es/AEMET/htdocs/web/js/miniapplet.js" to LocalDate.of(2026, 11, 8),
        ).map { (url, date) -> EvidenceReference(URI(url), date) },
    )

    private fun dummyEndpoint(): ProfileEndpoint = ProfileEndpoint(
        endpointId = EndpointId("ep-1"),
        purpose = EndpointPurpose.TRIPHASE,
        url = URI("https://sede.aemet.gob.es/triphase"),
        method = HttpMethod.POST,
        requestContentTypes = setOf("application/x-www-form-urlencoded"),
        responseContentTypes = setOf("text/plain"),
        maxRequestBytes = 4096,
        maxResponseBytes = 4096,
        redirects = RedirectPolicy.DENY,
    )

    private fun dummyClientAuthPolicy(): ClientAuthPolicy = ClientAuthPolicy(
        transitionMode = ClientAuthTransitionMode.DIRECT_FROM_SOURCE,
        requestOrigins = setOf(ExactOrigin.parse("https://sede.aemet.gob.es")),
        sourceUrls = setOf(URI("https://sede.aemet.gob.es/AEMET/es/GestionPeticiones/home")),
        requestPath = "/AEMET/es/GestionPeticiones/sso",
        fixedQueryParameters = emptyMap(),
        requiredEphemeralQueryParameters = emptySet(),
        allowEmptyIssuerList = false,
        grantTtlSeconds = 60,
    )
}
