package dev.junta.firmamobile.ui.settings

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import dev.junta.firmamobile.R

internal enum class SettingsToolRegistry(@param:StringRes val title: Int, @param:DrawableRes val icon: Int) {
    DEVICE(R.string.v15_cert_doctor, R.drawable.ic_ui_check_circle),
    PRACTICE(R.string.v15_cert_practice, R.drawable.ic_ui_signature),
    TEMPORARY(R.string.v15_cert_storage, R.drawable.ic_ui_document),
    BACKUP(R.string.v15_cert_backup, R.drawable.ic_ui_shield),
    HELP(R.string.v15_cert_support, R.drawable.ic_ui_info),
}
