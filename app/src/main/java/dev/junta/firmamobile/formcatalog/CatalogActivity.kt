package dev.junta.firmamobile.formcatalog

/** Keep these notices with any displayed or exported extract. No network access is needed. */
internal object FormCatalogSources {
    private const val CREDIT = "Basado en datos de la Agencia Estatal Boletín Oficial del Estado: " +
        "https://www.boe.es · https://www.boe.es/informacion/aviso_legal/index.php"
    private const val ACTIVITY_NOTICE = "$CREDIT\nTexto consolidado de carácter meramente informativo. " +
        "Extracto adaptado: códigos y títulos, sin notas ni tarifas. No es una recomendación fiscal."

    const val CNAE = "CNAE-2009 (no CNAE-2025), RD 475/2007, anexo. Última actualización: 15/01/2025.\n" +
        "https://www.boe.es/buscar/act.php?id=BOE-A-2007-8824&tn=1&p=20250115\n$ACTIVITY_NOTICE"
    const val IAE = "IAE, RDL 1175/1990, anexo I, secciones 1–3. Última actualización: 21/03/2026.\n" +
        "https://www.boe.es/buscar/act.php?id=BOE-A-1990-23930&tn=1&p=20260321\n$ACTIVITY_NOTICE"
    const val POSTAL = "Fuente: INE, CODAUTO/CPRO, nombres reordenados, consulta 12/12/2026. " +
        "https://www.ine.es/daco/daco42/codmun/cod_ccaa_provincia.htm · " +
        "https://creativecommons.org/licenses/by/4.0/\n" +
        "Prefijos postales: https://www.boe.es/buscar/doc.php?id=BOE-A-1984-3487 (10/02/1984), " +
        "https://www.boe.es/buscar/doc.php?id=BOE-A-1995-21835 (04/10/1995).\n$CREDIT"
}

internal enum class ActivityBook(val source: String) {
    CNAE_2009(FormCatalogSources.CNAE),
    IAE_BUSINESS(FormCatalogSources.IAE),
    IAE_PROFESSIONAL(FormCatalogSources.IAE),
    IAE_ARTISTIC(FormCatalogSources.IAE),
}

/** A group, a detailed heading and a merely informative breakdown are not interchangeable. */
internal enum class ActivityLevel { CLASS, GROUP, HEADING, INFORMATIONAL_HEADING }

/** [book] and [code] together identify a row. Codes are strings, not decimals. */
internal data class CatalogActivity(
    val book: ActivityBook,
    val code: String,
    val label: String,
    val level: ActivityLevel,
    val parentLabel: String? = null,
)

internal fun activityRows(): List<CatalogActivity> = buildList {
    for (line in CNAE_2009_ROWS.logicalLines()) {
        add(CatalogActivity(ActivityBook.CNAE_2009, line.substringBefore(' '), line.substringAfter(' '),
            ActivityLevel.CLASS))
    }
    addTariffs(ActivityBook.IAE_BUSINESS, IAE_INDUSTRY_ROWS)
    addTariffs(ActivityBook.IAE_BUSINESS, IAE_SERVICES_ROWS)
    addTariffs(ActivityBook.IAE_PROFESSIONAL, IAE_PROFESSIONAL_ROWS)
    addTariffs(ActivityBook.IAE_ARTISTIC, IAE_ARTISTIC_ROWS)
}

private fun String.logicalLines() = replace("\n ", " ").lineSequence().filter { it.isNotBlank() }

private fun MutableList<CatalogActivity>.addTariffs(book: ActivityBook, text: String) {
    var group: CatalogActivity? = null
    for (line in text.logicalLines()) {
        val code = line.substringBefore(' ').removePrefix("*")
        val label = line.substringAfter(' ')
        if ('.' in code) {
            val parent = checkNotNull(group)
            check(parent.code == code.substringBefore('.'))
            val level = if (line.startsWith('*')) ActivityLevel.INFORMATIONAL_HEADING else ActivityLevel.HEADING
            add(CatalogActivity(book, code, label, level, parent.label))
        } else {
            group = CatalogActivity(book, code, label, ActivityLevel.GROUP)
            add(group)
        }
    }
}
