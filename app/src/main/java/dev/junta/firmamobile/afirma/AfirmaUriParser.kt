package dev.junta.firmamobile.afirma

import android.net.Uri
import dev.junta.firmamobile.network.JuntaOriginPolicy
import dev.junta.firmamobile.network.TrustedOrigin
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.Capability
import dev.junta.firmamobile.profile.SiteProfile

class AfirmaUriParser {
    fun parse(rawUri: String, origin: TrustedOrigin): AfirmaParseResult {
        val profile = BuiltInSiteProfiles.runtimeRegistry.resolve(origin)?.profile
        val hasCapability = profile != null && Capability.AFIRMA_URI in profile.capabilities
        return when {
            !hasCapability -> AfirmaParseResult.Failure(AfirmaParseErrorCode.UNTRUSTED_ORIGIN)
            rawUri.length > MAX_URI_CHARS -> AfirmaParseResult.Failure(AfirmaParseErrorCode.URI_TOO_LARGE)
            else -> parseWithProfile(rawUri, origin, checkNotNull(profile))
        }
    }

    private fun parseWithProfile(
        rawUri: String,
        origin: TrustedOrigin,
        profile: SiteProfile,
    ): AfirmaParseResult = when (val parsed = AfirmaUriSyntax.parse(rawUri, SUPPORTED_OPERATIONS)) {
        is AfirmaUriSyntax.Result.Failure -> AfirmaParseResult.Failure(parsed.code)
        is AfirmaUriSyntax.Result.Success -> {
            val hasUnsafeCallback = AfirmaUriSyntax.CALLBACK_PARAMETERS.any { callbackName ->
                parsed.parameters[callbackName].orEmpty().any { !isSafeCallbackUrl(it.decodedValue, profile) }
            }
            if (hasUnsafeCallback) {
                AfirmaParseResult.Failure(AfirmaParseErrorCode.UNSAFE_CALLBACK_URL)
            } else {
                AfirmaParseResult.Success(
                    AfirmaRequest(
                        rawUri = rawUri,
                        origin = origin,
                        operation = parsed.operation,
                        parameters = parsed.parameters,
                    ),
                )
            }
        }
    }

    private fun isSafeCallbackUrl(rawUrl: String, profile: SiteProfile): Boolean {
        val uri = runCatching { Uri.parse(rawUrl) }.getOrNull() ?: return false
        return uri.fragment == null && JuntaOriginPolicy.originFor(uri, profile.profileId) != null
    }

    companion object {
        const val MAX_URI_CHARS = 1024 * 1024
        private val SUPPORTED_OPERATIONS = AfirmaOperation.entries.toSet()
    }
}
