package dev.junta.firmamobile.padronkit

/** Sources checked 2026-12-12. Links for inspection only; nothing here makes network requests. */
internal enum class PadronSource(val url: String) {
    NATIONAL("https://www.boe.es/buscar/act.php?id=BOE-A-2020-4784"),
    CHILDREN("https://www.boe.es/buscar/doc.php?id=BOE-A-2023-3291"),
    RESIDENCE_CHECK("https://idapadron.ine.es/repositorio/legislacion/A221026.HTML"),
    ROOMS("https://idapadron.ine.es/repositorio/legislacion/A290426.HTML"),
    MALAGA("https://www.malaga.eu/visorcontenido/SGTDocumentDisplayer/47293/DocumentoTramite47293"),
    VOLANTE("https://idapadron.ine.es/repositorio/legislacion/A211117.HTML"),
    TSI("https://www.comunidad.madrid/salud/tarjeta-sanitaria"),
    DNI("https://www.boe.es/eli/es/rd/2025/04/01/255/con"),
}

/** Preparation advice, not a list of unconditional requirements or an eligibility decision. */
internal enum class PadronStep(val adviceEs: String, val source: PadronSource = PadronSource.NATIONAL) {
    HABITUAL_ADDRESS(
        "Indica dónde vives habitualmente. Si vives en varios municipios, elige aquel donde pasas más tiempo al año.",
    ),
    CHECK_LOCAL_FORM("Consulta la hoja de tu ayuntamiento y quién debe firmar. Los requisitos locales pueden variar."),
    IDENTITY("Prepara un documento de identidad válido para cada persona. Si lo estás renovando, lleva el resguardo."),
    PROPERTY("Prepara la escritura, una nota del Registro u otra prueba de propiedad."),
    LEASE_AND_RECEIPT("Prepara el contrato vigente de vivienda habitual y el último recibo del alquiler."),
    REGISTERED_ADULT(
        "Pide autorización escrita a un adulto empadronado allí que acredite el uso de la vivienda con un título " +
            "a su nombre (contrato, escritura...).",
    ),
    EXPLAIN_PREVIOUS_OCCUPANTS(
        "Si quienes constan en el padrón ya se han ido, comunícalo al ayuntamiento para que lo compruebe.",
    ),
    CHECK_OCCUPANCY(
        "Confirma con el ayuntamiento qué vía corresponde si ya hay personas empadronadas en la vivienda.",
    ),
    CHECK_HOLDER(
        "Pregunta al ayuntamiento quién puede acreditar el uso de la vivienda y cómo documentar tu residencia.",
    ),
    ALTERNATIVE_EVIDENCE(
        "Si te falta una prueba o autorización, explica el motivo y pide al ayuntamiento que compruebe por otros " +
            "medios que vives allí.",
        PadronSource.RESIDENCE_CHECK,
    ),
    ROOM_CONTRACT(
        "Presenta tu contrato de habitación. Puede acreditar el domicilio sin permiso extra del dueño ni de otros " +
            "inquilinos de habitaciones independientes.",
        PadronSource.ROOMS,
    ),
    ROOM_LANDLORD(
        "Si alquilas una habitación independiente sin contrato escrito, consulta cómo acreditar la residencia " +
            "con la autorización de quien alquila las habitaciones, no de otro inquilino.",
        PadronSource.ROOMS,
    ),
    MALAGA_FORM(
        "Málaga capital: consulta la hoja y el anexo vigentes. Distingue el alta desde otro municipio del cambio " +
            "de domicilio si ya constabas en el padrón de la ciudad.",
        PadronSource.MALAGA,
    ),
    MALAGA_UTILITIES(
        "Para acreditar el alquiler, añade el contrato o una factura reciente de agua, luz o gas a nombre de " +
            "la parte arrendadora o arrendataria.",
        PadronSource.MALAGA,
    ),
    MALAGA_LANDLORD_PROOF(
        "El anexo pide copia del documento de identidad vigente del arrendador, CIF si es empresa y, si firmó " +
            "un representante, prueba de la representación.",
        PadronSource.MALAGA,
    ),
    MALAGA_CHECK_ROOM_ANNEX(
        "Pregunta si para tu habitación se aplica el anexo de alquiler sobre suministros e identificación del " +
            "arrendador.",
        PadronSource.MALAGA,
    ),
    MALAGA_TWO_SIGNATURES(
        "Un adulto empadronado sin título firma la declaración de residencia. Quien tenga el título lo aporta y " +
            "firma la autorización.",
        PadronSource.MALAGA,
    ),
    MALAGA_HOLDER(
        "Si no hay otros residentes ni un titular entre quienes se inscriben, un titular acredita su derecho y " +
            "firma la autorización de la hoja.",
        PadronSource.MALAGA,
    ),
    MALAGA_AUTHORIZER_ID(
        "Cuando presentes una autorización, adjunta la copia del documento de identidad de quien autoriza.",
        PadronSource.MALAGA,
    ),
    CHILD_DOCUMENTS(
        "Acredita la identidad del menor y, si actúas en su nombre, la filiación o representación. El permiso " +
            "del propietario no equivale al de los progenitores.",
        PadronSource.CHILDREN,
    ),
    BOTH_SIGN("Si se empadrona con ambos progenitores, los dos firman la hoja.", PadronSource.CHILDREN),
    CONSENT_OR_COURT(
        "Con un solo progenitor, acredita el acuerdo de ambos o la autorización judicial. Si uno perdió la " +
            "patria potestad, aporta la resolución.",
        PadronSource.CHILDREN,
    ),
    CHECK_ANNEX_I(
        "Sin resolución de custodia ni consentimiento de ambos o autorización judicial, pregunta si concurre " +
            "una excepción del anexo I. No basta con que falte una firma.",
        PadronSource.CHILDREN,
    ),
    CHECK_ANNEX_II(
        "La custodia exclusiva no basta por sí sola. Aporta la resolución y consulta si procede la declaración " +
            "excepcional del anexo II.",
        PadronSource.CHILDREN,
    ),
    AGREEMENT_OR_NEW_ORDER(
        "Si la resolución de custodia compartida no fija el domicilio, aporta un acuerdo documentado de ambos " +
            "o una nueva resolución que lo indique. No basta una declaración unilateral.",
        PadronSource.CHILDREN,
    ),
    ADDRESS_ORDER("Presenta la resolución que fija el domicilio del menor.", PadronSource.CHILDREN),
    GUARDIAN_ORDER("Para tutela o acogimiento, aporta la resolución judicial o administrativa.", PadronSource.CHILDREN),
    SEPARATE_ADDRESS_REVIEW(
        "Si no vive con quienes tienen la custodia, consulta el apartado 2.2.2. Con custodia compartida judicial " +
            "hace falta autorización escrita de ambos o resolución judicial.",
        PadronSource.CHILDREN,
    ),
    SPECIAL_CASE_REVIEW(
        "Consulta la situación del menor con el ayuntamiento. Hay reglas específicas para mayores de 16 años " +
            "y para la vida independiente.",
        PadronSource.CHILDREN,
    ),
}
