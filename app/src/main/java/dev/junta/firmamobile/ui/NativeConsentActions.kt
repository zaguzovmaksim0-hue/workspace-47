package dev.junta.firmamobile.ui

internal data class NativeConsentActions(
    val onConfirm: () -> Unit,
    val onUnlock: () -> Unit,
    val onCancel: () -> Unit,
    val onDismiss: () -> Unit,
)
