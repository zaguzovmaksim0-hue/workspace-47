package dev.junta.firmamobile.ui

import android.view.View

internal data class ExternalOwnerBinding(
    val generation: Long?,
    val onWindow: (Long, View, Boolean?) -> Unit,
    val canConfirm: (Long, View) -> Boolean,
)
