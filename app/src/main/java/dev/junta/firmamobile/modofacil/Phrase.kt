package dev.junta.firmamobile.modofacil

import java.util.Locale

/** Each phrase needs all five translations at compile time. Spanish is the app default. */
internal enum class Phrase(
    private val es: String,
    private val en: String,
    private val ca: String,
    private val eu: String,
    private val gl: String,
) {
    CALLER("Lo pide", "Requested by", "Ho demana", "Eskatzailea", "Solicítao"),
    RECIPIENT("Recibe", "Recipient", "Rep", "Hartzailea", "Recibe"),
    STATUS("Estado para", "Status to", "Estat per a", "Egoeraren hartzailea", "Estado para"),
    UNKNOWN("No se sabe", "Unknown", "No se sap", "Ezezaguna", "Non se sabe"),
    EXTERNAL(
        "Aplicación sin identificar", "Unidentified app", "Aplicació sense identificar",
        "Identifikatu gabeko aplikazioa", "Aplicación sen identificar",
    ),
    ACTION("Acción", "Action", "Acció", "Ekintza", "Acción"),
    CHECK("Revisa", "Check", "Revisa", "Egiaztatu", "Revisa"),
    SIGN("Firmar", "Sign", "Signar", "Sinatu", "Asinar"),
    SAVE(
        "Firmar y guardar en este dispositivo", "Sign and save on this device",
        "Signar i desar en aquest dispositiu", "Sinatu eta gailu honetan gorde", "Asinar e gardar neste dispositivo",
    ),
    COSIGN(
        "Añadir tu firma", "Add your signature", "Afegir la teva signatura", "Gehitu zure sinadura",
        "Engadir a túa sinatura",
    ),
    COUNTERSIGN(
        "Firmar una firma anterior", "Sign an existing signature", "Signar una signatura anterior",
        "Sinatu aurreko sinadura bat", "Asinar unha sinatura anterior",
    ),
    BATCH("Firma en lote", "Batch signing", "Signatura en lot", "Multzoka sinatu", "Sinatura en lote"),
    DOCUMENTS("Documentos", "Documents", "Documents", "Dokumentuak", "Documentos"),
    SELECT(
        "Compartir tu certificado público sin firmar", "Share your public certificate without signing",
        "Compartir el teu certificat públic sense signar", "Partekatu ziurtagiri publikoa sinatu gabe",
        "Compartir o teu certificado público sen asinar",
    ),
    LOGIN(
        "Entrar con tu certificado", "Sign in with your certificate", "Entrar amb el teu certificat",
        "Sartu zure ziurtagiriarekin", "Entrar co teu certificado",
    ),
    UNKNOWN_OPERATION(
        "Operación desconocida", "Unknown operation", "Operació desconeguda",
        "Eragiketa ezezaguna", "Operación descoñecida",
    ),
    CONFLICT(
        "Petición poco clara", "Unclear request", "Petició poc clara", "Eskaera nahasia", "Petición pouco clara",
    ),
    DATA("Datos", "Data", "Dades", "Datuak", "Datos"),
    XML("Firma en XML", "XML signature", "Signatura en XML", "XML sinadura", "Sinatura en XML"),
    PDF("PDF", "PDF", "PDF", "PDF", "PDF"),
    INVOICE(
        "Factura electrónica", "E-invoice", "Factura electrònica", "Faktura elektronikoa", "Factura electrónica",
    ),
    UNKNOWN_FORMAT(
        "Formato desconocido", "Unknown format", "Format desconegut", "Formatu ezezaguna", "Formato descoñecido",
    ),
    DIGEST(
        "Firmar la huella del documento sin ver el original",
        "Sign a document fingerprint without seeing the original",
        "Signar una empremta digital sense l’original", "Sinatu aztarna digital bat jatorrizkoa ikusi gabe",
        "Asinar unha pegada dixital sen o orixinal",
    ),
    CHALLENGE(
        "Firmar un código, no un documento", "Sign a code, not a document", "Signar un codi, no un document",
        "Sinatu kode bat, ez dokumentu bat", "Asinar un código, non un documento",
    ),
    CONFLICT_ADVICE(
        "Los datos no coinciden. Cancela y consulta con el portal.",
        "The details do not match. Cancel and check with the portal.",
        "Les dades no coincideixen. Cancel·la i consulta el portal.",
        "Datuak ez datoz bat. Utzi bertan behera eta galdetu atarian.",
        "Os datos non coinciden. Cancela e consulta co portal.",
    ),
    SIZE_ADVICE(
        "No está claro cuántos documentos hay. No firmes aún.",
        "The document count is unclear. Do not sign yet.",
        "No queda clar quants documents hi ha. Encara no signis.",
        "Ez dago argi zenbat dokumentu dauden. Ez sinatu oraindik.",
        "Non está claro cantos documentos hai. Non asines aínda.",
    ),
    ACTION_ADVICE(
        "Averigua qué te piden antes de aceptar.", "Find out what is being requested before agreeing.",
        "Esbrina què et demanen abans d’acceptar.", "Onartu aurretik, argitu zer eskatzen dizuten.",
        "Aclara que che piden antes de aceptar.",
    ),
    EXTERNAL_ADVICE(
        "Continúa solo si tú abriste la otra aplicación.", "Continue only if you opened the other app yourself.",
        "Continua només si has obert tu l’altra aplicació.", "Jarraitu soilik beste aplikazioa zuk ireki baduzu.",
        "Continúa só se abriches ti a outra aplicación.",
    ),
    SOURCE_ADVICE(
        "Confirma quién lo pide antes de aceptar.", "Confirm who is asking before agreeing.",
        "Confirma qui ho demana abans d’acceptar.", "Onartu aurretik, egiaztatu nork egin duen eskaera.",
        "Confirma quen o pide antes de aceptar.",
    ),
    RECIPIENT_ADVICE(
        "Averigua quién recibirá el resultado.", "Find out who will receive the result.",
        "Esbrina qui rebrà el resultat.", "Argitu nork jasoko duen emaitza.", "Confirma quen recibirá o resultado.",
    ),
    FORMAT_ADVICE(
        "Confirma el tipo de firma que te piden.", "Confirm which kind of signature is requested.",
        "Confirma quin tipus de signatura et demanen.", "Egiaztatu zer sinadura mota eskatzen dizuten.",
        "Confirma o tipo de sinatura que che piden.",
    ),
    DIGEST_ADVICE(
        "Pide ver el documento completo.", "Ask to see the complete document.", "Demana veure el document complet.",
        "Eskatu dokumentu osoa ikustea.", "Pide ver o documento completo.",
    ),
    MIXED_ADVICE(
        "Faltan originales. Pide verlos antes de firmar.", "Some originals are missing. Ask to see them first.",
        "Falten originals. Demana veure’ls abans de signar.", "Jatorrizko batzuk falta dira. Eskatu lehenik ikustea.",
        "Faltan orixinais. Pide velos antes de asinar.",
    ),
    LEGACY_ADVICE(
        "El método de firma es antiguo. Pregunta si hay otra opción.",
        "This signing method is outdated. Ask for another option.",
        "El mètode de signatura és antic. Pregunta si hi ha cap altra opció.",
        "Sinatzeko modu hau zaharkituta dago. Galdetu beste aukerarik badagoen.",
        "O método de sinatura é antigo. Pregunta se hai outra opción.",
    ),
    PORT_ADVICE(
        "La dirección usa un puerto poco habitual. Compruébala.", "The address uses an unusual port. Check it.",
        "L’adreça fa servir un port poc habitual. Comprova-la.", "Helbideak ezohiko ataka du. Egiaztatu helbidea.",
        "O enderezo usa un porto pouco habitual. Compróbao.",
    ),
    DESTINATION_ADVICE(
        "El resultado va a otro sitio. Comprueba la dirección.", "Another site gets the result. Check its address.",
        "El resultat va a un altre lloc. Comprova l’adreça.", "Emaitza beste gune batera doa. Egiaztatu helbidea.",
        "O resultado vai a outro sitio. Comproba o enderezo.",
    ),
    UNSEEN_ADVICE(
        "Aquí no se ve el contenido. Revisa el original.", "You cannot see the contents here. Check the original.",
        "Aquí no es veu el contingut. Revisa l’original.", "Hemen ez da edukia ikusten. Berrikusi jatorrizkoa.",
        "Aquí non se ve o contido. Revisa o orixinal.",
    ),
    SERVICE_ADVICE(
        "Otro servicio participa en la firma. Revisa los detalles.",
        "Another service is involved in signing. Review the details.",
        "Un altre servei participa en la signatura. Revisa els detalls.",
        "Beste zerbitzu batek ere parte hartzen du sinaduran. Berrikusi xehetasunak.",
        "Outro servizo participa na sinatura. Revisa os detalles.",
    ),
    TESTING_ADVICE(
        "El trámite no se ha probado de principio a fin. Comprueba el resultado.",
        "This process is not fully tested. Check the outcome.",
        "El tràmit no s’ha provat de principi a fi. Comprova el resultat.",
        "Izapidea ez da hasieratik amaierara probatu. Egiaztatu emaitza.",
        "O trámite non se probou de principio a fin. Comproba o resultado.",
    ),
    BATCH_ADVICE(
        "Revisa cada documento del lote.", "Review each document in the batch.", "Revisa cada document del lot.",
        "Berrikusi multzoko dokumentu guztiak.", "Revisa cada documento do lote.",
    ),
    COUNTER_ADVICE(
        "Comprueba de quién es la firma anterior.", "Check whose signature you are signing.",
        "Comprova de qui és la signatura anterior.", "Egiaztatu norena den aurreko sinadura.",
        "Comproba de quen é a sinatura anterior.",
    ),
    CHALLENGE_ADVICE(
        "Comprueba que tú iniciaste esta operación.", "Make sure you started this request.",
        "Comprova que has iniciat tu l’operació.", "Egiaztatu zuk hasi duzula eragiketa.",
        "Comproba que iniciaches ti esta operación.",
    ),
    CERTIFICATE_ADVICE(
        "Tu certificado revela tu identidad. Comprueba quién lo recibe.",
        "Your certificate identifies you. Check who receives it.",
        "El certificat revela la teva identitat. Comprova qui el rep.",
        "Ziurtagiriak identifikatzen zaitu. Egiaztatu nork jasoko duen.",
        "O certificado revela a túa identidade. Comproba quen o recibe.",
    ),
    SAVE_ADVICE(
        "Solo se comunica el estado. Revisa dónde guardas el archivo.",
        "Only the status goes back. Check where you save the file.",
        "Només es comunica l’estat. Revisa on deses el fitxer.",
        "Egoera bakarrik bidaltzen da. Egiaztatu non gordetzen duzun fitxategia.",
        "Só se comunica o estado. Revisa onde gardas o ficheiro.",
    ),
    REVIEW_ADVICE(
        "Comprueba el documento y el destinatario.", "Review the document and the recipient.",
        "Comprova el document i el destinatari.", "Berrikusi dokumentua eta hartzailea.",
        "Comproba o documento e o destinatario.",
    );

    fun inLocale(locale: Locale): String = when (locale.language) {
        "en" -> en
        "ca" -> ca
        "eu" -> eu
        "gl" -> gl
        else -> es
    }
}
