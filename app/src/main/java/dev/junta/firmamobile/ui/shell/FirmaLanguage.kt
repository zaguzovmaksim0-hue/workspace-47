package dev.junta.firmamobile.ui.shell

import android.app.LocaleManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.LocaleList
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.junta.firmamobile.BuildConfig
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.FilterObscuredTouches
import dev.junta.firmamobile.ui.LegalInformationDialog
import dev.junta.firmamobile.ui.Wave17PracticalHelpLink
import dev.junta.firmamobile.ui.effectiveHomeLocale
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.FirmaChrome
import dev.junta.firmamobile.ui.theme.JuntaPaper
import dev.junta.firmamobile.ui.theme.cobrePress
import dev.junta.firmamobile.ui.theme.JuntaInk
import java.util.Locale

internal enum class FirmaLanguage(val tag: String, val label: Int) {
    ES("es", R.string.v15_shell_lang_es),
    EN("en", R.string.v15_shell_lang_en),
    CA("ca", R.string.v15_shell_lang_ca),
    GL("gl", R.string.v15_shell_lang_gl),
    EU("eu", R.string.v15_shell_lang_eu),
}

internal fun shellLanguage(locale: Locale) =
    FirmaLanguage.entries.firstOrNull { it.tag == locale.language } ?: FirmaLanguage.ES

@Composable
internal fun ShellDialogs(sheet: ShellSheet?, state: FirmaShellState, controls: ShellControls) {
    val dismiss = { controls.setSheet(null) }
    when (sheet) {
        ShellSheet.Language -> SecureSheet(R.string.v15_shell_language, dismiss) {
            LanguageOptions(state.canChooseLanguage, dismiss)
        }
        ShellSheet.Settings -> SecureSheet(R.string.v15_shell_settings, dismiss) { SettingsOptions(controls) }
        ShellSheet.Legal -> LegalInformationDialog(onDismiss = dismiss)
        ShellSheet.Maintenance -> LocalShellSlots.current?.maintenance?.invoke(dismiss)
        null -> Unit
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SecureSheet(title: Int, dismiss: () -> Unit, content: @Composable () -> Unit) {
    val sheetShape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)
    val body = @Composable {
        FilterObscuredTouches()
        Column(Modifier.fillMaxWidth().padding(horizontal = FirmaChrome.gutter, vertical = 8.dp)) {
            // Keep dismissal outside the scrolling content, even when motion is disabled.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(title), Modifier.weight(1f).semantics { heading() },
                    color = JuntaInk, style = MaterialTheme.typography.headlineSmall,
                )
                TextButton(onClick = dismiss, modifier = Modifier.heightIn(min = FirmaChrome.touch)) {
                    Text(stringResource(R.string.v15_shell_close))
                }
            }
            Column(
                Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) { content() }
        }
    }
    if (LocalReduceMotion.current) {
        Dialog(
            onDismissRequest = dismiss,
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn, usePlatformDefaultWidth = false),
        ) {
            Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.BottomCenter) {
                Surface(
                    shape = sheetShape,
                    color = JuntaPaper,
                    content = body,
                )
            }
        }
    } else {
        ModalBottomSheet(
            onDismissRequest = dismiss,
            shape = sheetShape,
            containerColor = JuntaPaper,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            properties = ModalBottomSheetProperties(securePolicy = SecureFlagPolicy.SecureOn),
        ) {
            body()
        }
    }
}

@Composable
private fun SettingsOptions(controls: ShellControls) {
    val prefs = controls.appearance
    ChoiceGroup {
        SettingOption(R.string.v15_shell_system, prefs.theme == AppTheme.System) {
            controls.selectTheme(AppTheme.System)
        }
        SettingOption(R.string.v15_shell_dark, prefs.theme == AppTheme.Dark) { controls.selectTheme(AppTheme.Dark) }
        SettingOption(R.string.v15_shell_light, prefs.theme == AppTheme.Light) { controls.selectTheme(AppTheme.Light) }
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("shell-motion").cobrePress()
            .background(Firma.surface, MaterialTheme.shapes.medium).toggleable(
            prefs.reduceMotion, role = Role.Switch, onValueChange = controls::toggleMotion,
        ).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.v15_shell_motion), Modifier.weight(1f), color = JuntaInk)
        key(if (LocalReduceMotion.current) prefs.reduceMotion else null) {
            Switch(prefs.reduceMotion, onCheckedChange = null)
        }
    }
    if (controls.saveFailed) {
        Text(stringResource(R.string.v15_shell_save_error), color = MaterialTheme.colorScheme.error)
    }
    if (LocalShellSlots.current?.maintenance != null) {
        TextButton(
            onClick = { controls.setSheet(ShellSheet.Maintenance) },
            modifier = Modifier.heightIn(min = 48.dp).testTag("shell-maintenance"),
        ) { Text(stringResource(R.string.v15_shell_maintenance)) }
    }
    HorizontalDivider(color = Firma.border)
    Text(
        stringResource(R.string.v15_shell_privacy), Modifier.semantics { heading() },
        color = JuntaInk, style = MaterialTheme.typography.titleMedium,
    )
    Text(stringResource(R.string.privacy_copy), color = Firma.secondary, style = MaterialTheme.typography.bodyMedium)
    TextButton(
        onClick = { controls.setSheet(ShellSheet.Legal) },
        modifier = Modifier.heightIn(min = 48.dp).testTag("open-legal-information"),
    ) { Text(stringResource(R.string.legal_information)) }
    dev.junta.firmamobile.ui.certificateReminderSettings()
    Wave17PracticalHelpLink()
    Text(
        stringResource(R.string.legal_version_value, BuildConfig.VERSION_NAME),
        Modifier.testTag("home-version"), color = Firma.muted, style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun LanguageOptions(allowed: Boolean, dismiss: () -> Unit) {
    val current = shellLanguage(effectiveHomeLocale(LocalConfiguration.current))
    val canChange by rememberUpdatedState(allowed)
    val context = LocalContext.current
    var failed by remember { mutableStateOf(false) }
    val choose: (FirmaLanguage?) -> Unit = { language ->
        // A signing request can arrive while the sheet is already on screen.
        if (canChange) {
            failed = !changeLanguage(context, language)
            if (!failed) dismiss()
        }
    }
    if (!allowed) Text(stringResource(R.string.v15_shell_language_blocked), color = Firma.secondary)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ChoiceGroup {
            FirmaLanguage.entries.forEach { language ->
                SettingOption(language.label, current == language, enabled = allowed) { choose(language) }
            }
        }
    } else {
        Text(FirmaLanguage.entries.joinToString(" · ") { it.name }, color = JuntaInk)
        Text(stringResource(R.string.v15_shell_system_locale), color = Firma.secondary)
        TextButton(onClick = { choose(null) }, enabled = allowed, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.v15_shell_open_locale))
        }
    }
    if (failed) Text(stringResource(R.string.v15_shell_locale_error), color = MaterialTheme.colorScheme.error)
}

private fun changeLanguage(context: Context, language: FirmaLanguage?): Boolean = try {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && language != null) {
        val manager = context.getSystemService(LocaleManager::class.java)
        manager?.applicationLocales = LocaleList.forLanguageTags(language.tag)
        manager != null
    } else {
        context.startActivity(Intent(Settings.ACTION_LOCALE_SETTINGS))
        true
    }
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

@Composable
private fun ChoiceGroup(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(Firma.surface, MaterialTheme.shapes.large)
            .padding(4.dp).selectableGroup(),
        content = content,
    )
}

@Composable
private fun SettingOption(label: Int, selected: Boolean, enabled: Boolean = true, action: () -> Unit) {
    val active = selected && enabled
    val fill = if (active) Firma.accentSoft else Firma.surface
    Row(
        Modifier.fillMaxWidth().heightIn(min = FirmaChrome.touch).clip(MaterialTheme.shapes.medium)
            .background(fill).cobrePress(enabled)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = action)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(label), modifier = Modifier.weight(1f),
            color = if (active) Firma.accentText else Firma.secondary,
            style = if (active) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
        )
        key(if (LocalReduceMotion.current) selected else null) {
            RadioButton(selected, onClick = null, enabled = enabled)
        }
    }
}
