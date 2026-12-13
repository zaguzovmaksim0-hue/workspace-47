package dev.junta.firmamobile.padronkit

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Unsigned plain text for one adult resident, for use only where the owner can give authorization.
 * Optional local preparation tool, not parental consent, a power of attorney or a substitute for
 * an already-registered adult's authorization. Never collects ID numbers or a signature.
 * The returned text can be sensitive: do not log, persist or send it automatically.
 */
internal fun ownerConsentDraft(
    owner: String = "",
    resident: String = "",
    address: String = "",
    municipality: String = "",
    date: LocalDate? = null,
): String {
    val holder = field(owner)
    val person = field(resident)
    val place = field(address)
    val city = field(municipality)
    require(date == null || date.year in PADRON_DOCUMENT_YEARS) { "Invalid draft date" }
    val day = date?.format(DATE_FORMAT) ?: "____/____/________"
    return """
        BORRADOR · Autorización para el empadronamiento de una persona adulta
        No sustituye la hoja oficial ni la autorización de otra persona si se exige.
        No firmar en blanco. Confirma con el ayuntamiento qué documentación hace falta.

        Al Ayuntamiento de $city
        Yo, $holder, como persona propietaria de la vivienda situada en $place,
        autorizo a $person, mayor de edad, a empadronarse en ese domicilio,
        donde reside habitualmente. Esta autorización se limita al empadronamiento.

        Fecha: $day
        Firma de la persona propietaria: $BLANK

        ЧЕРНОВИК · Согласие на регистрацию совершеннолетнего по месту жительства
        Перевод для ознакомления. Не заменяет официальный бланк или требуемое согласие другого лица.
        Не подписывайте незаполненный бланк. Уточните в мэрии, какие документы нужны.

        В мэрию: $city
        Я, $holder, собственник жилья по адресу $place,
        разрешаю совершеннолетнему жильцу ($person) зарегистрироваться по этому адресу,
        где он постоянно проживает. Согласие относится только к регистрации по месту жительства.

        Дата: $day
        Подпись собственника ставится в испанской части.
    """.trimIndent()
}

private fun field(raw: String): String {
    require(raw.length <= MAX_FIELD_LENGTH && !UNSAFE_TEXT.containsMatchIn(raw)) { "Invalid draft field" }
    return SPACE_SEPARATOR.replace(raw, " ").trim().ifEmpty { BLANK }
}

private const val MAX_FIELD_LENGTH = 256
private const val BLANK = "________________________"
private val DATE_FORMAT = DateTimeFormatter.ofPattern("dd/MM/uuuu", Locale.ROOT)
private val SPACE_SEPARATOR = Regex("""\p{Zs}""")
private val UNSAFE_TEXT = Regex("""[\p{Cc}\p{Cf}\p{Cs}\p{Zl}\p{Zp}]""")
