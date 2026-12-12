package dev.junta.firmamobile.arraigoforms

import java.time.LocalDate

/** Plain text only. No network, file access, signature, submission or automatic translation. */
internal data class ArraigoFile(
    val route: Route,
    val addressee: String,
    val file: String,
    val applicant: String,
    val identity: String,
    val notifications: String,
    val place: String,
    val filed: LocalDate,
    val drafted: LocalDate,
) {
    init {
        listOf(addressee, file, applicant, identity, notifications, place).forEach { validateLine(it) }
        require(filed <= drafted)
    }

    override fun toString() = "ArraigoFile(redacted)"
}

/** Caller supplies both texts. No unsupervised translation of statements to an authority. */
internal class DraftText(val spanish: String, val russian: String) {
    init {
        validateLine(spanish, MAX_STATEMENT)
        validateLine(russian, MAX_STATEMENT)
    }
}

internal sealed interface Submission {
    class Correction(val notified: LocalDate, val statement: DraftText, val documents: List<String>) : Submission
    class Observations(val statement: DraftText, val documents: List<String>) : Submission
    object SilenceCertificate : Submission
    class WithdrawThisApplication(val confirmedFile: String) : Submission
}

internal class ArraigoDraft(val spanish: String, val russian: String)

private const val MAX_FIELD = 512
private const val MAX_STATEMENT = 8_192
private const val MAX_ATTACHMENTS = 64

private fun validateLine(value: String, limit: Int = MAX_FIELD) {
    require(value.length in 1..limit && value.isNotBlank())
    require(value.codePoints().noneMatch { point ->
        when (Character.getType(point)) {
            Character.CONTROL.toInt(), Character.FORMAT.toInt(), Character.SURROGATE.toInt(),
            Character.LINE_SEPARATOR.toInt(), Character.PARAGRAPH_SEPARATOR.toInt() -> true
            else -> false
        }
    })
}

/**
 * Ley 39/2015 arts. 24.4, 66, 68, 76 and 94: https://www.boe.es/eli/es/l/2015/10/01/39/con
 * For the applicant's own identified arraigo proceeding only. Not a substitute for a required model,
 * procedural review, notices or checking deadlines. The Russian rendering is for comprehension.
 */
internal fun draftArraigo(case: ArraigoFile, request: Submission): ArraigoDraft {
    val body = when (request) {
        is Submission.Correction -> {
            require(request.notified in case.filed..case.drafted)
            request.correction()
        }
        is Submission.Observations -> request.observations()
        Submission.SilenceCertificate -> silence()
        is Submission.WithdrawThisApplication -> {
            require(request.confirmedFile == case.file)
            withdrawal()
        }
    }
    return ArraigoDraft(
        spanish = """
            BORRADOR · Revise el modelo exigido y los plazos antes de firmar.
            A: ${case.addressee}
            Expediente: ${case.file}. Solicitud de ${case.route.spanish} del ${case.filed}.
            Nombre: ${case.applicant}. Documento de identidad: ${case.identity}.
            Notificaciones: ${case.notifications}
        """.trimIndent() + "\n\n" + body.spanish + "\n\n${case.place}, ${case.drafted}\nFirma: __________",
        russian = """
            ЧЕРНОВИК · Перевод для ознакомления. До подписи проверьте обязательную форму и сроки.
            Кому: ${case.addressee}
            Дело: ${case.file}. Заявление: ${case.route.spanish} (${case.route.russian}) от ${case.filed}.
            Заявитель: ${case.applicant}. Документ, удостоверяющий личность: ${case.identity}.
            Для уведомлений: ${case.notifications}
        """.trimIndent() + "\n\n" + body.russian + "\n\n${case.place}, ${case.drafted}\nПодпись: __________",
    )
}

private fun Submission.Correction.correction() = ArraigoDraft(
    spanish = "Subsanación (art. 68 de la Ley 39/2015)\n" +
        "En respuesta al requerimiento notificado el $notified, expongo: ${statement.spanish}\n" +
        "Solicito que se valore esta subsanación y se continúe la tramitación.",
    russian = "Устранение недостатков (ст. 68 Закона 39/2015)\n" +
        "В ответ на требование, полученное $notified, сообщаю: ${statement.russian}\n" +
        "Прошу рассмотреть исправления и продолжить рассмотрение заявления.",
).attach(documents)

private fun Submission.Observations.observations() = ArraigoDraft(
    spanish = "Alegaciones (art. 76 de la Ley 39/2015)\n" +
        "Expongo: ${statement.spanish}\nSolicito que se incorporen y valoren estas alegaciones.",
    russian = "Пояснения (ст. 76 Закона 39/2015)\n" +
        "Сообщаю: ${statement.russian}\nПрошу приобщить эти пояснения к делу и учесть их.",
).attach(documents)

private fun ArraigoDraft.attach(documents: List<String>): ArraigoDraft {
    require(documents.size <= MAX_ATTACHMENTS)
    if (documents.isEmpty()) return this
    val names = documents.joinToString("\n") { validateLine(it); "• $it" }
    return ArraigoDraft("$spanish\nAnexos:\n$names", "$russian\nПриложения:\n$names")
}

private fun silence() = ArraigoDraft(
    spanish = "Solicitud de certificado de silencio administrativo (art. 24.4 de la Ley 39/2015)\n" +
        "Solicito que, si se ha producido silencio administrativo, se expida el certificado correspondiente " +
        "y se indique su sentido.",
    russian = "Запрос справки об административном молчании (ст. 24.4 Закона 39/2015)\n" +
        "Прошу, если наступило административное молчание, выдать справку и указать его правовые последствия.",
)

private fun withdrawal() = ArraigoDraft(
    spanish = "Desistimiento de la solicitud (art. 94 de la Ley 39/2015)\n" +
        "Desisto únicamente de mi solicitud de arraigo arriba identificada, sin renunciar a mis derechos. " +
        "Solicito que se tenga por presentado este desistimiento y se me notifique la resolución.",
    russian = "Отзыв заявления (ст. 94 Закона 39/2015)\n" +
        "Отзываю только указанное выше заявление на arraigo, не отказываясь от своих прав. " +
        "Прошу принять отзыв и уведомить меня о решении.",
)
