# España: matriz de operaciones por sede y territorio

**Corte: 7 de diciembre de 2026.** Base [`dd5cea65`](https://github.com/zaguzovmaksim0-hue/workspace-47/commit/dd5cea6549d17d990a21a5dba9da24a0ac35962a). La unidad de evidencia es **una operación concreta en un trámite**. Que abra una página, aparezca el certificado o se genere una firma no prueba que la sede haya registrado la solicitud ni emitido un justificante.

## Cómo leerla

- **Cobertura:** 17 comunidades autónomas, las ciudades de Ceuta y Melilla (19 territorios), más la AGE, que se cuenta aparte. La selección cubre cada ámbito, no todos los ayuntamientos ni todos sus procedimientos. Los identificadores son buscables en el [catálogo distribuido](../../app/src/main/res/raw/public_portal_catalog_v1.json). Para nuevas sedes, partir del [inventario de descubrimiento](all-spanish-public-portals-inventory.md).
- **Código:** `QA` indica una integración declarada en [la configuración de perfiles](../../config/site_profiles_v1.json) con activación `QA_ONLY`; `Habilitado` corresponde a `ENABLED`. Son estados de esa ruta específica. La navegación ordinaria o un motor genérico no elevan una ruta de QA a «firma verificada en release».
- **CI:** cada enlace JVM o PY apunta a una prueba de adaptador, de perfil, de origen o de catálogo; el tipo de prueba **no** significa que haya ejercitado toda la columna «Operación». En el [CI de la base](https://github.com/zaguzovmaksim0-hue/workspace-47/actions/runs/47912656230) pasaron las suites unitarias/lint/APK de las cuatro variantes y los tests Python de catálogo/política. Instrumentation del emulador y smoke de arranque R8 quedaron **omitidos** en ese push; no equivalen a pruebas individuales de sede ni a un resultado CI de la nueva rama.
- **Dispositivo:** solo cuatro fichas contienen evidencia histórica de acceso en dispositivo/portal real. La fecha es la de la prueba, no una revalidación en diciembre. «Pendiente» significa que no hay evidencia suficiente para elevar esa operación a E2E; no implica que la sede esté caída o que nunca vaya a funcionar.
- **Certificado:** «RSA / SHA-…» describe el contrato de firma observado, no una lista de emisores admitidos. Los valores heredados se documentan únicamente para esos contratos, sin recomendarlos para uso nuevo. «Cliente» designa identificación, no la firma del documento. No se presupone que cualquier FNMT, DNIe, KeyChain, StrongBox o lector físico haya pasado. «Ninguno» se refiere a la operación pública tabulada, no a todo el trámite.
- **Invariante de edición:** no elevar «implementado», «prueba sintética» o «HTTP 200» a «aceptado por la sede». Si se prueba únicamente entrada, mantener firma, presentación y justificante como operaciones distintas y pendientes.

## Operaciones seleccionadas

| Ámbito | Sede y procedimiento · ficha | Operación evaluada | Transporte o formato | Certificado | Código | CI (alcance limitado) | En dispositivo / qué falta |
| --- | --- | --- | --- | --- | --- | --- | --- |
| AGE (`ES`) | [REG-AGE / RedSARA · resumen del registro][s-age-reg-redsara] · `age-reg-redsara` | Firmar el XML de resumen | AutoScript → XAdES local | RSA / SHA-512 | QA | [JVM][t-age-reg-redsara] | Pendiente: no consta registro ni justificante. |
| AGE (`ES`) | [ACCEDA · solicitud del formulario][s-age-acceda] · `age-acceda` | Firmar el PDF de la solicitud | MiniApplet / helper `doSignSolicitud` → PAdES local | RSA / SHA-1 legado del contrato | QA | [JVM][t-age-acceda] | Pendiente: aceptación del PDF por el formulario real. La rama genérica XAdES no está acreditada. |
| AGE (`ES`) | [AEAT · Mis datos censales][s-aeat-sede] · `aeat-sede` | Entrar en modo consulta | Autenticación con certificado de cliente (mTLS) | Cliente; emisor efectivo sin acreditar | QA | [JVM][t-aeat-sede] | Pendiente: retorno autenticado en dispositivo. No afirma firma fiscal. |
| AGE (`ES`) | [Seguridad Social · apoderamiento por trámites][s-seguridad-social-sede] · `seguridad-social-sede` | Entregar solicitud de firma a la aplicación oficial | Enlace `afirma://sign` → AutoFirma oficial Android; no es una firma local de Firma Mobile | Lo elige el cliente externo; sin acreditar | QA | [JVM][t-seguridad-social-sede] | Pendiente: retorno y aceptación. No generalizar a otros servicios SEDESS. |
| AGE (`ES`) | [SEPE · registro electrónico][s-sepe-sede] · `sepe-sede` | Abrir el registro delegado en REG-AGE | Enlace de SEPE → REG-AGE; no se firma en el dominio SEPE | Ninguno para la transición pública | QA | [JVM][t-sepe-sede] | Pendiente: transición completa; el eventual registro es otra operación. |
| AGE (`ES`) | [DGT · verificación de mi equipo][s-dgt-sede] · `dgt-sede` | Firmar el dato fijo de prueba | MiniApplet → CAdES local | RSA / SHA-1 legado del contrato | QA | [JVM][t-dgt-sede] | Pendiente: aceptación por DGT; no es un trámite administrativo. |
| Andalucía (`ES-AN`) | [IAJ · Carné Joven][s-junta-andalucia-carne-joven] · `junta-andalucia-carne-joven` | Entrar en la zona privada | Certificado de cliente (mTLS), retorno al portal | Certificado cliente; emisor/soporte sin acreditar aquí | Habilitado | [JVM][t-junta-andalucia-carne-joven] | E2E histórico de acceso, 21-07-2026. No acredita solicitar o renovar el carné. |
| Andalucía (`ES-AN`) | [Junta · Oficina Virtual][s-junta-andalucia-ofvirtual] · `junta-andalucia-ofvirtual` | Firmar el reto de acceso | MiniApplet 1.5 → CAdES trifásico | RSA / SHA-1 legado del contrato | Habilitado | [JVM][t-junta-andalucia-ofvirtual] | E2E histórico de acceso, 29-07-2026. Sin evidencia de registro. |
| Aragón (`ES-AR`) | [Gobierno de Aragón · SIRAW][s-aragon-siraw] · `aragon-siraw` | Firmar el reto de acceso | MiniApplet → CAdES del reto; no se extrapola a almacenamiento/recuperación | RSA / SHA-1 legado del contrato | Habilitado | [JVM][t-aragon-siraw] | E2E histórico de acceso, 28-07-2026. Sin evidencia de firma documental. |
| Aragón (`ES-AR`) | [Universidad de Zaragoza · tramitador][s-unizar-tramitador] · `unizar-tramitador` | Abrir sesión de buzón firmando el reto | AutoScript móvil → CAdES trifásico | RSA / SHA-1 legado del contrato | Habilitado | [JVM][t-unizar-tramitador] | E2E histórico de acceso, 30-07-2026. Sin evidencia de presentación. |
| Asturias (`ES-AS`) | [MiPrincipado · Solicitud Genérica][s-asturias-miprincipado-sede] · `asturias-miprincipado-sede` | Identificarse; no firmar la solicitud | Redirecciones de la sede → Cl@ve → mTLS | Certificado cliente, no tipo de tarjeta acreditado | QA | [JVM][t-asturias-miprincipado-sede] | Pendiente: identificación final; firma y registro fuera del contrato. |
| Illes Balears (`ES-IB`) | [CAIB · Instancia genérica][s-caib-seu-electronica] · `caib-seu-electronica` | Firmar un lote del documento principal | MiniApplet `signBatch` → PortaFIB: lote XML, PAdES trifásico | RSA / SHA-256 | QA | [JVM][t-caib-seu-electronica] | Pendiente: firma y aceptación; comprobar el acceso por separado. |
| Canarias (`ES-CN`) | [Gobierno de Canarias · Sede][s-canarias-sede] · `canarias-sede` | Firmar el reto de acceso con certificado | AutoScript/MiniApplet → CAdES local separado del contenido | RSA / SHA-1 legado del contrato | QA | [JVM][t-canarias-sede] | Pendiente: aceptación del reto; no acredita presentación. |
| Cantabria (`ES-CB`) | [REC · registro electrónico común][s-cantabria-registro-electronico-comun] · `cantabria-registro-electronico-comun` | Firmar un reto de acceso efímero | MiniApplet → CAdES local | RSA / SHA-512 | QA | [JVM][t-cantabria-registro-electronico-comun] | Pendiente: acceso real; formulario y registro no comprobados. |
| Castilla y León (`ES-CL`) | [Junta de Castilla y León · QUJU][s-castilla-leon-tramita] · `castilla-leon-tramita` | Abrir el formulario público | Navegación HTTPS; no hay contrato de firma en esta ficha | Ninguno en esta operación | QA | [JVM][t-castilla-leon-tramita] | Pendiente en Android; el paso público observado en Chromium no prueba firma. |
| Castilla-La Mancha (`ES-CM`) | [Registro Único JCCM · Solicitud Genérica][s-castilla-la-mancha-sede] · `castilla-la-mancha-sede` | Firmar el XML de resumen en la rama con certificado | Acceso con certificado; MiniApplet/AutoScript → XAdES local | Firma RSA / SHA-512; identificación separada | QA | [JVM][t-castilla-la-mancha-sede] | Pendiente: firma y registro. Haber alcanzado el formulario no acredita envío. |
| Cataluña (`ES-CT`) | [Tràmits Gencat · Petició genèrica][s-catalunya-tramits-peticio-generica] · `catalunya-tramits-peticio-generica` | Identificarse por la rama de certificado | Cl@ve / eIdentifier → mTLS | Certificado cliente; sin prueba de emisor/dispositivo | QA | [JVM][t-catalunya-tramits-peticio-generica] | Pendiente: el catálogo anota un retorno HTTP 500 en agosto; no es diagnóstico de disponibilidad actual. |
| Comunitat Valenciana (`ES-VC`) | [Generalitat Valenciana · trámite 15602][s-gva-sede] · `gva-sede` | Entrar en la fase de solicitud | Servicio de certificado de cliente de GVA (mTLS) | Certificado cliente; no acredita firma posterior | QA | [JVM][t-gva-sede] | Pendiente: aceptación del acceso; firma y presentación quedan fuera. |
| Extremadura (`ES-EX`) | [Junta de Extremadura · trámites][s-extremadura-tramites] · `extremadura-tramites` | Procesar el lote de firma observado | AutoScript / STA → CAdES por lotes | RSA / SHA-256 | QA | [JVM][t-extremadura-tramites] | Pendiente: aceptación física de un lote; sin expediente enviado. |
| Galicia (`ES-GA`) | [Xunta de Galicia · PR004A][s-galicia-sede] · `galicia-sede` | Seleccionar certificado y firmar la solicitud principal | MiniApplet → PAdES trifásico; no cubre XAdES de anexos | RSA / SHA-1 legado del contrato | QA | [JVM][t-galicia-sede] | Pendiente: recorrido completo desde identificación hasta firma; sin registro final. |
| Comunidad de Madrid (`ES-MD`) | [Comunidad de Madrid · Registro Electrónico General][s-comunidad-madrid-sede] · `comunidad-madrid-sede` | Abrir el selector de presentación | Navegación HTTPS al distribuidor; no automatiza carga ni firma | Ninguno para abrir el selector | QA | [JVM][t-comunidad-madrid-sede] | Pendiente: no se acredita autenticación, firma ni envío. |
| Región de Murcia (`ES-MC`) | [Sede CARM · procedimiento 385][s-murcia-sede] · `murcia-sede` | Abrir aportación de documentos hasta acceso | Sede → PASE → ConCl@ve; solo navegación | Ninguno en la parte pública | QA | [PY][t-murcia-sede] | Pendiente: sin selección nativa de certificado, firma ni envío. |
| Navarra (`ES-NC`) | [Gobierno de Navarra · Registro General Electrónico][s-navarra-sede-registro-general] · `navarra-sede-registro-general` | Identificarse con certificado | ATEKA → mTLS | Certificado cliente; soporte físico no acreditado | QA | [JVM][t-navarra-sede-registro-general] | Pendiente: autenticación completa; no se ha probado el envío final. |
| País Vasco (`ES-PV`) | [Gobierno Vasco · Registro Electrónico General 1017701][s-euskadi-sede-electronica] · `euskadi-sede-electronica` | Identificarse con certificado | Formulario → Izenpe, acceso con certificado de cliente | Certificado cliente; Izenpe es el servicio, no prueba del emisor del usuario | QA | [JVM][t-euskadi-sede-electronica] | Pendiente: acceso real; sin evidencia de firma ni registro. |
| La Rioja (`ES-RI`) | [Oficina Electrónica · trámite 24697][s-la-rioja-oficina-electronica] · `la-rioja-oficina-electronica` | Acceder por la opción de certificado | CAS → mTLS en el servicio de acceso | Certificado cliente; soporte físico no acreditado | QA | [JVM][t-la-rioja-oficina-electronica] | Pendiente: autenticación en dispositivo; no hay contrato de firma documental posterior. |
| Ceuta (`ES-CE`) | [Sede de Ceuta · trámite ANI][s-ceuta-sede] · `ceuta-sede` | Abrir el formulario hasta la frontera de autenticación | Navegación HTTPS, sin firma habilitada en la ficha | Ninguno para abrir la parte pública | QA | [JVM][t-ceuta-sede] | Pendiente: la entrada directa devolvió una página de error en HTTP anónimo; véase nota. |
| Melilla (`ES-ML`) | [Sede de Melilla · trámite de la carpeta pública][s-melilla-sede] · `melilla-sede` | Procesar el lote del trámite observado | AutoScript / STA → CAdES separado, trifásico | RSA / SHA-256 | QA | [JVM][t-melilla-sede] | Pendiente: lote en dispositivo y aceptación; sin presentación administrativa. |

### Diferencias que cambian el resultado para el ciudadano

- **ACCEDA:** la [matriz histórica de julio](spanish-government-signing-matrix.md) decía «no implementada». Ahora existe [el adaptador local PAdES](../../app/src/main/java/dev/junta/firmamobile/signing/AccedaPadesAdapter.kt) del contrato `doSignSolicitud`, con su [prueba JVM][t-age-acceda]. Sigue faltando aceptación E2E de ese formulario. No se extiende esa conclusión a todo XAdES ni a todos los trámites ACCEDA.
- **Estado / identidad:** [Cl@ve](https://clave.gob.es/) es el sistema de identificación y tiene modalidades distintas, incluida Cl@ve Firma. Un acceso mediante Cl@ve no prueba que Firma Mobile haya firmado nada. [Mi Carpeta Ciudadana](https://masinformacioncarpeta.carpetaciudadana.gob.es/infocc/preguntas-frecuentes/que-necesito-para-empezar) y [MUFACE](https://muface.sede.gob.es/) son servicios propios: sus páginas públicas no acreditan una operación de firma verificada. La [información oficial de Seguridad Social](https://sede.seg-social.gob.es/wps/portal/sede/sede/Inicio/RequisitosTecnicos/requisitos%2Bde%2Bfirma%2Belectronica/autofirma) limita el uso móvil de la firma con AutoFirma para los servicios allí descritos; el reenvío experimental de la tabla no revoca esa limitación.
- **Ceuta:** el 7 de diciembre, dos comprobaciones HTTP anónimas de la [entrada ANI][s-ceuta-sede] (agente de usuario Android, con y sin visita previa a la [portada](https://sede.ceuta.es/)) terminaron en `/inc/error.jsp`, estado 200, título «Error Indefinido». Esto reproduce una página de error en dicho contexto, no una caída de toda la sede ni un resultado del WebView de Firma Mobile. La próxima prueba empieza en portada, abre el trámite y separa una URL con sesión del acceso público; sin presentar una solicitud real.
- **Autenticación ≠ firma ≠ registro:** REG-AGE firma un resumen; el enlace que expone SEPE no ocupa su lugar. El verificador de equipos de DGT usa un dato de prueba. En Aragón y Andalucía se han aceptado retos de **acceso**, sin que el historial permita decir «solicitud presentada». En Galicia el PDF principal no acredita los anexos.

## Cómo actualizar la evidencia

1. Anotar territorio, `portalId`, URL oficial de inicio y destino efectivo, trámite y operación. Registrar el tipo de certificado/soporte solo si se verificó; nunca identificar al titular ni conservar el certificado.
2. Enlazar la implementación, la prueba sintética y el enlace al workflow con SHA y variante. Un test local que pasa no cambia la columna de dispositivo.
3. Para acreditar «dispositivo», registrar fecha, versión de Android/WebView y del APK, resultado de **esa operación**, tipo de certificado anonimizado y frontera en la que se detuvo. Para acreditar «registrado», hace falta la confirmación del órgano y el justificante; usar preferentemente una sede de pruebas. No repetir una operación con resultado incierto ni efectuar trámites reales solo para aumentar cobertura.
4. Si cambia un formulario o una URL, conservar la evidencia con su fecha y marcar el estado actual como pendiente hasta comprobar la misma operación. Los detalles de implementación por familia están en las [notas de compatibilidad](./).

### Comprobación reproducible de estructura y regresión

Desde la raíz, este test documental parametrizado (semilla fija; sin red ni credenciales) comprueba las filas contra el catálogo local y las activaciones. Detecta la mezcla de los dos tipos de evidencia, incluso al cambiar el orden de las filas. El CI de portal sigue siendo el enlazado arriba; este bloque comprueba **la matriz**, no una sede.

```python
import json
import random
import re
from pathlib import Path

doc = Path("docs/compatibility/spain-territories-operations-matrix.md").read_text()
catalog = json.loads(Path("app/src/main/res/raw/public_portal_catalog_v1.json").read_text())
profiles = json.loads(Path("config/site_profiles_v1.json").read_text())
entry = {x["portalId"]: x for x in catalog["entries"]}
profile = {x["profileId"]: x for x in profiles["profiles"]}
rows = [line.strip("|").split("|") for line in doc.splitlines()
        if line.startswith("| ") and "][s-" in line]
expected = {"ES"} | {"ES-" + s for s in "AN AR AS IB CN CB CL CM CT VC EX GA MD MC NC PV RI CE ML".split()}
assert {re.search(r"`([A-Z-]+)`", row[0])[1] for row in rows} == expected
assert len({re.search(r"`([a-z0-9-]+)`", row[1])[1] for row in rows}) == len(rows)
for seed in (7, 36, 319):
    order = rows.copy()
    random.Random(seed).shuffle(order)
    for area, card, operation, transport, cert, activation, ci, device in order:
        id_ = re.search(r"`([a-z0-9-]+)`", card)[1]
        item = entry[id_]
        assert item["regionCode"] == re.search(r"`([A-Z-]+)`", area)[1], id_
        assert profile[item["profileId"]]["activation"] == {"QA": "QA_ONLY", "Habilitado": "ENABLED"}[activation.strip()], id_
        assert device.strip().startswith("E2E histórico") == (item["catalogStatus"] == "E2E_VERIFIED"), id_
        assert all(cell.strip() for cell in (operation, transport, cert, ci, device)), id_
        for ref in ("s-" + id_, "t-" + id_):
            target = re.search(r"^\[" + ref + r"\]: (\S+)$", doc, re.M)[1]
            if ref.startswith("t-"):
                assert (Path("docs/compatibility") / target).is_file(), ref
            else:
                assert target == "<" + item["entryUrl"] + ">", ref
print(f"{len(rows)} operaciones; {len(expected)} ámbitos; 3 permutaciones correctas")
```

[s-age-reg-redsara]: <https://reg.redsara.es/es/>
[t-age-reg-redsara]: ../../app/src/test/java/dev/junta/firmamobile/profile/SiteProfileCatalogParserTest.kt
[s-age-acceda]: <https://sede.administracionespublicas.gob.es/certificado/info/idp/82/ida/0/language/es_ES>
[t-age-acceda]: ../../app/src/test/java/dev/junta/firmamobile/signing/AccedaPadesAdapterTest.kt
[s-aeat-sede]: <https://sede.agenciatributaria.gob.es/Sede/mi-area-personal.html>
[t-aeat-sede]: ../../app/src/test/java/dev/junta/firmamobile/browser/ClientAuthRequestHandlerTest.kt
[s-seguridad-social-sede]: <https://sede.seg-social.gob.es/wps/portal/sede/sede/Inicio/RegistroElectronicoApod/NREASS_3?changeLanguage=es>
[t-seguridad-social-sede]: ../../app/src/test/java/dev/junta/firmamobile/browser/SeguridadSocialAutoFirmaNavigationPolicyTest.kt
[s-sepe-sede]: <https://sede.sepe.gob.es/portalSede/registro-electronico.html>
[t-sepe-sede]: ../../app/src/test/java/dev/junta/firmamobile/catalog/PortalCatalogRepositoryTest.kt
[s-dgt-sede]: <https://sede.dgt.gob.es/es/otros-tramites/verificacion-de-equipos-firmas-y-certificados/verificacion-de-mi-equipo/>
[t-dgt-sede]: ../../app/src/test/java/dev/junta/firmamobile/signing/DgtVerificationCadesAdapterTest.kt
[s-junta-andalucia-carne-joven]: <https://ws104.juntadeandalucia.es/carneJoven/cjservlet/portal/index.jsp>
[t-junta-andalucia-carne-joven]: ../../app/src/test/java/dev/junta/firmamobile/profile/CarneJovenTlsProfilePinTest.kt
[s-junta-andalucia-ofvirtual]: <https://ws072.juntadeandalucia.es/ofvirtual/auth/signInAutcertjs>
[t-junta-andalucia-ofvirtual]: ../../app/src/test/java/dev/junta/firmamobile/signing/JuntaOfvirtualTriPhaseAdapterTest.kt
[s-aragon-siraw]: <https://aplicaciones.aragon.es/siraw/pages/login.xhtml?origen=siefw>
[t-aragon-siraw]: ../../app/src/test/java/dev/junta/firmamobile/signing/ProtocolAdapterRegistryTest.kt
[s-unizar-tramitador]: <https://tramita.unizar.es/tramitador/ciudadano?entrada=ciudadano&fkIdioma=es&idEntidad=ROOT&idLogica=loginComponent>
[t-unizar-tramitador]: ../../app/src/test/java/dev/junta/firmamobile/signing/UnizarTriPhaseAdapterTest.kt
[s-asturias-miprincipado-sede]: <https://miprincipado.asturias.es/-/dboid-6269000102616541907573?redirect=%2Fweb%2Fsede%2Ftodos-los-servicios-y-tramites>
[t-asturias-miprincipado-sede]: ../../app/src/test/java/dev/junta/firmamobile/profile/AsturiasMiPrincipadoClientAuthProfileTest.kt
[s-caib-seu-electronica]: <https://www.caib.es/sistramitfront/asistente/iniciarTramite.html?tramite=CAIB.SIMPL_DOC.INSTANCIA_GENERICA_SR&version=1&idioma=es&servicioCatalogo=false&idTramiteCatalogo=4213963&parametros=>
[t-caib-seu-electronica]: ../../app/src/test/java/dev/junta/firmamobile/signing/CaibBatchProtocolAdapterTest.kt
[s-canarias-sede]: <https://sede.gobiernodecanarias.org/sede/la_sede>
[t-canarias-sede]: ../../app/src/test/java/dev/junta/firmamobile/signing/CanariasCertificateLoginCadesAdapterTest.kt
[s-cantabria-registro-electronico-comun]: <https://rec.cantabria.es/rec/bienvenida.htm>
[t-cantabria-registro-electronico-comun]: ../../app/src/test/java/dev/junta/firmamobile/signing/CantabriaRecCertificateLoginCadesAdapterTest.kt
[s-castilla-leon-tramita]: <https://presidencia.jcyl.es/QUJU?O=1>
[t-castilla-leon-tramita]: ../../app/src/test/java/dev/junta/firmamobile/profile/SiteProfileCatalogParserTest.kt
[s-castilla-la-mancha-sede]: <https://registrounicociudadanos.jccm.es/registrounicociudadanos/acceso.do?id=SJLZ>
[t-castilla-la-mancha-sede]: ../../app/src/test/java/dev/junta/firmamobile/browser/JccmRegistroOriginSourceTest.kt
[s-catalunya-tramits-peticio-generica]: <https://tramits.gencat.cat/ca/tramits/tramits-temes/Peticio-generica?category=72461610-a82c-11e3-a972-000c29052e2c>
[t-catalunya-tramits-peticio-generica]: ../../app/src/test/java/dev/junta/firmamobile/profile/CatalunyaClientAuthProfileTest.kt
[s-gva-sede]: <https://www.tramita.gva.es/ctt-att-atr/asistente/iniciarTramite.html?tramite=DGM_GEN&version=4&idioma=es&idProcGuc=15602&idSubfaseGuc=SOLICITUD&idCatGuc=PR>
[t-gva-sede]: ../../app/src/test/java/dev/junta/firmamobile/profile/GvaClientAuthProfileTest.kt
[s-extremadura-tramites]: <https://tramites.juntaex.es/>
[t-extremadura-tramites]: ../../app/src/test/java/dev/junta/firmamobile/signing/ExtremaduraBatchProtocolAdapterTest.kt
[s-galicia-sede]: <https://sede.xunta.gal/tramites-e-servizos/solicitude-xenerica>
[t-galicia-sede]: ../../app/src/test/java/dev/junta/firmamobile/profile/XuntaProfileCatalogBindingTest.kt
[s-comunidad-madrid-sede]: <https://gestiona.comunidad.madrid/ereg_virtual_presenta/run/j/InicioDistribuidor.icm>
[t-comunidad-madrid-sede]: ../../app/src/test/java/dev/junta/firmamobile/profile/MadridSedeNavigationProfileTest.kt
[s-murcia-sede]: <https://sede.carm.es/web/pagina?IDCONTENIDO=385&IDTIPO=240&RASTRO=c%24m40293%2C62654%2C40288>
[t-murcia-sede]: ../../tools/tests/test_murcia_public_catalog_contract.py
[s-navarra-sede-registro-general]: <https://www.navarra.es/es/tramites/on/-/line/registro-general-electronico>
[t-navarra-sede-registro-general]: ../../app/src/test/java/dev/junta/firmamobile/profile/NavarraClientAuthProfileTest.kt
[s-euskadi-sede-electronica]: <https://www.euskadi.eus/web01-sedeform/es/x43kToolkitWar/form/fdp?procedureId=1017701&tipoPresentacion=19&language=es>
[t-euskadi-sede-electronica]: ../../app/src/test/java/dev/junta/firmamobile/profile/EuskadiClientAuthProfileTest.kt
[s-la-rioja-oficina-electronica]: <https://ias1.larioja.org/oficinavirtual/presentacion?act_codi=24697>
[t-la-rioja-oficina-electronica]: ../../app/src/test/java/dev/junta/firmamobile/profile/LaRiojaTlsContractTest.kt
[s-ceuta-sede]: <https://sede.ceuta.es/controlador/controlador?modulo=tramites&funcion=applet&tramite=ANI>
[t-ceuta-sede]: ../../app/src/test/java/dev/junta/firmamobile/profile/CeutaProfileCatalogBindingTest.kt
[s-melilla-sede]: <https://sede.melilla.es/sta/CarpetaPublic/doEvent?APP_CODE=STA&PAGE_CODE=CATALOGO&DETALLE=6269000018479610199999>
[t-melilla-sede]: ../../app/src/test/java/dev/junta/firmamobile/signing/MelillaBatchProtocolAdapterTest.kt
