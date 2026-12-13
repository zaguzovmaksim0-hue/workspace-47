package dev.junta.firmamobile.ui

import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.core.os.ConfigurationCompat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val HomeLanguages = setOf("es", "en", "ca", "eu", "gl")
private val MonthTrailingPunctuation = Regex("""(?<=\p{L})\p{P}+(?= )""")

internal fun effectiveHomeLocale(locales: List<Locale>): Locale =
    locales.firstOrNull { it.language in HomeLanguages } ?: Locale.forLanguageTag("es-ES")

internal fun effectiveHomeLocale(configuration: Configuration): Locale {
    val locales = ConfigurationCompat.getLocales(configuration)
    return effectiveHomeLocale((0 until locales.size()).mapNotNull { locales[it] })
}

internal fun homeExpiryDate(instant: Instant, zone: ZoneId, locale: Locale): String =
    DateTimeFormatter.ofPattern("d MMM uuuu", locale).withZone(zone).format(instant)
        .replace(MonthTrailingPunctuation, "")

/** A radar date is already a Madrid calendar date. Formatting must not shift it to the device zone. */
internal fun renewalDate(date: LocalDate, locale: Locale): String =
    date.format(DateTimeFormatter.ofPattern("d MMM uuuu", locale)).replace(MonthTrailingPunctuation, "")

internal fun homeMonthLabel(instant: Instant, zone: ZoneId, locale: Locale): String =
    DateTimeFormatter.ofPattern("LLL yy", locale).withZone(zone).format(instant)
        .replace(MonthTrailingPunctuation, "").lowercase(locale)

internal class HomeLocalePresentation(val locale: Locale, private val context: Context) {
    fun text(id: Int, vararg args: Any): String = context.getString(id, *args)

    fun quantity(id: Int, count: Int, vararg args: Any): String =
        context.resources.getQuantityString(id, count, *args)
}

@Composable
internal fun rememberHomeLocalePresentation(): HomeLocalePresentation {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val locale = effectiveHomeLocale(configuration)
    return remember(context, configuration, locale) {
        HomeLocalePresentation(
            locale,
            context.createConfigurationContext(Configuration(configuration).apply { setLocale(locale) }),
        )
    }
}
