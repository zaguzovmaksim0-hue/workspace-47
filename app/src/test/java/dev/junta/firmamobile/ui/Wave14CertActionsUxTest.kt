package dev.junta.firmamobile.ui

import android.content.Context
import android.webkit.ClientCertRequest
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.R
import dev.junta.firmamobile.browser.ClientAuthMaterialPolicy
import dev.junta.firmamobile.browser.ClientAuthRequestDiagnostic
import dev.junta.firmamobile.browser.ClientCertificateProblem
import dev.junta.firmamobile.browser.ClientCertPreferenceTimeoutHandle
import dev.junta.firmamobile.browser.InteractiveClientAuthController
import dev.junta.firmamobile.browser.InteractiveClientAuthProblem
import dev.junta.firmamobile.browser.InteractiveClientAuthPrompt
import dev.junta.firmamobile.browser.certificateValidityProblem
import dev.junta.firmamobile.browser.clientCertificateProblem
import dev.junta.firmamobile.browser.clientCertificateRejection
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Date
import javax.security.auth.x500.X500Principal
import kotlin.random.Random
import org.bouncycastle.asn1.ASN1Encodable
import org.bouncycastle.asn1.DERUTF8String
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h700dp-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave14CertActionsUxTest {
    @get:Rule val rule = createComposeRule()

    @Test fun exactDatesAreInclusiveAndOnlyTheSpecificProblemChangesAcrossBoundaries() {
        val cert = identity()
        val cases = listOf(
            START.minusMillis(1) to ClientCertificateProblem.NOT_YET_VALID,
            START to null,
            END to null,
            END.plusMillis(1) to ClientCertificateProblem.EXPIRED,
            Instant.MAX to ClientCertificateProblem.UNKNOWN_VALIDITY,
        )
        for ((time, expected) in cases) {
            assertEquals(expected, certificateValidityProblem(cert.certificate) { time })
            assertEquals(expected, certificateSelectionProblem(XUNTA, cert.certificate, time))
            assertEquals(expected == null, certificateEligibleForSelection(XUNTA, cert.certificate, time))
            assertEquals(
                if (expected == null) null else ClientAuthRequestDiagnostic.REJECTED_VALIDITY,
                clientCertificateRejection(request(), cert, clock = Clock.fixed(time, ZoneOffset.UTC)),
            )
        }
    }

    @Test fun seededValidationKeepsTheOriginalPolicyPrecedenceAndPermitsAbsentOptionalUsage() {
        val rng = Random(147041)
        val identities = listOf(
            identity(),
            identity(KeyUsage.digitalSignature, ExtendedKeyUsage(KeyPurposeId.id_kp_clientAuth)),
            identity(KeyUsage.keyEncipherment),
            identity(eku = ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth)),
        )
        repeat(320) {
            val which = rng.nextInt(identities.size)
            val offset = rng.nextLong(-2_000, 3_001)
            val now = START.plusMillis(offset)
            val unsupportedKey = rng.nextBoolean()
            val requested = rng.nextBoolean()
            val requireUsage = rng.nextBoolean()
            val requireLogin = rng.nextBoolean()
            val policy = ClientAuthMaterialPolicy(
                allowedKeyAlgorithms = if (unsupportedKey) setOf("EC") else setOf("RSA"),
                requireDigitalSignatureKeyUsage = requireUsage,
                requireTlsClientAuthExtendedKeyUsage = requireLogin,
            )
            val expected = when {
                unsupportedKey -> ClientCertificateProblem.UNSUPPORTED_KEY
                !requested -> ClientCertificateProblem.KEY_NOT_REQUESTED
                now < START -> ClientCertificateProblem.NOT_YET_VALID
                now > END -> ClientCertificateProblem.EXPIRED
                which == 2 && requireUsage -> ClientCertificateProblem.SIGNATURE_NOT_ALLOWED
                which == 3 && requireLogin -> ClientCertificateProblem.LOGIN_NOT_ALLOWED
                else -> null
            }
            val req = request(if (requested) "rsa" else "DSA")
            val clock = Clock.fixed(now, ZoneOffset.UTC)
            assertEquals(expected, clientCertificateProblem(req, identities[which], policy, clock))
            assertEquals(expected?.diagnostic, clientCertificateRejection(req, identities[which], policy, clock))
        }
    }

    @Test fun differentPortalRequirementsAndUnreadableCertificatesNeverReportTheWrongCause() {
        val clock = Clock.fixed(START, ZoneOffset.UTC)
        val rsa = identity(KeyUsage.digitalSignature)
        val serverOnly = identity(eku = ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth))
        val brokenUsage = identity(eku = DERUTF8String("unreadable extension"))
        assertEquals(ClientCertificateProblem.LOGIN_NOT_ALLOWED, clientCertificateProblem(request(), serverOnly, clock = clock))
        assertEquals(ClientCertificateProblem.UNREADABLE_PURPOSE, clientCertificateProblem(request(), brokenUsage, clock = clock))
        assertEquals(ClientCertificateProblem.ISSUER_NOT_ACCEPTED, clientCertificateProblem(
            request(issuers = arrayOf(X500Principal("CN=Another test issuer"))), rsa, clock = clock,
        ))
        assertEquals(ClientCertificateProblem.COMMITMENT_NOT_ALLOWED, certificateSelectionProblem(VALENCIA, rsa.certificate, START))
        assertNull(certificateSelectionProblem(XUNTA, rsa.certificate, START))
        assertNull(certificateSelectionProblem("unconstrained-profile", rsa.certificate, END.plusSeconds(1)))
        assertEquals(R.string.wave14_cert_expired_hint, ClientCertificateProblem.EXPIRED.hintRes())
        assertEquals(R.string.wave14_cert_not_yet_hint, ClientCertificateProblem.NOT_YET_VALID.hintRes())
        assertEquals(R.string.wave14_cert_login_hint, ClientCertificateProblem.LOGIN_NOT_ALLOWED.hintRes())
        assertEquals(R.string.wave14_cert_key_hint, ClientCertificateProblem.UNSUPPORTED_KEY.hintRes())
        val context = ApplicationProvider.getApplicationContext<Context>()
        ClientCertificateProblem.entries.forEach { assertTrue(context.getString(it.hintRes()).isNotBlank()) }
    }

    @Test fun liveClientAuthDialogShowsDistinctCertificateRejectionHints() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val expired = rejectedPrompt(identity(), END.plusMillis(1))
        val login = rejectedPrompt(identity(eku = ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth)), START)
        assertEquals(ClientCertificateProblem.EXPIRED, expired.certificateProblem)
        assertEquals(ClientCertificateProblem.LOGIN_NOT_ALLOWED, login.certificateProblem)
        val prompt = mutableStateOf(expired)
        val expiredText = context.getString(R.string.wave14_cert_expired_hint)
        val loginText = context.getString(R.string.wave14_cert_login_hint)
        assertTrue(expiredText != loginText)
        rule.setContent {
            JuntaFirmaTheme {
                InteractiveClientAuthDialog(prompt.value, {}, {}, {})
            }
        }
        rule.onNodeWithText(expiredText).assertExists()
        rule.onNodeWithText(loginText).assertDoesNotExist()
        rule.onNodeWithTag("interactive-client-auth-confirm").assertDoesNotExist()
        rule.runOnIdle { prompt.value = login }
        rule.onNodeWithText(loginText).assertExists()
        rule.onNodeWithText(expiredText).assertDoesNotExist()
        rule.onNodeWithTag("interactive-client-auth-confirm").assertDoesNotExist()
    }

    private fun rejectedPrompt(identity: UnlockedIdentity, now: Instant): InteractiveClientAuthPrompt {
        var prompt: InteractiveClientAuthPrompt? = null
        val controller = InteractiveClientAuthController<Any>(
            isCurrent = { _, _ -> true },
            identityProvider = { identity },
            canRespond = { true },
            clearClientCertPreferences = {},
            onPrompt = { prompt = it },
            scheduler = { _, _ -> ClientCertPreferenceTimeoutHandle {} },
            clock = Clock.fixed(now, ZoneOffset.UTC),
            monotonicNanos = { 100L },
        )
        controller.offer(Any(), 1L, "https://portal.example", request())
        val rejected = checkNotNull(prompt)
        assertEquals(InteractiveClientAuthProblem.INCOMPATIBLE_CERTIFICATE, rejected.problem)
        assertTrue(!rejected.canConfirm)
        controller.close()
        return rejected
    }

    @Test fun deletionExplainsWhichCopyIsRemovedAndBothActionsRemainReachableAtDoubleFontScale() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val decisions = mutableListOf<String>()
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                JuntaFirmaTheme { savedCertificateKeyDeletionDialog({ decisions += "remove" }, { decisions += "cancel" }) }
            }
        }
        val notice = context.getString(R.string.wave14_cert_delete_body)
        assertTrue(notice.contains(".p12") && notice.contains(".pfx"))
        rule.onNodeWithText(notice).assertExists()
        val minimum = with(rule.density) { 48.dp.roundToPx() }
        for (tag in listOf("confirm-key-deletion", "cancel-key-deletion")) {
            val size = rule.onNodeWithTag(tag).fetchSemanticsNode().size
            assertTrue("$tag: $size", size.width >= minimum && size.height >= minimum)
        }
        rule.runOnIdle { assertTrue(decisions.isEmpty()) }
        rule.onNodeWithTag("cancel-key-deletion").performClick()
        rule.runOnIdle { assertEquals(listOf("cancel"), decisions) }
    }

    private fun request(type: String = "RSA", issuers: Array<Principal> = emptyArray()) = object : ClientCertRequest() {
        override fun getHost() = "portal.example"
        override fun getPort() = 443
        override fun getKeyTypes() = arrayOf(type)
        override fun getPrincipals() = issuers
        override fun proceed(key: PrivateKey, chain: Array<X509Certificate>) = error("not a real request")
        override fun cancel() = error("not a real request")
        override fun ignore() = error("not a real request")
    }

    private fun identity(usage: Int? = null, eku: ASN1Encodable? = null): UnlockedIdentity {
        val builder = JcaX509v3CertificateBuilder(
            NAME, BigInteger.ONE, Date.from(START), Date.from(END), NAME, keys.public,
        )
        usage?.let { builder.addExtension(Extension.keyUsage, true, KeyUsage(it)) }
        eku?.let { builder.addExtension(Extension.extendedKeyUsage, false, it) }
        val signer = JcaContentSignerBuilder("SHA256withRSA").setProvider(provider).build(keys.private)
        val cert = JcaX509CertificateConverter().setProvider(provider).getCertificate(builder.build(signer))
        return UnlockedIdentity(keys.private, cert, listOf(cert), CertificateSummary("Test", "Test", START, END))
    }

    private companion object {
        val START: Instant = Instant.parse("2030-01-01T00:00:00Z")
        val END: Instant = START.plusSeconds(1)
        val NAME = X500Name("CN=Synthetic certificate")
        val provider = BouncyCastleProvider()
        val keys by lazy { KeyPairGenerator.getInstance("RSA", provider).apply { initialize(2048) }.generateKeyPair() }
        const val XUNTA = "xunta-galicia-solicitude-xenerica"
        const val VALENCIA = "diputacion-valencia-sede"
    }
}
