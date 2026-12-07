# Lista de comprobación de una candidata a publicación

Anotar **commit**, **variante**, identificador del trabajo, fecha y resultado de cada paso. «Omitido» o «sin dispositivo» significa pendiente, no aprobado.

| Paso | Condición para darlo por bueno |
| --- | --- |
| Política de fuentes | Ejecutar `PYTHONDONTWRITEBYTECODE=1 python -m unittest discover -s tools/tests -p 'test_*.py'`. El control comprueba los dos únicos puntos de entrada públicos previstos (lanzador y `afirma://`), la configuración de red, la minimización de **release**, sus reglas de conservación, las cinco traducciones y los textos visibles del catálogo. |
| APK real | Comprobar también el **manifiesto combinado del APK release**: las bibliotecas y las variantes pueden introducir componentes que no estaban en el manifiesto principal. Revisar cualquier diferencia en permisos, puntos de entrada, tráfico en claro o depuración. No usar datos de firma reales para estas pruebas. |
| Compilación y análisis | Revisar los trabajos Android de [CI](../../.github/workflows/ci.yml) y Detekt en el commit evaluado, con cero avisos nuevos y sin ampliar el baseline. La variante `optimized` de uso diario **no equivale** a `release` minimizada. |
| Firma tras R8 | En dispositivo de pruebas, identificar el APK **release** instalado. Con certificados/documentos sintéticos, firmar CAdES, PAdES y XAdES y comprobar el resultado con una verificación independiente; registrar las operaciones que la verificación local no admite. Arrancar la app, compilar el test o ejecutar el test contra QA no prueba la firma tras R8. [Alcance de los trabajos](../agents/github-actions-verification.md). |
| Catálogo y privacidad | Revisar el destino real en una entrada delegada, los alias de búsqueda y la ausencia de convocatorias cerradas. Para borrado de datos, comprobar que el mensaje coincide con el alcance, el resultado y la versión del navegador del dispositivo. |
| Uso por la ciudadanía | Probar es/ca/en/eu/gl con fuente al 200 %, TalkBack y pantalla pequeña. Confirmar que «abrir», «identificarse» y «firmar» no se confunden. Ni la paridad de claves ni la ausencia de jerga son una revisión lingüística humana. |
| Cobertura territorial | Usar la [matriz por operación](../compatibility/spain-territories-operations-matrix.md). Un enlace que abre, un login de prueba o una firma local no acreditan que una sede haya registrado un trámite y emitido un justificante. |

Un resultado pendiente de una prueba obligatoria bloquea la afirmación de que esa capacidad está lista. Los cambios intencionados de permisos públicos, minimización o alcance de las pruebas requieren revisión humana, no una excepción silenciosa.
