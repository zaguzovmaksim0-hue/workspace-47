package dev.junta.firmamobile.ui.shell

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.junta.firmamobile.ui.CertificateUiState
import dev.junta.firmamobile.ui.JuntaBackdrop
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaPaper
import dev.junta.firmamobile.ui.theme.juntaFirmaTheme
import java.io.IOException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal enum class ShellSheet { Language, Settings, Maintenance, Legal }

@Composable
internal fun FirmaShell(
    state: FirmaShellState,
    onNavigate: (FirmaTab) -> Unit,
    appearance: AppAppearancePreferences,
    slots: FirmaShellSlots = FirmaShellSlots(),
    content: @Composable () -> Unit,
) {
    // Suppress entry effects until we know whether motion is allowed.
    val preferences by appearance.values.collectAsStateWithLifecycle(AppAppearance(reduceMotion = true))
    val dark = preferences.theme.isDark(isSystemInDarkTheme())
    val expiry = state.expiresAt.takeIf { state.certificate is CertificateUiState.Unlocked }
    val timer = rememberCountdown(expiry)
    RefreshExpiredSession(state, slots, timer)
    val scope = rememberCoroutineScope()
    var saveFailed by remember { mutableStateOf(false) }
    var sheet by rememberSaveable(state.browserVisible) { mutableStateOf<ShellSheet?>(null) }
    val controls = ShellControls(preferences, dark, saveFailed, setSheet = { sheet = it }) { change ->
        scope.launch {
            saveFailed = try {
                appearance.change()
                false
            } catch (_: IOException) {
                true
            }
        }
    }
    CompositionLocalProvider(
        LocalShellSlots provides slots,
        LocalHomeNavigate provides onNavigate,
        LocalCountdown provides timer,
        LocalFavorites provides state.favorites,
    ) {
        ShellTheme(dark, rememberReduceMotion(preferences.reduceMotion)) {
            ShellFrame(state, controls, onNavigate, content)
            if (!state.browserVisible) ShellDialogs(sheet, state, controls)
        }
    }
}

/** Home already has a foreground certificate clock. Other tabs must not report an expired lease as ready. */
@Composable
private fun RefreshExpiredSession(state: FirmaShellState, slots: FirmaShellSlots, timer: State<String?>) {
    val visible = state.certificate as? CertificateUiState.Unlocked ?: return
    if (state.tab == FirmaTab.Home && !state.browserVisible) return
    val refresh by rememberUpdatedState(slots.refreshUnlock)
    LaunchedEffect(visible, timer) {
        snapshotFlow { timer.value }.first { it == null || it == "00:00" }
        refresh?.invoke(visible)
    }
}

internal class ShellControls(
    val appearance: AppAppearance,
    val dark: Boolean,
    val saveFailed: Boolean,
    val setSheet: (ShellSheet?) -> Unit,
    private val save: (suspend AppAppearancePreferences.() -> Unit) -> Unit,
) {
    fun selectTheme(theme: AppTheme) = save { setTheme(theme) }
    fun toggleMotion(reduce: Boolean) = save { setReduceMotion(reduce) }
    fun flipTheme() = selectTheme(if (dark) AppTheme.Light else AppTheme.Dark)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShellTheme(dark: Boolean, reduce: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalReduceMotion provides reduce,
        LocalRippleConfiguration provides if (reduce) null else LocalRippleConfiguration.current,
        LocalHapticFeedback provides if (reduce) QuietHaptics else LocalHapticFeedback.current,
    ) {
        juntaFirmaTheme(darkTheme = dark, dynamicColor = false) {
            // A tab may start with a plain Column instead of a Surface. Give its text a real ink colour.
            CompositionLocalProvider(LocalContentColor provides JuntaInk, content = content)
        }
    }
}

@Composable
private fun ShellFrame(
    state: FirmaShellState,
    controls: ShellControls,
    onNavigate: (FirmaTab) -> Unit,
    content: @Composable () -> Unit,
) {
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    // Never move/recreate the navigation host to hide the chrome. The browser handles its own insets.
    val insets = if (state.browserVisible) Modifier else Modifier.safeDrawingPadding()
    Box(Modifier.fillMaxSize().background(JuntaPaper)) {
        if (!state.browserVisible) {
            JuntaBackdrop(
                modifier = Modifier.matchParentSize(),
                cool = state.tab == FirmaTab.Documents || state.tab == FirmaTab.Assistant,
            )
        }
        Column(Modifier.fillMaxSize().then(insets)) {
            if (!state.browserVisible && !imeVisible) ShellHeader(state, controls)
            Box(Modifier.weight(1f).fillMaxSize().tabArrival(state)) { content() }
            if (state.showDock(imeVisible)) ShellDock(state.tab, onNavigate)
        }
    }
}

private const val TAB_ARRIVAL_MS = 250

// Move the incoming layer only. Never keep a second navigation host (or a stale browser) alive.
@Composable
private fun Modifier.tabArrival(state: FirmaShellState): Modifier {
    if (LocalReduceMotion.current || state.browserVisible || state.operationActive) return this
    val offset = remember { Animatable(0f) }
    var previous by remember { mutableStateOf(state.tab) }
    LaunchedEffect(state.tab) {
        val direction = state.tab.compareTo(previous).coerceIn(-1, 1)
        previous = state.tab
        if (direction != 0) {
            offset.snapTo(direction.toFloat())
            offset.animateTo(0f, tween(TAB_ARRIVAL_MS))
        }
    }
    return graphicsLayer {
        translationX = offset.value * 22.dp.toPx()
    }
}
