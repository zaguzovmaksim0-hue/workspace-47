package dev.junta.firmamobile.ui

internal class ExternalAppConsentDetails(
    val sourceHost: String,
    val scheme: String,
    val requestedPackage: String?,
    val fallbackHost: String?,
    val contactDestination: String? = null,
    val contactSubject: String? = null,
)
