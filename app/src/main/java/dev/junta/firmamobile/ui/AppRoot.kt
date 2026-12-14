package dev.junta.firmamobile.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.junta.firmamobile.BuildConfig
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.CertificateRestoreFailure
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.CertificateUnlockRetention
import dev.junta.firmamobile.certificate.CertificateValidityStatus
import dev.junta.firmamobile.certificate.StoredCertificateReference
import dev.junta.firmamobile.history.InMemoryOperationJournal
import dev.junta.firmamobile.ui.history.verificationJournalHome
import dev.junta.firmamobile.ui.shell.CertificateTools
import dev.junta.firmamobile.ui.shell.HomePanel
import dev.junta.firmamobile.ui.shell.HomeStepper
import dev.junta.firmamobile.ui.shell.LocalCountdown
import dev.junta.firmamobile.ui.shell.LocalReduceMotion
import dev.junta.firmamobile.ui.shell.LocalShellSlots
import dev.junta.firmamobile.ui.shell.SavedCertificateShelf
import dev.junta.firmamobile.ui.shell.SessionFooter
import dev.junta.firmamobile.ui.shell.UnlockDraft
import dev.junta.firmamobile.ui.shell.rememberUnlockDraft
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaMutedInk
import dev.junta.firmamobile.ui.theme.JuntaPaper
import dev.junta.firmamobile.ui.theme.JuntaPaperElevated
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.flow.first

private const val STATE_FADE_IN_MILLIS = 260
private const val STATE_FADE_OUT_MILLIS = 120
private const val ISSUER_WEIGHT = 1.2f
private const val EXPIRY_WEIGHT = 0.8f
private val HomeGutter = 16.dp
private const val GLOW_ALPHA = 0.24f

@Suppress("LongParameterList") // The home surface takes independent UI actions and an explicit session owner.
@Composable
fun AppRoot(
    state: CertificateUiState = CertificateUiState.NoCertificate(),
    onSelectCertificate: () -> Unit = {},
    onUnlock: (CharArray, CertificateUnlockRetention) -> Unit = { _, _ -> },
    onRestoreSavedUnlock: (() -> Unit)? = null,
    onLock: () -> Unit = {},
    onForget: () -> Unit = {},
    onContinue: () -> Unit = {},
    verificationJournal: InMemoryOperationJournal = remember { InMemoryOperationJournal() },
    onRefreshVisibleUnlock: (CertificateUiState.Unlocked) -> Unit = {},
    onLeaveCertificateSurface: () -> Unit = {},
) {
    val onLeave by rememberUpdatedState(onLeaveCertificateSurface)
    DisposableEffect(Unit) { onDispose { onLeave() } }
    val snapshot = rememberVisibleCertificateClock(state, onRefreshVisibleUnlock)
    val options = CertificateOptions(onLock = onLock, onSelectCertificate = onSelectCertificate, onForget = onForget)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(JuntaPaper),
    ) {
        JuntaBackdrop(modifier = Modifier.fillMaxSize().testTag("jfm-home-background"))
        BoxWithConstraints(modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
            val viewport = maxHeight
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .testTag("home-scroll"),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = viewport)
                        .padding(horizontal = HomeGutter),
                ) {
                    Spacer(modifier = Modifier.height(8.dp))
                    HomeHeader(state, snapshot)
                    Spacer(modifier = Modifier.height(10.dp))
                    HomePanel(identity = { CertificateReader(state, snapshot) }) {
                        CertificateStrip(state, options)
                        Spacer(Modifier.height(10.dp))
                        CertificateBody(
                            state = state,
                            snapshot = snapshot,
                            actions = CertificateBodyActions(
                                onSelectCertificate, onUnlock, onRestoreSavedUnlock, onContinue,
                            ),
                        )
                        HomeRoutes(state, onContinue, onLock)
                    }
                    if (LocalShellSlots.current == null) {
                        StandaloneHomeTools(state, verificationJournal)
                    } else {
                        SavedCertificateShelf(state)
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }
            }
        }
    }
}

/** An embedded certificate panel without the four-tab shell must not strand the existing tools. */
@Composable
private fun androidx.compose.foundation.layout.ColumnScope.StandaloneHomeTools(
    state: CertificateUiState,
    verificationJournal: InMemoryOperationJournal,
) {
    var legalInformationVisible by rememberSaveable { mutableStateOf(false) }
    if (legalInformationVisible) LegalInformationDialog(onDismiss = { legalInformationVisible = false })
    Spacer(modifier = Modifier.height(12.dp))
    JuntaTileGrid {
        localFileSigningEntry(state is CertificateUiState.Unlocked)
        verificationJournalHome(verificationJournal)
        certificateReminderSettings()
    }
    savedCertificatesSection(state)
    Spacer(modifier = Modifier.height(8.dp))
    Spacer(modifier = Modifier.weight(1f))
    HomeFooter(state = state, onLegalInformation = { legalInformationVisible = true })
}

/** Reuse the foreground date clock and the shell countdown. The session owner alone determines expiry. */
@Composable
private fun rememberVisibleCertificateClock(
    state: CertificateUiState,
    onRefreshVisibleUnlock: (CertificateUiState.Unlocked) -> Unit,
): CertificateClockSnapshot {
    val snapshot = rememberCertificateForegroundClock(state.currentSummary())
    if (state is CertificateUiState.Unlocked) {
        val refresh by rememberUpdatedState(onRefreshVisibleUnlock)
        LaunchedEffect(state, snapshot) { refresh(state) }
        val countdown = LocalCountdown.current
        if (countdown != null) {
            LaunchedEffect(state, countdown) {
                snapshotFlow { countdown.value }.first { it == "00:00" }
                refresh(state)
            }
        }
    }
    return snapshot
}

/** Keep public navigation independent of authentication. A date-only NFC check is not an import. */
@Composable
private fun HomeRoutes(state: CertificateUiState, onContinue: () -> Unit, onLock: () -> Unit) {
    if (state is CertificateUiState.Unlocked) {
        if (LocalShellSlots.current != null) SessionFooter(onLock)
        return
    }
    HorizontalDivider(Modifier.padding(top = 12.dp, bottom = 4.dp), color = Firma.subtle)
    HomeAccessLink(
        label = R.string.browse_without_certificate,
        icon = R.drawable.ic_ui_globe,
        onClick = onContinue,
        modifier = Modifier.testTag("browse-without-certificate"),
    )
    if (state is CertificateUiState.NoCertificate) CertificateTools(state)
}

private const val HOME_HEADER_NARROW_WIDTH_DP = 360
private const val HOME_HEADER_LARGE_FONT_SCALE = 1.5f

@Composable
private fun compactHomeLayout(): Boolean =
    LocalConfiguration.current.screenWidthDp <= HOME_HEADER_NARROW_WIDTH_DP ||
        LocalConfiguration.current.fontScale >= HOME_HEADER_LARGE_FONT_SCALE

/** A single route line in the shell. Standalone readers still supply their own status and heading. */
@Suppress("FunctionNaming") // Compose UI naming convention.
@Composable
private fun HomeHeader(state: CertificateUiState, snapshot: CertificateClockSnapshot) {
    val appName = stringResource(R.string.app_name)
    val (statusRes, led) = homeStatus(state)
    val compact = compactHomeLayout()
    val status: @Composable (Modifier) -> Unit = { modifier ->
        Row(
            modifier = modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FirmaLed(led)
            Spacer(modifier = Modifier.width(9.dp))
            Text(
                text = AnnotatedString(stringResource(statusRes)),
                color = JuntaMutedInk, style = MaterialTheme.typography.bodyLarge, fontSize = 14.5.sp,
                maxLines = if (compact) Int.MAX_VALUE else 1,
            )
        }
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        if (LocalShellSlots.current != null) {
            HomeStepper(state)
            Text(
                stringResource(R.string.unofficial_disclosure),
                modifier = Modifier.padding(top = 6.dp).align(Alignment.CenterHorizontally),
                color = JuntaMutedInk,
                style = MaterialTheme.typography.bodySmall,
            )
            return@Column
        }
        if (compact) {
            HomeBrand(appName, Modifier.fillMaxWidth())
            Spacer(modifier = Modifier.height(8.dp))
            status(Modifier.fillMaxWidth())
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                HomeBrand(appName, Modifier.weight(1f))
                Spacer(modifier = Modifier.width(12.dp))
                status(Modifier)
            }
        }
        state.currentSummary()?.let { summary ->
            val validity = snapshot.validity(summary).status
            if (state !is CertificateUiState.Unlocked || validity != CertificateValidityStatus.VALID) {
                CertificateValidityLabel(validity, Modifier.align(Alignment.End))
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun HomeBrand(appName: String, modifier: Modifier) {
    Column(modifier = modifier) {
        Box(Modifier.testTag("jfm-brand-title").clearAndSetSemantics {
            testTagsAsResourceId = true
            text = AnnotatedString(appName)
            heading()
        }) {
            Text(
                text = AnnotatedString(appName.lowercase(currentLocale())),
                modifier = Modifier.testTag("jfm-brand-rendered"),
                color = JuntaInk,
                style = MaterialTheme.typography.headlineSmall,
                fontSize = 21.sp, letterSpacing = (-0.4).sp,
            )
        }
        Text(
            text = AnnotatedString(stringResource(R.string.unofficial_disclosure)),
            color = JuntaMutedInk, style = MaterialTheme.typography.bodySmall, fontSize = 12.sp,
        )
    }
}

@Composable
private fun CertificateValidityLabel(
    status: CertificateValidityStatus,
    modifier: Modifier = Modifier,
    printed: Boolean = false,
) {
    Text(
        text = AnnotatedString(stringResource(status.labelRes())),
        color = when {
            printed -> Firma.cardInk
            status == CertificateValidityStatus.EXPIRED -> MaterialTheme.colorScheme.error
            else -> JuntaMutedInk
        },
        style = MaterialTheme.typography.bodySmall,
        modifier = modifier
            .testTag("certificate-validity-status")
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

private fun CertificateUiState.currentSummary(): CertificateSummary? = when (this) {
    is CertificateUiState.Locked -> summary
    is CertificateUiState.Unlocking -> summary
    is CertificateUiState.Unlocked -> summary
    else -> null
}

@Composable
internal fun homeStatus(state: CertificateUiState): Pair<Int, FirmaLedState> {
    val keySelected = LocalSavedCertificates.current?.state?.activeKey != null
    return when (state) {
        CertificateUiState.LoadingReference -> R.string.home_status_loading to FirmaLedState.BUSY
        is CertificateUiState.NoCertificate -> when {
            state.error != null -> R.string.home_status_none to FirmaLedState.ALERT
            keySelected -> R.string.home_status_locked to FirmaLedState.OFF
            else -> R.string.home_status_none to FirmaLedState.OFF
        }
        is CertificateUiState.Locked ->
            R.string.home_status_locked to if (state.error != null) FirmaLedState.ALERT else FirmaLedState.OFF
        is CertificateUiState.Unlocking -> R.string.home_status_unlocking to FirmaLedState.BUSY
        is CertificateUiState.Unlocked -> R.string.home_status_ready to FirmaLedState.ON
    }
}

/** The reader with whatever is inserted: the printed card, a protected card or the empty outline. */
@Suppress("FunctionNaming") // Compose UI naming convention.
@Composable
private fun CertificateReader(state: CertificateUiState, snapshot: CertificateClockSnapshot) {
    val selectedKey = LocalSavedCertificates.current?.state?.activeKey?.signingKey
    val inserted = state.insertedKey(selectedAlias = selectedKey?.alias)
    FirmaCardReader(insertedKey = inserted, modifier = Modifier.testTag("jfm-certificate-card")) {
        when (state) {
            CertificateUiState.LoadingReference -> FirmaGhostCard(text = null)
            is CertificateUiState.NoCertificate -> if (selectedKey != null) {
                ProtectedCard(copy = stringResource(R.string.saved_keystore_locked))
            } else if (state.error == null) {
                HomeImportGuide()
            } else {
                FirmaGhostCard(text = stringResource(R.string.certificate_copy))
            }
            is CertificateUiState.Locked -> state.summary?.let { SummaryCard(it, locked = true, snapshot = snapshot) }
                ?: ProtectedCard(copy = stringResource(R.string.certificate_status_locked_copy))
            is CertificateUiState.Unlocking -> state.summary?.let {
                SummaryCard(it, locked = true, snapshot = snapshot)
            } ?: ProtectedCard(copy = stringResource(R.string.certificate_status_unlocking_copy))
            is CertificateUiState.Unlocked -> SummaryCard(state.summary, locked = false, snapshot = snapshot)
        }
    }
}

/** What is in the reader; a new value plays the insert animation once. */
private fun CertificateUiState.insertedKey(selectedAlias: Any?): Any? = when (this) {
    CertificateUiState.LoadingReference -> null
    is CertificateUiState.NoCertificate -> selectedAlias
    is CertificateUiState.Locked -> reference.uri
    is CertificateUiState.Unlocking -> reference.uri
    is CertificateUiState.Unlocked -> reference.uri
}

/** Holder, issuer and expiry printed on the card; each field reads as its full sentence. */
@Suppress("FunctionNaming") // Compose UI naming convention.
@Composable
private fun SummaryCard(summary: CertificateSummary, locked: Boolean, snapshot: CertificateClockSnapshot) {
    val locale = currentLocale()
    val zone = snapshot.zone
    val owner = certificateDisplayNameText(summary.ownerName)
    val issuer = certificateDisplayNameText(summary.issuerName)
    val validity = snapshot.validity(summary).status
    val printedStatus = LocalShellSlots.current != null && (locked || validity != CertificateValidityStatus.VALID)
    FirmaCard(
        locked = locked,
        caption = if (printedStatus) {
            { CertificateValidityLabel(validity, printed = true) }
        } else null,
    ) {
        FirmaCardField(
            label = stringResource(R.string.card_holder_label),
            value = owner.uppercase(locale),
            spoken = stringResource(R.string.certificate_owner, owner),
            mono = true,
            maxLines = 2,
        )
        Spacer(modifier = Modifier.height(10.dp))
        val issuerField: @Composable (Modifier) -> Unit = { modifier ->
            FirmaCardField(
                label = stringResource(R.string.card_issuer_label),
                value = issuer,
                spoken = stringResource(R.string.certificate_issuer, issuer),
                modifier = modifier,
                maxLines = 2,
            )
        }
        val expiryField: @Composable (Modifier) -> Unit = { modifier ->
            FirmaCardField(
                label = stringResource(R.string.card_valid_until_label),
                value = CARD_EXPIRY.withZone(zone).format(summary.validUntil),
                spoken = stringResource(
                    R.string.certificate_validity,
                    ISO_DATE.withZone(zone).format(summary.validFrom),
                    ISO_DATE.withZone(zone).format(summary.validUntil),
                ),
                modifier = modifier,
                mono = true,
            )
        }
        if (compactHomeLayout()) {
            issuerField(Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            expiryField(Modifier.fillMaxWidth())
        } else {
            Row {
                issuerField(Modifier.weight(ISSUER_WEIGHT))
                Spacer(Modifier.width(12.dp))
                expiryField(Modifier.weight(EXPIRY_WEIGHT))
            }
        }
    }
}

/** A card whose contents stay unreadable until the password opens it. */
@Suppress("FunctionNaming") // Compose UI naming convention.
@Composable
private fun ProtectedCard(copy: String) {
    FirmaCard(locked = true) {
        Text(
            text = stringResource(R.string.certificate_status_locked_title),
            color = Firma.cardInk,
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = copy,
            color = Firma.cardMuted,
            style = MaterialTheme.typography.bodySmall,
            fontSize = 13.5.sp,
            lineHeight = 19.sp,
        )
    }
}

/** In the shell, let the date and detail action take the place of the redundant active label. */
@Composable
private fun CertificateStrip(state: CertificateUiState, options: CertificateOptions) {
    val health = LocalShellSlots.current?.certificateHealth
    val pending = state is CertificateUiState.Locked && state.revocationPending
    val canChange = !pending && state.offersCertificateOptions()
    if (health == null || state.currentSummary() == null || !canChange) {
        CertificatePlate(state, options)
        if (state !is CertificateUiState.NoCertificate) CertificateTools(state)
        return
    }
    val controls = @Composable {
        val description = stringResource(R.string.home_eject_description)
        TextButton(
            onClick = options.onSelectCertificate,
            modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = description },
        ) {
            val locale = currentLocale()
            Text(stringResource(R.string.home_eject).replaceFirstChar { it.titlecase(locale) })
        }
        CertificateOptionsMenu(state, options)
    }
    val strip = Modifier.fillMaxWidth().padding(top = 6.dp).testTag("v15-card-actions")
    if (compactHomeLayout()) {
        Column(strip, horizontalAlignment = Alignment.End) {
            health(state)
            Row(verticalAlignment = Alignment.CenterVertically) { controls() }
        }
    } else {
        Row(strip, verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { health(state) }
            controls()
        }
    }
}

/**
 * The strip under the reader: the inserted file's name, the eject key and the options key.
 * The name is printed alone but announced as "Certificate selected: name".
 */
@Suppress("FunctionNaming") // Compose UI naming convention.
@Composable
private fun CertificatePlate(state: CertificateUiState, options: CertificateOptions) {
    val selectedKey = LocalSavedCertificates.current?.state?.activeKey?.signingKey
    val source = if (state is CertificateUiState.NoCertificate) selectedKey?.displayName
        else state.activeReference()?.displayName
    val name = source?.let { certificateDisplayNameText(it) } ?: return
    val plateLabel = if (state.currentSummary()?.ownerName?.isNotBlank() == true) {
        stringResource(R.string.home_active_certificate)
    } else name
    val spoken = if (plateLabel != name) plateLabel else stringResource(R.string.certificate_selected, name)
    val label: @Composable (Modifier) -> Unit = { modifier ->
        Box(
            modifier = modifier
                .then(
                    if (state is CertificateUiState.NoCertificate) {
                        Modifier.testTag("selected-keystore-certificate")
                    } else {
                        Modifier
                    },
                )
                .clearAndSetSemantics { text = AnnotatedString(spoken) },
        ) {
            Text(
                text = plateLabel,
                color = JuntaMutedInk,
                style = firmaMono(13.sp),
                maxLines = if (plateLabel == name) 1 else Int.MAX_VALUE,
                overflow = if (plateLabel == name) TextOverflow.MiddleEllipsis else TextOverflow.Ellipsis,
            )
        }
    }
    val controls: @Composable () -> Unit = {
        EjectKey(onClick = options.onSelectCertificate)
        CertificateOptionsMenu(state, options)
    }
    val strip = Modifier.fillMaxWidth().padding(top = 6.dp, start = 2.dp).heightIn(min = 48.dp)
    if (state.offersCertificateOptions() && compactHomeLayout()) {
        // The year and extension can disappear when a narrow strip also has to fit both keys.
        Column(modifier = strip, horizontalAlignment = Alignment.End) {
            label(Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) { controls() }
        }
    } else {
        Row(modifier = strip, verticalAlignment = Alignment.CenterVertically) {
            label(Modifier.weight(1f))
            if (state.offersCertificateOptions()) {
                Spacer(modifier = Modifier.width(10.dp))
                controls()
            }
        }
    }
}

/** "Eject": a light pill key that swaps the inserted certificate for another file. */
@Suppress("FunctionNaming") // Compose UI naming convention.
@Composable
private fun EjectKey(onClick: () -> Unit) {
    val description = stringResource(R.string.home_eject_description)
    FirmaCompactKey(
        onClick = onClick,
        style = FirmaKeyStyle.LIGHT,
        shape = CircleShape,
        faceModifier = Modifier.heightIn(min = 34.dp),
        modifier = Modifier.semantics { contentDescription = description },
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 15.dp).clearAndSetSemantics {},
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_ui_eject),
                contentDescription = null,
                tint = Firma.keyLightInk,
                modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.home_eject),
                color = Firma.keyLightInk,
                style = MaterialTheme.typography.labelLarge,
                fontSize = 14.5.sp,
            )
        }
    }
}

/** Header menu actions; destructive and secondary choices live here instead of extra buttons. */
private class CertificateOptions(
    val onLock: () -> Unit,
    val onSelectCertificate: () -> Unit,
    val onForget: () -> Unit,
)

private fun CertificateUiState.offersCertificateOptions(): Boolean =
    this is CertificateUiState.Unlocked || (this is CertificateUiState.Locked && choices.isEmpty())

@Suppress("FunctionNaming") // Compose UI naming convention.
@Composable
private fun CertificateOptionsMenu(state: CertificateUiState, options: CertificateOptions) {
    var expanded by remember(state::class) { mutableStateOf(false) }
    val description = stringResource(R.string.certificate_options)
    Box {
        IconButton(onClick = { expanded = true }, modifier = Modifier.size(48.dp)) {
            Icon(
                painter = painterResource(R.drawable.ic_browser_more),
                contentDescription = description,
                tint = JuntaInk,
                modifier = Modifier.size(20.dp),
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = JuntaFieldShape,
            containerColor = JuntaPaperElevated,
        ) {
            if (state is CertificateUiState.Unlocked) {
                CertificateMenuItem(R.string.lock_certificate, R.drawable.ic_ui_lock, JuntaTone.VIOLET) {
                    expanded = false
                    options.onLock()
                }
            }
            CertificateMenuItem(R.string.choose_another_certificate, R.drawable.ic_ui_document, JuntaTone.SKY) {
                expanded = false
                options.onSelectCertificate()
            }
            CertificateMenuItem(R.string.forget_certificate, R.drawable.ic_ui_delete, JuntaTone.CORAL) {
                expanded = false
                options.onForget()
            }
        }
    }
}

@Suppress("FunctionNaming") // Compose UI naming convention.
@Composable
private fun CertificateMenuItem(
    @StringRes text: Int,
    @DrawableRes iconRes: Int,
    tone: JuntaTone,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = {
            Text(
                text = stringResource(text),
                color = if (tone == JuntaTone.CORAL) MaterialTheme.colorScheme.error else JuntaInk,
                style = MaterialTheme.typography.bodyLarge,
            )
        },
        leadingIcon = { JuntaIconBubble(iconRes = iconRes, tone = tone, size = 32.dp, iconSize = 17.dp) },
        onClick = onClick,
    )
}

private class CertificateBodyActions(
    val onSelectCertificate: () -> Unit,
    val onUnlock: (CharArray, CertificateUnlockRetention) -> Unit,
    val onRestoreSavedUnlock: (() -> Unit)?,
    val onContinue: () -> Unit,
)

private fun CertificateUiState.activeReference(): StoredCertificateReference? = when (this) {
    is CertificateUiState.Locked -> reference
    is CertificateUiState.Unlocking -> reference
    is CertificateUiState.Unlocked -> reference
    else -> null
}

/** What the device asks for next: select, unlock, wait or continue. */
@Suppress("FunctionNaming") // Compose UI naming convention.
@Composable
private fun CertificateBody(
    state: CertificateUiState,
    snapshot: CertificateClockSnapshot,
    actions: CertificateBodyActions,
) {
    val retention = rememberCertificateUnlockRetention(
        reference = state.activeReference(),
        clearOwner = state is CertificateUiState.NoCertificate,
    )
    val reduce = LocalReduceMotion.current
    AnimatedContent(
        targetState = state,
        contentKey = { it::class },
        transitionSpec = {
            fadeIn(if (reduce) snap() else tween(durationMillis = STATE_FADE_IN_MILLIS))
                .togetherWith(fadeOut(if (reduce) snap() else tween(durationMillis = STATE_FADE_OUT_MILLIS)))
                .using(if (reduce) null else SizeTransform(clip = false))
        },
        label = "certificate-state",
    ) { current ->
        Column(modifier = Modifier.fillMaxWidth()) {
            when (current) {
                CertificateUiState.LoadingReference -> LoadingCertificate()
                is CertificateUiState.NoCertificate -> NoCertificate(current, actions.onSelectCertificate)
                is CertificateUiState.Locked -> if (current.choices.isNotEmpty()) {
                    certificateEntryChooser(current)
                } else {
                    val active = state is CertificateUiState.Locked && state.choices.isEmpty() &&
                        state.reference.uri == current.reference.uri &&
                        state.reference.selectedCertificateSha256 == current.reference.selectedCertificateSha256
                    LockedCertificate(current, snapshot, actions, retention, active)
                }
                is CertificateUiState.Unlocking ->
                    if (reduce) Text(stringResource(R.string.certificate_unlocking), color = JuntaInk)
                    else FirmaBusyDisplay(text = stringResource(R.string.certificate_unlocking))
                is CertificateUiState.Unlocked -> UnlockedCertificate(current, snapshot, actions.onContinue)
            }
        }
    }
}

@Suppress("FunctionNaming") // Compose UI naming convention.
@Composable
private fun LoadingCertificate() {
    Row(
        modifier = Modifier.heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FirmaLed(FirmaLedState.BUSY)
        Spacer(modifier = Modifier.width(10.dp))
        Text(text = stringResource(R.string.certificate_loading), color = JuntaMutedInk)
    }
}

@Suppress("FunctionNaming") // Compose UI naming convention.
@Composable
private fun NoCertificate(state: CertificateUiState.NoCertificate, onSelectCertificate: () -> Unit) {
    state.error?.let { CertificateError(it) }
    JuntaMainKey(
        text = stringResource(R.string.select_certificate),
        onClick = onSelectCertificate,
        trailingIconRes = R.drawable.ic_ui_add,
    )
}

@Suppress("FunctionNaming") // Compose UI naming convention.
@Composable
private fun LockedCertificate(
    state: CertificateUiState.Locked,
    snapshot: CertificateClockSnapshot,
    actions: CertificateBodyActions,
    selectedRetention: MutableState<CertificateUnlockRetention>,
    active: Boolean,
) {
    state.error?.let { CertificateError(it) }
    state.summary?.let {
        CertificateExpirationNotice(it, snapshot, modifier = Modifier.padding(bottom = 14.dp))
    }
    val enabled = active && !state.revocationPending
    val draft = rememberUnlockDraft(state.reference, enabled)
    if (state.revocationPending) {
        Text(
            stringResource(R.string.certificate_revoking),
            color = JuntaMutedInk,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        Spacer(modifier = Modifier.height(10.dp))
    }
    if (draft.reviewing) {
        ReviewRetention(draft, selectedRetention, enabled, actions.onUnlock)
    } else {
        PasswordStage(draft, enabled)
        SavedCertificateUnlockAction(actions.onRestoreSavedUnlock, enabled)
        state.restoreFailure?.let { failure -> SavedUnlockRecoveryNote(failure) }
    }
}

@Composable
private fun PasswordStage(draft: UnlockDraft, enabled: Boolean) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val advance = {
        if (enabled && draft.input.text.isNotEmpty()) {
            focus.clearFocus(force = true)
            keyboard?.hide()
            draft.review()
        }
    }
    val label = stringResource(R.string.certificate_password)
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val canAdvance = enabled && draft.input.text.isNotEmpty()
    Text(
        label,
        modifier = Modifier.padding(start = 4.dp, bottom = 8.dp).clearAndSetSemantics {},
        color = JuntaInk,
        style = MaterialTheme.typography.titleSmall,
    )
    Row(modifier = passwordFrame(focused), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            CertificatePasswordField(draft.input, draft.revealed, enabled, interaction, advance)
        }
        PasswordVisibilityToggle(draft.revealed, enabled) { draft.revealed = !draft.revealed }
        Spacer(Modifier.width(4.dp))
        IconButton(
            onClick = advance,
            enabled = canAdvance,
            modifier = Modifier.size(48.dp)
                .background(if (canAdvance) Firma.keyOrange else Firma.elevated, CircleShape)
                .testTag("certificate-password-next"),
        ) {
            Icon(
                painterResource(R.drawable.ic_ui_arrow_forward),
                stringResource(R.string.v15_shell_next),
                tint = if (canAdvance) Firma.keyOrangeInk else Firma.secondary,
            )
        }
    }
}

@Composable
private fun ReviewRetention(
    draft: UnlockDraft,
    selected: MutableState<CertificateUnlockRetention>,
    enabled: Boolean,
    onUnlock: (CharArray, CertificateUnlockRetention) -> Unit,
) {
    var retention by selected
    BackHandler(onBack = draft::edit)
    TextButton(
        onClick = draft::edit,
        modifier = Modifier.heightIn(min = 48.dp).testTag("certificate-password-back"),
    ) {
        Icon(painterResource(R.drawable.ic_ui_arrow_back), null)
        Text(stringResource(R.string.v15_shell_back))
    }
    // Instantiating the track already at the selected position bypasses its spring when motion is off.
    key(if (LocalReduceMotion.current) retention else null) {
        CertificateUnlockRetentionSelector(retention, enabled) { retention = it }
    }
    if (retention == CertificateUnlockRetention.ONE_DAY) {
        Text(
            stringResource(R.string.v15_shell_long_access),
            modifier = Modifier.padding(top = 8.dp).testTag("certificate-access-warning")
                .semantics { liveRegion = LiveRegionMode.Polite },
            color = JuntaInk,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    Spacer(Modifier.height(12.dp))
    JuntaMainKey(
        text = stringResource(R.string.unlock_certificate),
        onClick = {
            if (enabled) draft.takePassword()?.let { password -> onUnlock(password, retention) }
        },
        trailingIconRes = R.drawable.ic_ui_arrow_forward,
        enabled = enabled && draft.reviewing,
    )
}

@Composable
internal fun SavedUnlockRecoveryNote(failure: CertificateRestoreFailure) {
    val message = when (failure) {
        CertificateRestoreFailure.UserCancelled -> R.string.wave15_unlock_cancelled
        CertificateRestoreFailure.TemporarilyUnavailable -> R.string.wave16_unlock_temporarily_unavailable
        CertificateRestoreFailure.ExpiredOrMissing -> R.string.wave16_unlock_expired_or_missing
        CertificateRestoreFailure.ReauthenticationRequired -> R.string.wave16_unlock_reauthentication_required
        CertificateRestoreFailure.GenericFailure -> R.string.wave16_unlock_generic_failure
    }
    Text(
        stringResource(message),
        color = JuntaMutedInk,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(top = 8.dp)
            .testTag("saved-unlock-recovery-note")
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** The eye and the next step are independent 48dp siblings, never nested in the editable node. */
@Composable
private fun PasswordVisibilityToggle(revealed: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    val label = stringResource(
        if (revealed) R.string.wave15_hide_certificate_password else R.string.wave15_show_certificate_password,
    )
    IconButton(
        onClick = onToggle,
        enabled = enabled,
        modifier = Modifier.size(48.dp).testTag("certificate-password-visibility")
            .semantics { text = AnnotatedString(label) },
    ) {
        Icon(
            painterResource(if (revealed) R.drawable.ic_ui_home_hide else R.drawable.ic_ui_home_show),
            contentDescription = null,
            tint = if (revealed && enabled) Firma.accentText else JuntaMutedInk,
        )
    }
}

@Composable
private fun passwordFrame(focused: Boolean): Modifier {
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp)
    val ring = Firma.accent
    val showGlow = focused && !LocalReduceMotion.current
    return Modifier.fillMaxWidth().testTag("home-password-frame")
        .background(Firma.recess, shape)
        .border(1.dp, if (focused) ring else Firma.control, shape)
        .firmaFocusRing(shape, ring, visible = focused, gap = 2.dp)
        .firmaFocusRing(shape, ring.copy(alpha = GLOW_ALPHA), visible = showGlow, gap = 4.dp)
        .padding(6.dp)
}

/** Only the secure field handles input; the cleartext value is never mirrored into a Compose label. */
@Composable
private fun CertificatePasswordField(
    passwordState: TextFieldState,
    revealed: Boolean,
    enabled: Boolean,
    interaction: MutableInteractionSource,
    onDone: () -> Unit,
) {
    val label = stringResource(R.string.certificate_password)
    BasicSecureTextField(
        enabled = enabled,
        state = passwordState,
        textObfuscationMode = if (revealed) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
        textStyle = TextStyle(color = JuntaInk, fontSize = 18.sp, letterSpacing = 1.5.sp),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        onKeyboardAction = { onDone() },
        interactionSource = interaction,
        cursorBrush = SolidColor(Firma.accent),
        decorator = { field ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_ui_lock),
                    contentDescription = null,
                    tint = JuntaMutedInk,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) { field() }
            }
        },
    )
}

@Suppress("FunctionNaming") // Compose UI naming convention.
@Composable
private fun CertificatePasswordField(
    passwordState: TextFieldState,
    revealed: Boolean,
    enabled: Boolean,
    onDone: () -> Unit,
) {
    val label = stringResource(R.string.certificate_password)
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val ring = Firma.accent
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(25.dp)
    val showGlow = focused && !LocalReduceMotion.current
    BasicSecureTextField(
        enabled = enabled,
        state = passwordState,
        textObfuscationMode = if (revealed) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = label },
        textStyle = TextStyle(color = JuntaInk, fontSize = 18.sp, letterSpacing = 1.5.sp),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        onKeyboardAction = { onDone() },
        interactionSource = interaction,
        cursorBrush = SolidColor(ring),
        decorator = { field ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 58.dp)
                    .background(Firma.recess, shape)
                    .border(1.dp, if (focused) ring else Firma.control, shape)
                    .firmaFocusRing(shape, ring, visible = focused, gap = 2.dp)
                    .firmaFocusRing(shape, ring.copy(alpha = GLOW_ALPHA), visible = showGlow, gap = 4.dp)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_ui_lock),
                    contentDescription = null,
                    tint = JuntaMutedInk,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(12.dp))
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (passwordState.text.isEmpty()) {
                        Text(
                            text = label,
                            color = JuntaMutedInk,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.clearAndSetSemantics {},
                        )
                    }
                    field()
                }
            }
        },
    )
}

@Suppress("FunctionNaming") // Compose UI naming convention.
@Composable
private fun UnlockedCertificate(
    state: CertificateUiState.Unlocked,
    snapshot: CertificateClockSnapshot,
    onContinue: () -> Unit,
) {
    if (LocalShellSlots.current?.certificateHealth == null) {
        HomeValidity(state, snapshot)
    }
    CertificateExpirationNotice(
        summary = state.summary,
        snapshot = snapshot,
        modifier = Modifier.padding(top = 12.dp),
    )
    Spacer(modifier = Modifier.height(10.dp))
    JuntaMainKey(
        text = stringResource(R.string.home_open_portals),
        onClick = onContinue,
        modifier = Modifier.testTag("home-open-portals"),
        trailingIconRes = R.drawable.ic_ui_arrow_forward,
    )
}

@Composable
private fun HomeValidity(state: CertificateUiState.Unlocked, snapshot: CertificateClockSnapshot) {
    var expanded by remember(state.reference.uri, state.reference.selectedCertificateSha256) { mutableStateOf(false) }
    val validity = snapshot.validity(state.summary)
    val eligible = compactValidityEligible(validity.status, validity.daysRemaining)
    FirmaValidityDisplay(
        summary = state.summary,
        snapshot = snapshot,
        options = ValidityDisplayOptions(
            mode = if (eligible && !expanded) ValidityDisplayMode.COMPACT else ValidityDisplayMode.EXPANDED,
            onToggle = if (eligible) { { expanded = !expanded } } else null,
            home = true,
        ),
    )
}

/** Session or privacy reminder on the left, legal information and the version on the right. */
@Suppress("FunctionNaming") // Compose UI naming convention.
@Composable
private fun HomeFooter(state: CertificateUiState, onLegalInformation: () -> Unit) {
    val version = BuildConfig.VERSION_NAME
    val versionSpoken = stringResource(R.string.legal_version_value, version)
    Column(modifier = Modifier.fillMaxWidth()) {
        FirmaDivider()
        Spacer(modifier = Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.Top) {
            Text(
                text = stringResource(
                    if (state is CertificateUiState.Unlocked) {
                        R.string.certificate_status_unlocked_copy
                    } else {
                        R.string.privacy_copy
                    },
                ),
                modifier = Modifier.weight(1f).padding(top = 12.dp),
                color = JuntaMutedInk,
                style = MaterialTheme.typography.bodySmall,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            )
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                Box(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button, onClick = onLegalInformation)
                        .padding(start = 8.dp)
                        .testTag("open-legal-information"),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Text(
                        text = stringResource(R.string.legal_information),
                        color = JuntaInk,
                        style = MaterialTheme.typography.labelLarge,
                        fontSize = 14.sp,
                    )
                }
                Wave17PracticalHelpLink()
                Text(
                    text = "v$version",
                    color = JuntaMutedInk,
                    style = firmaMono(13.sp),
                    modifier = Modifier.testTag("home-version")
                        .clearAndSetSemantics { text = AnnotatedString(versionSpoken) },
                )
            }
        }
    }
}

/** Errors light the red LED next to a sentence that is announced at once. */
@Suppress("FunctionNaming") // Compose UI naming convention.
@Composable
private fun CertificateError(error: CertificateUiError) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .firmaBodyRecess(JuntaFieldShape, depth = 3.dp)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        FirmaLed(FirmaLedState.ALERT, modifier = Modifier.padding(top = 6.dp))
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = error.message(),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
            )
            Text(
                text = stringResource(error.homeRecoveryStep()),
                modifier = Modifier.padding(top = 4.dp),
                color = JuntaInk,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
    Spacer(modifier = Modifier.height(14.dp))
}

@Composable
private fun CertificateUiError.message(): String = stringResource(
    when (this) {
        CertificateUiError.PASSWORD_INVALID_OR_FILE -> R.string.error_password_or_file
        CertificateUiError.INVALID_PASSWORD -> R.string.error_invalid_password
        CertificateUiError.INVALID_PKCS12_FILE -> R.string.error_invalid_pkcs12_file
        CertificateUiError.UNSUPPORTED_PKCS12_ENCRYPTION -> R.string.error_unsupported_pkcs12_encryption
        CertificateUiError.FILE_TOO_LARGE -> R.string.error_file_too_large
        CertificateUiError.PRIVATE_KEY_MISSING -> R.string.error_private_key_missing
        CertificateUiError.MULTIPLE_PRIVATE_KEYS -> R.string.error_multiple_private_keys
        CertificateUiError.CERTIFICATE_NOT_X509 -> R.string.error_certificate_not_x509
        CertificateUiError.UNSUPPORTED_KEY_TYPE -> R.string.error_unsupported_key_type
        CertificateUiError.CERTIFICATE_EXPIRED -> R.string.error_certificate_expired
        CertificateUiError.CERTIFICATE_NOT_YET_VALID -> R.string.error_certificate_not_yet_valid
        CertificateUiError.KEY_USAGE_NOT_PERMITTED -> R.string.error_key_usage
        CertificateUiError.KEY_CERTIFICATE_MISMATCH -> R.string.error_key_mismatch
        CertificateUiError.UNSUPPORTED_FILE -> R.string.error_unsupported_file
        CertificateUiError.DOCUMENT_UNAVAILABLE -> R.string.error_document_unavailable
        CertificateUiError.PERMISSION_DENIED -> R.string.error_permission_denied
        CertificateUiError.CATALOG_FULL -> R.string.error_catalog_full
        CertificateUiError.ALREADY_SAVED -> R.string.error_already_saved
        CertificateUiError.STORAGE_FAILURE -> R.string.error_storage
        CertificateUiError.CERTIFICATE_NOT_SELECTED -> R.string.error_not_selected
        CertificateUiError.CERTIFICATE_NOT_USABLE -> R.string.error_not_usable
    },
)

@Composable
private fun currentLocale(): Locale = effectiveHomeLocale(LocalConfiguration.current)

private val ISO_DATE: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE
private val CARD_EXPIRY: DateTimeFormatter = DateTimeFormatter.ofPattern("MM/yy", Locale.ROOT)
