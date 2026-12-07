package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.acceptsCertificate
import dev.junta.firmamobile.signing.acceptsPrivateKey
import dev.junta.firmamobile.signing.ecAlgorithm
import dev.junta.firmamobile.signing.provesEcIdentity
import java.lang.ref.WeakReference

/** One local proof per immutable identity/algorithm per operation.
 * Access is still gated on each checkpoint; no proof or private key is retained. */
internal class NativeIdentityKeyCheck {
    private var proved: WeakReference<UnlockedIdentity>? = null
    private var algorithm: SigningAlgorithm? = null

    @Synchronized fun accepts(identity: UnlockedIdentity, concrete: SigningAlgorithm): Boolean =
        runCatching {
            concrete.acceptsCertificate(identity.certificate) && identity.withPrivateKey { key ->
                concrete.acceptsPrivateKey(key) && (concrete.ecAlgorithm() == null ||
                    (proved?.get() === identity && algorithm == concrete) ||
                    concrete.provesEcIdentity(key, identity.certificate).also { valid ->
                        if (valid) { proved = WeakReference(identity); algorithm = concrete }
                    })
            }
        }.getOrDefault(false)

    @Synchronized fun clear() { proved = null; algorithm = null }
}
