package dev.junta.firmamobile.catalog.scenarios

import dev.junta.firmamobile.R
import java.net.URI

internal val GUIDED_SCENARIO_DEFINITIONS: List<GuidedScenario> = listOf(
    GuidedScenario(
        id = GuidedScenarioId("tgss-vida-laboral"),
        category = GuidedScenarioCategory.SOCIAL_SECURITY,
        officialUrl = URI("https://portal.seg-social.gob.es/wps/myportal/importass/importass/personal/"),
        domainHints = setOf(
            "portal.seg-social.gob.es",
            "sede.seg-social.gob.es",
            "idp.seg-social.es",
            "ipce.seg-social.es",
        ),
        title = R.string.v15_guide_work_title,
        summary = R.string.v15_guide_work_summary,
        steps = listOf(
            R.string.v15_guide_work_1,
            R.string.v15_guide_work_2,
            R.string.v15_guide_work_3,
            R.string.v15_guide_work_4,
        ),
    ),
    GuidedScenario(
        id = GuidedScenarioId("aeat-estar-al-corriente"),
        category = GuidedScenarioCategory.TAX_AGENCY,
        officialUrl = URI("https://sede.agenciatributaria.gob.es/Sede/procedimientoini/G304.shtml"),
        domainHints = setOf(
            "sede.agenciatributaria.gob.es",
            "www1.agenciatributaria.gob.es",
            "www2.agenciatributaria.gob.es",
            "www6.agenciatributaria.gob.es",
        ),
        title = R.string.v15_guide_tax_title,
        summary = R.string.v15_guide_tax_summary,
        steps = listOf(
            R.string.v15_guide_tax_1,
            R.string.v15_guide_tax_2,
            R.string.v15_guide_tax_3,
            R.string.v15_guide_tax_4,
        ),
    ),
    GuidedScenario(
        id = GuidedScenarioId("aeat-renta-expedientes"),
        category = GuidedScenarioCategory.TAX_AGENCY,
        officialUrl = URI("https://sede.agenciatributaria.gob.es/Sede/mi-area-personal.html"),
        domainHints = setOf(
            "sede.agenciatributaria.gob.es",
            "www1.agenciatributaria.gob.es",
            "www2.agenciatributaria.gob.es",
        ),
        title = R.string.v15_guide_renta_title,
        summary = R.string.v15_guide_renta_summary,
        steps = listOf(
            R.string.v15_guide_renta_1,
            R.string.v15_guide_renta_2,
            R.string.v15_guide_renta_3,
            R.string.v15_guide_renta_4,
        ),
    ),
    GuidedScenario(
        id = GuidedScenarioId("age-carpeta-ciudadana"),
        category = GuidedScenarioCategory.CITIZEN_FOLDER,
        officialUrl = URI("https://carpetaciudadana.gob.es/"),
        domainHints = setOf(
            "carpetaciudadana.gob.es",
            "carpeta.gob.es",
        ),
        title = R.string.v15_guide_folder_title,
        summary = R.string.v15_guide_folder_summary,
        steps = listOf(
            R.string.v15_guide_folder_1,
            R.string.v15_guide_folder_2,
            R.string.v15_guide_folder_3,
        ),
    ),
    GuidedScenario(
        id = GuidedScenarioId("dehu-notificaciones"),
        category = GuidedScenarioCategory.NOTIFICATIONS,
        officialUrl = URI("https://dehu.redsara.es/"),
        domainHints = setOf(
            "dehu.redsara.es",
            "notificaciones.060.es",
        ),
        title = R.string.v15_guide_dehu_title,
        summary = R.string.v15_guide_dehu_summary,
        steps = listOf(
            R.string.v15_guide_dehu_1,
            R.string.v15_guide_dehu_2,
            R.string.v15_guide_dehu_3,
            R.string.v15_guide_dehu_4,
        ),
    ),
    GuidedScenario(
        id = GuidedScenarioId("extranjeria-mercurio"),
        category = GuidedScenarioCategory.IMMIGRATION,
        officialUrl = URI("https://sede.administracionespublicas.gob.es/mercurio/inicioMercurio.html"),
        domainHints = setOf(
            "sede.administracionespublicas.gob.es",
            "sede.mpt.gob.es",
        ),
        title = R.string.v15_guide_mercurio_title,
        summary = R.string.v15_guide_mercurio_summary,
        steps = listOf(
            R.string.v15_guide_mercurio_1,
            R.string.v15_guide_mercurio_2,
            R.string.v15_guide_mercurio_3,
            R.string.v15_guide_mercurio_4,
        ),
    ),
    GuidedScenario(
        id = GuidedScenarioId("dgt-puntos-multas"),
        category = GuidedScenarioCategory.TRAFFIC,
        officialUrl = URI("https://sede.dgt.gob.es/es/permisos-de-conducir/consulta-tus-puntos/"),
        domainHints = setOf(
            "sede.dgt.gob.es",
            "sedeclave.dgt.gob.es",
        ),
        title = R.string.v15_guide_dgt_title,
        summary = R.string.v15_guide_dgt_summary,
        steps = listOf(
            R.string.v15_guide_dgt_1,
            R.string.v15_guide_dgt_2,
            R.string.v15_guide_dgt_3,
            R.string.v15_guide_dgt_4,
        ),
    ),
    GuidedScenario(
        id = GuidedScenarioId("fnmt-renovacion-certificado"),
        category = GuidedScenarioCategory.CERTIFICATES,
        officialUrl = URI("https://www.sede.fnmt.gob.es/certificados/persona-fisica/renovar"),
        domainHints = setOf(
            "sede.fnmt.gob.es",
            "www.sede.fnmt.gob.es",
            "ceres.fnmt.es",
        ),
        title = R.string.v15_guide_fnmt_title,
        summary = R.string.v15_guide_fnmt_summary,
        steps = listOf(
            R.string.v15_guide_fnmt_1,
            R.string.v15_guide_fnmt_2,
            R.string.v15_guide_fnmt_3,
            R.string.v15_guide_fnmt_4,
        ),
    ),
)
