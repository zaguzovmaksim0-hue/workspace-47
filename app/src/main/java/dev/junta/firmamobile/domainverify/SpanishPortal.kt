package dev.junta.firmamobile.domainverify

/**
 * Explicit host snapshot, not a source of signing or authentication permissions.
 * Based on public_portal_catalog_v1.json (catalogVersion 2, entry and launch hosts)
 * and the following official directories, reviewed 2026-12-12:
 * https://sede.administracion.gob.es/sedes-electronicas
 * Punto de Acceso General, «Portales de internet de las Comunidades Autónomas» (administracion.gob.es).
 * https://www.seg-social.es/ and https://www.fnmt.es/
 *
 * Exact authentication gateways (reviewed 2026-12-13):
 * https://pasarela.clave.gob.es/Proxy2/resources/files/Declaracion_de_Accesibilidad.pdf
 * https://sede.agenciatributaria.gob.es/Sede/identificacion-digital/clave/preguntas-frecuentes.html
 *
 * Regional coverage includes all seventeen communities and both autonomous cities.
 * A regional association is not inherited by sibling hosts, tenants or subdomains.
 * National coverage is deliberately selective. Review ownership before adding any host.
 */
enum class SpanishPortal(val regionCode: String, private vararg val hosts: String) {
    AEAT("ES", "sede.agenciatributaria.gob.es", "www2.agenciatributaria.gob.es"),
    FNMT("ES", "www.sede.fnmt.gob.es", "www.fnmt.es"),
    SOCIAL_SECURITY(
        "ES",
        "www.seg-social.es",
        "sede.seg-social.gob.es",
        "portal.seg-social.gob.es",
        "prestaciones.seg-social.es",
        "imv.seg-social.es",
    ),
    SEPE("ES", "sede.sepe.gob.es"),
    DGT("ES", "sede.dgt.gob.es"),
    CLAVE("ES", "clave.gob.es", "pasarela.clave.gob.es"),
    CITIZEN_FOLDER("ES", "carpetaciudadana.gob.es"),
    GENERAL_ACCESS("ES", "administracion.gob.es", "sede.administracion.gob.es"),
    REGISTRY("ES", "reg.redsara.es"),
    POLICE("ES", "sede.policia.gob.es"),
    PUBLIC_ADMINISTRATIONS("ES", "sede.administracionespublicas.gob.es"),
    ANDALUSIA(
        "ES-AN",
        "www.juntadeandalucia.es",
        "veaja.cloud.juntadeandalucia.es",
        "ws104.juntadeandalucia.es",
        "ws072.juntadeandalucia.es",
    ),
    ARAGON("ES-AR", "www.aragon.es", "aplicaciones.aragon.es"),
    ASTURIAS("ES-AS", "www.asturias.es", "miprincipado.asturias.es", "sede.asturias.es"),
    BALEARIC_ISLANDS("ES-IB", "www.caib.es", "apps.caib.es"),
    BASQUE_COUNTRY("ES-PV", "www.euskadi.eus"),
    CANARY_ISLANDS("ES-CN", "www.gobiernodecanarias.org", "sede.gobiernodecanarias.org"),
    CANTABRIA("ES-CB", "www.cantabria.es", "sede.cantabria.es", "rec.cantabria.es"),
    CASTILE_AND_LEON("ES-CL", "www.jcyl.es", "presidencia.jcyl.es"),
    CASTILE_LA_MANCHA(
        "ES-CM",
        "www.castillalamancha.es",
        "registrounicociudadanos.jccm.es",
        "ventanillaelectronica.jccm.es",
    ),
    CATALONIA("ES-CT", "web.gencat.cat", "tramits.gencat.cat", "www.gencat.cat"),
    EXTREMADURA("ES-EX", "www.juntaex.es", "sede.juntaex.es", "tramites.juntaex.es", "pattex.juntaex.es"),
    GALICIA("ES-GA", "www.xunta.gal", "sede.xunta.gal"),
    LA_RIOJA("ES-RI", "www.larioja.org", "ias1.larioja.org", "web.larioja.org"),
    MADRID(
        "ES-MD",
        "www.comunidad.madrid",
        "sede.comunidad.madrid",
        "gestiona.comunidad.madrid",
        "gestiona2.comunidad.madrid",
        "digital.comunidad.madrid",
    ),
    MURCIA("ES-MC", "www.carm.es", "sede.carm.es"),
    NAVARRE("ES-NC", "www.navarra.es"),
    VALENCIA("ES-VC", "www.gva.es", "www.tramita.gva.es"),
    CEUTA("ES-CE", "www.ceuta.es", "sede.ceuta.es"),
    MELILLA("ES-ML", "www.melilla.es", "sede.melilla.es");

    companion object {
        private val byHost = buildMap {
            for (portal in SpanishPortal.entries) {
                for (host in portal.hosts) check(put(host, portal) == null)
            }
        }

        internal fun find(host: String): SpanishPortal? = byHost[host]
    }
}
