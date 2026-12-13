package dev.junta.firmamobile.firstsign

import java.util.Locale

/** Only the specimen itself stays in Spanish. All guidance is available without an Android context. */
internal enum class Cue(
    private val es: String,
    private val en: String,
    private val ca: String,
    private val eu: String,
    private val gl: String,
) {
    CERTIFICATE("Certificado", "Certificate", "Certificat", "Ziurtagiria", "Certificado"),
    PIN("PIN", "PIN", "PIN", "PIN", "PIN"),
    RECIPIENT("Destinatario", "Recipient", "Destinatari", "Hartzailea", "Destinatario"),
    SAMPLE("Firma de prueba", "Practice signature", "Signatura de prova", "Probako sinadura", "Sinatura de proba"),
    SUMMARY("Repaso", "Recap", "Repàs", "Berrikuspena", "Repaso"),
    CERTIFICATE_QUESTION(
        "Tu certificado te identifica. Aquí no lo necesitas. ¿Cuál elegirías para un trámite real?",
        "Your certificate identifies you. You don’t need one here. Which would you use for a real application?",
        "El certificat t’identifica. Aquí no et cal. Quin triaries per a un tràmit real?",
        "Ziurtagiriak identifikatzen zaitu. Hemen ez duzu behar. Benetako izapide batean, zein hautatuko zenuke?",
        "O certificado identifícate. Aquí non o precisas. Cal escollerías para un trámite real?",
    ),
    ANY_CERTIFICATE(
        "Cualquiera que funcione.", "Any certificate that works.", "Qualsevol que funcioni.",
        "Dabilen edozein.", "Calquera que funcione.",
    ),
    CHECK_ROLE(
        "El mío, tras comprobar si actúo en mi nombre o en representación de alguien.",
        "Mine, after checking whether I act for myself or represent someone else.",
        "El meu, després de comprovar si actuo en nom propi o en representació d’algú.",
        "Nirea, nire izenean edo beste norbaiten ordez ari naizen egiaztatu ondoren.",
        "O meu, tras comprobar se actúo no meu nome ou en representación de alguén.",
    ),
    CHECK_AUTHORITY(
        "El certificado te identifica. Si actúas por otra persona, comprueba que puedes representarla.",
        "Your certificate identifies you. To act for someone else, check that you have authority.",
        "El certificat t’identifica. Si actues per una altra persona, comprova que la pots representar.",
        "Ziurtagiriak identifikatzen zaitu. Beste baten izenean aritzeko, egiaztatu baimena duzula.",
        "O certificado identifícate. Se actúas por outra persoa, comproba que a podes representar.",
    ),
    PIN_QUESTION(
        "No escribas tu PIN aquí. Si alguien te lo pide por teléfono, ¿qué haces?",
        "Never enter a PIN here. What if a caller asks for it?",
        "No escriguis el PIN aquí. Si algú te’l demana per telèfon, què fas?",
        "Ez idatzi PINa hemen. Norbaitek telefonoz eskatzen badizu, zer egingo duzu?",
        "Non escribas o PIN aquí. Se alguén cho pide por teléfono, que fas?",
    ),
    KEEP_PRIVATE(
        "No se lo doy a nadie.", "I keep it to myself.", "No el dono a ningú.",
        "Ez diot inori emango.", "Non llo dou a ninguén.",
    ),
    SHARE_PIN(
        "Se lo dicto si dice que es de soporte.", "I read it out if they say they are support.",
        "L’hi dic si diu que és del servei tècnic.", "Laguntza teknikokoa dela esaten badu, emango diot.",
        "Dígollo se di que é do servizo técnico.",
    ),
    NO_SHARING(
        "Nunca lo compartas. Úsalo solo para desbloquear tu clave en una operación que hayas iniciado.",
        "Never share it. Only unlock your key in a trusted prompt for an action you started.",
        "No el comparteixis mai. Desbloqueja la clau només en una operació que hagis iniciat.",
        "Ez partekatu inoiz. Zuk hasitako eragiketetan soilik desblokeatu gakoa.",
        "Non o compartas nunca. Desbloquea a clave só nunha operación que iniciaches ti.",
    ),
    DESTINATION_QUESTION(
        "¿Qué oficina y dirección coinciden con el ejemplo? Son ficticias.",
        "Which office and address match the sample? They are fictional.",
        "Quina oficina i adreça coincideixen amb l’exemple? Són fictícies.",
        "Zein bulego eta helbide datoz bat adibidearekin? Asmatutakoak dira.",
        "Que oficina e enderezo coinciden co exemplo? Son ficticios.",
    ),
    WRONG_OFFICE(
        "La dirección coincide, pero la oficina es otra.", "The address matches but the office is different.",
        "L’adreça coincideix, però l’oficina és una altra.", "Helbidea bat dator, baina bulegoa beste bat da.",
        "O enderezo coincide, pero a oficina é outra.",
    ),
    WRONG_HOST(
        "El nombre coincide, pero la dirección tiene una parte de más.",
        "The name matches but the address has an extra part.",
        "El nom coincideix, però l’adreça té una part de més.",
        "Izena bat dator, baina helbideak zati bat gehiago du.",
        "O nome coincide, pero o enderezo ten unha parte de máis.",
    ),
    REVIEW(
        "Lee el ejemplo. Usaremos una clave temporal sin enviar nada ni usar tu certificado.",
        "Read the sample. We will use a temporary key. Nothing is sent and your certificate is not used.",
        "Llegeix l’exemple. Farem servir una clau temporal sense enviar res ni usar el teu certificat.",
        "Irakurri adibidea. Aldi baterako gakoa erabiliko dugu, ezer bidali edo zure ziurtagiria erabili gabe.",
        "Le o exemplo. Usaremos unha clave temporal sen enviar nada nin usar o teu certificado.",
    ),
    SIGN_SAMPLE(
        "Firmar solo el ejemplo", "Sign the sample only", "Signa només l’exemple",
        "Sinatu adibidea bakarrik", "Asinar só o exemplo",
    ),
    RETRY(
        "No se pudo comprobar la firma de prueba. Puedes volver a intentarlo.",
        "Could not verify the practice signature. You can try again.",
        "No s’ha pogut comprovar la signatura de prova. Pots tornar-ho a provar.",
        "Ezin izan da probako sinadura egiaztatu. Saiatu berriro.",
        "Non se puido comprobar a sinatura de proba. Podes tentalo de novo.",
    ),
    CHECKLIST(
        "Firma de prueba verificada. No se ha presentado nada. Marca lo que ya sabes hacer.",
        "Practice signature verified. Nothing was submitted. Check the things you know how to do.",
        "Signatura de prova verificada. No s’ha presentat res. Marca el que ja saps fer.",
        "Probako sinadura egiaztatu da. Ez da ezer aurkeztu. Markatu egiten dakizuna.",
        "Sinatura de proba verificada. Non se presentou nada. Marca o que xa sabes facer.",
    ),
    ROLE_CHECK(
        "Sé en nombre de quién actúo.", "I know who I am acting for.", "Sé en nom de qui actuo.",
        "Badakit noren izenean ari naizen.", "Sei en nome de quen actúo.",
    ),
    PIN_CHECK(
        "Mantengo mi PIN en secreto.", "I keep my PIN secret.", "Mantinc el PIN en secret.",
        "PINa isilpean gordetzen dut.", "Manteño o PIN en segredo.",
    ),
    RECIPIENT_CHECK(
        "Compruebo el destinatario y la dirección completa.", "I check the recipient and full address.",
        "Comprovo el destinatari i l’adreça completa.", "Hartzailea eta helbide osoa egiaztatzen ditut.",
        "Comprobo o destinatario e o enderezo completo.",
    ),
    CONTENT_CHECK(
        "Leo el documento antes de firmarlo.", "I read the document before signing it.",
        "Llegeixo el document abans de signar-lo.", "Dokumentua sinatu aurretik irakurtzen dut.",
        "Leo o documento antes de asinalo.",
    ),
    RECEIPT_CHECK(
        "Tras firmar, compruebo el envío y guardo el justificante.",
        "After signing, I check submission and save the receipt.",
        "Després de signar, comprovo l’enviament i deso el justificant.",
        "Sinatu ondoren, bidalketa egiaztatu eta frogagiria gordetzen dut.",
        "Tras asinar, comprobo o envío e gardo o xustificante.",
    ),
    COMPLETE(
        "Práctica terminada. No se ha comprobado tu certificado.",
        "Practice complete. Your certificate was not tested.",
        "Pràctica acabada. No s’ha comprovat el teu certificat.",
        "Praktika amaitu da. Zure ziurtagiria ez da egiaztatu.",
        "Práctica rematada. Non se comprobou o teu certificado.",
    ),
    ;

    fun text(locale: Locale): String = when (locale.language) {
        "en" -> en
        "ca" -> ca
        "eu" -> eu
        "gl" -> gl
        else -> es
    }
}
