package dev.junta.firmamobile.formcatalog

// Basado en datos de la Agencia Estatal Boletín Oficial del Estado: https://www.boe.es
// Texto consolidado de carácter meramente informativo. Última actualización: 21/03/2026.
// https://www.boe.es/buscar/act.php?id=BOE-A-1990-23930&tn=1&p=20260321
// Condiciones de reutilización: https://www.boe.es/informacion/aviso_legal/index.php
// RDL 1175/1990, anexo I, sección 1, divisiones 0 a 4.
// Extracto adaptado: códigos y títulos, sin notas ni tarifas. Ver FormCatalogSources.
// Una línea con espacio inicial prolonga el título anterior.
// * señala un desglose que el anexo identifica como meramente informativo.
internal const val IAE_INDUSTRY_ROWS = """
011 Explotación extensiva de ganado bovino
012 Explotación intensiva de ganado bovino de leche
013 Explotación intensiva de ganado bovino de cebo
021 Explotación extensiva de ganado ovino
022 Explotación intensiva de ganado ovino de cría
023 Explotación intensiva de ganado ovino de cebo
024 Explotación de ganado caprino
031 Explotación extensiva de ganado porcino
032 Explotación intensiva de ganado porcino de cría
033 Explotación intensiva de ganado porcino de cebo
041 Avicultura de puesta
041.1 Reproductoras de puesta
041.2 Ponedoras de huevos a partir de los cuatro meses de edad
042 Avicultura de carne
042.1 Reproductoras de carne
042.2 Pollos y patos para carne
042.3 Pavos, faisanes y palmipedas reproductoras
042.4 Pavos, faisanes y palmípedas para carne
042.5 Codornices para carne
051 Cunicultura
061 Explotaciones de ganado caballar, mular y asnal
062 Apicultura
069 Otras explotaciones ganaderas
071 Explotaciones mixtas
111 Extracción, preparación y aglomeración de hulla
111.1 Extracción y preparación de hulla, excepto hulla subbituminosa
111.2 Extracción y preparación de hulla subbituminosa (lignito negro)
111.3 Preparación de hulla en factoría independiente o fuera del perímetro de la concesión o explotación minera
111.4 Aglomeración de hulla
112 Extracción y preparación de antracita
112.1 Extracción y preparación de antracita
112.2 Preparación de antracita en factoría independiente o fuera del perímetro de la concesión o explotación minera
113 Extracción y preparación de lignito pardo
113.1 Extracción y preparación de lignito pardo
113.2 Preparación de lignito pardo en factoría independiente o fuera del perímetro de la concesión o explotación
 minera
114 Fabricación de coque
121 Prospección de petróleo y gas natural y trabajos auxiliares de investigación minera
121.1 Trabajos de testificación por diversos procedimientos en sondeos, determinación de las características de las
 formaciones atravesadas, profundidad y dirección del sondeo, buzamiento y dirección de las formaciones, etc.
121.2 Trabajos para desviación de sondeos y cimentación de pozos, fracturación o acidificación de rocas y pruebas de
 producción
121.3 Trabajos de tomas de medida de presión de fondo de pozos, apertura y cierre de los mismos para realizar
 aquéllas, medición en superficie de temperatura, presión, caudal, etc., y servicios de cable para conexión entre
 elementos en pozo y en superficie
121.9 Otras actividades relacionadas con la prospección de petróleo y gas natural y trabajos auxiliares de
 investigación minera, tales como los de geofísica petrolera, control de geología de sondeos, etc.
122 Extracción y distribución de crudos de petróleo
122.1 Extracción de crudos de petróleo
122.2 Distribución de crudos de petróleo
123 Extracción, depuración y distribución de gas natural
123.1 Extracción y depuración de gas natural
123.2 Distribución de gas natural
124 Extracción de pizarras bituminosas
130 Refino de petróleo
141 Extracción y preparación de minerales radiactivos
142 Preparación de minerales radiactivos en factoría independiente o fuera del perímetro de la concesión o
 explotación minera
143 Transformación de minerales radiactivos y tratamiento y almacenamiento de residuos radiactivos
143.1 Transformación de minerales radiactivos
143.2 Tratamiento de residuos radiactivos
143.3 Almacenamiento de residuos radiactivos
151 Producción, transporte, distribución y comercialización de energía eléctrica
151.1 producción de energía hidroeléctrica
151.2 producción de energía termoeléctrica convencional
151.3 producción de energía electronuclear
151.4 producción de energía no especificada en los epígrafes anteriores, abarcando la energía procedente de mareas,
 energía solar, etc.
151.5 transporte y distribución de energía eléctrica
151.6 Comercialización de energía eléctrica
152 Fabricación, distribución y comercialización de gas
152.1 Fabricación y Distribución de Gas
152.2 Comercialización de Gas
153 Producción y distribución de vapor y agua caliente
161 Captación, tratamiento y distribución de agua para núcleos urbanos
161.1 Captación, tratamiento y distribución de agua para núcleos urbanos
161.2 Captación de agua para su suministro
161.3 Tratamiento de agua para su suministro
161.4 Distribución de agua para núcleos urbanos
162 Fabricación de hielo para la venta
211 Extracción y preparación de minerales de hierro
211.1 Extracción y preparación de minerales férreos
211.2 Preparación de minerales férreos en factoría independiente o fuera del perímetro de la explotación o concesión
 minera
212 Extracción y preparación de minerales metálicos no férreos
212.1 Extracción y preparación de minerales metálicos no férreos
212.2 Preparación de minerales metálicos no férreos en factoría independiente o situada fuera del perímetro de la
 explotación o concesión minera
221 Siderurgia integral
*221.1 Productos siderúrgicos primarios o de cabecera
*221.2 Acero bruto
*221.3 Semiproductos
*221.4 Productos laminados en caliente
*221.5 Productos laminados en frío
*221.6 Productos derivados de los anteriores, incluidos los especificados en el grupo 223
*221.7 Otros productos y subproductos
222 Siderurgia no integral
*222.1 Acero bruto
*222.2 Semiproductos
*222.3 Productos laminados en caliente
*222.4 Productos laminados en frío
*222.5 Productos derivados de los anteriores, incluidos los especificados en el grupo 223
*222.6 Otros productos y subproductos
223 Fabricación de tubos de acero
*223.1 Productos tubulares (tubos y perfiles huecos) de acero sin soldadura
*223.2 Productos tubulares de acero soldados longitudinalmente
*223.3 Productos tubulares de acero soldados helicoidalmente
*223.4 Accesorios para tuberías (excepto de fundición)
224 Trefilado, estirado, perfilado, laminado en frío del acero
*224.1 Alambre de acero
*224.2 Productos calibrados por estirado
*224.3 Productos calibrados por descortezado (torneado)
*224.4 Productos calibrados por rectificado
*224.5 Perfiles conformados en frío
*224.6 Fleje laminado en frío
*224.7 Fleje magnético laminado en frío
*224.8 Fleje recubierto
225 Producción y primera transformación de metales no férreos
225.1 Producción y primera transformación del aluminio
225.2 Producción y primera transformación del cobre
225.9 Producción y primera transformación de otros metales no férreos n.c.o.p.
231 Extracción de materiales de construcción
231.1 Extracción de sustancias arcillosas
231.2 Extracción de rocas y pizarras para la construcción
231.3 Extracción de arenas y gravas para la construcción
231.4 Extracción de yeso
231.9 Extracción de otros materiales de construcción n.c.o.p.
232 Extracción de sales potásicas, fosfatos y nitratos
232.1 Extracción de sales potásicas
232.2 Extracción de fosfatos y nitratos
233 Extracción de sal común
233.1 Extracción de sal marina
233.2 Extracción de sal manantial y sal gema
234 Extracción de piritas y azufre
*234.1 Piritas de hierro sin tostar
*234.2 Azufre natural
239 Extracción de otros minerales no metálicos ni energéticos; turberas
239.1 Extracción de fluorita
239.2 Extracción de turba
239.9 Extracción de otros minerales no metálicos ni energéticos n.c.o.p.
241 Fabricación de productos de tierras cocidas para la construcción (excepto artículos refractarios)
*241.1 Ladrillos, bloques y piezas especiales para forjados
*241.2 Tejas, baldosas y otros materiales de tierras cocidas para la construcción
242 Fabricación de cementos, cales y yeso
242.1 Fabricación de cementos artificiales
242.2 Fabricación de cementos naturales
242.3 Fabricación de cales y yesos
243 Fabricación de materiales de construcción en hormigón, cemento, yeso, escayola y otros
243.1 Fabricación de hormigones preparados
243.2 Fabricación de productos en fibrocemento
243.3 Fabricación de otros artículos derivados del cemento, excepto pavimentos
243.4 Fabricación de pavimentos derivados del cemento
243.5 Fabricación de artículos derivados del yeso y escayola
244 Industrias de la piedra natural
*244.1 Piedra natural triturada y clasificada
*244.2 Piedra natural simplemente tallada y aserrada
*244.3 Piedra elaborada
245 Fabricación de abrasivos
*245.1 Muelas y artículos similares para máquinas y piedras para afilar o pulir a mano
*245.2 Otros abrasivos
246 Industria del vidrio
246.1 Fabricación de vidrio plano
246.2 Fabricación de vidrio hueco
246.3 Fabricación de vidrio técnico
246.4 Fabricación de fibra de vidrio
246.5 Manipulado de vidrio
246.6 Fabricación de fritas y esmaltes cerámicos
247 Fabricación de productos cerámicos
247.1 Fabricación de artículos refractarios
247.2 Fabricación de baldosas para pavimentación o revestimiento sin barnizar ni esmaltar
247.3 Fabricación de baldosas para pavimentación o revestimiento barnizadas o esmaltadas
247.4 Fabricación de vajillas, articulos del hogar y objetos de adorno, de material cerámico
247.5 Fabricación de aparatos sanitarios de loza, porcelana y gres
247.6 Fabricación de aisladores y piezas aislantes de material cerámico para instalaciones eléctricas
247.9 Fabricación de otros artículos cerámicos n.c.o.p.
249 Industrias de otros productos minerales no metálicos n.c.o.p.
*249.1 Productos asfálticos
*249.2 Productos a base de amianto
*249.9 Productos a base de otros minerales no metálicos
251 Fabricación de productos químicos básicos (excepto productos farmacéuticos de base)
251.1 Fabricación de productos quimicos orgánicos de origen petroquímico
251.2 Fabricación de otros productos químicos orgánicos
251.3 Fabricación de productos químicos inorgánicos (incluye la fabricación de gases industriales, excepto gases
 comprimidos)
251.4 Fabricación de primeras materias plásticas
251.5 Fabricación de cauchos y látex sintéticos
251.6 Producción de fibras artificiales y sintéticas
251.7 Fabricación de ácido y anhídrido ftálico y maléico y de ácidos isoftálico y tereftálico
252 Fabricación de productos químicos destinados principalmente a la agricultura
252.1 Fabricación de abonos
252.2 Fabricación de plaguicidas
253 Fabricación de productos químicos destinados principalmente a la industria
253.1 Fabricación de gases comprimidos y de anhídrido carbónico solidificado (hielo seco)
253.2 Fabricación de colorantes y pigmentos
253.3 Fabricación de pinturas, barnices y lacas
253.4 Fabricación de tintas de imprenta
253.5 Tratamiento de aceites y grasas para usos industriales
253.6 Fabricación de aceites esenciales y de sustancias aromáticas, naturales y sintéticas
253.7 Fabricación de colas y gelatinas y de productos auxiliares para la industria textil, del cuero y del caucho
253.8 Fabricación de explosivos
253.9 Fabricación de otros productos químicos de uso industrial n.c.o.p.
254 Fabricación de productos farmacéuticos
254.1 Fabricación de productos farmacéuticos de base
254.2 Fabricación de especialidades y otros productos farmacéuticos
255 Fabricación de otros productos químicos destinados principalmente al consumo final
255.1 Fabricación de jabones comunes, detergentes y lejías
255.2 Fabricación de jabones de tocador y otros productos de perfumería y cosmética
255.3 Fabricación de derivados de ceras y parafinas
255.4 Fabricación de material fotográfico sensible
255.5 Fabricación de artículos pirotécnicos, cerillas y fósforos
255.9 Fabricación de otros productos químicos destinados principalmente al consumo final n.c.o.p.
311 Fundiciones
311.1 Fundición de piezas de hierro y acero
311.2 Fundición de piezas de metales no férreos y sus aleaciones
312 Forja, estampado, embutición, troquelado, corte y repulsado
*312.1 Piezas forjadas
*312.2 Piezas estampadas o troqueladas
*312.3 Piezas embutidas, cortadas o repulsadas
313 Tratamiento y recubrimiento de los metales
*313.1 Tratamiento de los metales (temple, revenido, etc.)
*313.2 Recubrimientos metálicos
*313.9 Tratamientos de protección de los metales n.c.o.p.
314 Fabricación de productos metálicos estructurales
314.1 Carpintería metálica
314.2 Fabricación de estructuras metálicas
315 Construcción de grandes depósitos y calderería gruesa
*315.1 Grandes calderas
*315.2 Grandes depósitos metálicos y otros productos de calderería gruesa
316 Fabricación de herramientas y artículos acabados en metales, con exclusión de material eléctrico
316.1 Fabricación de herramientas manuales
316.2 Fabricación de artículos de ferretería y cerrajería
316.3 Tornillería y fabricación de articulos derivados del alambre
316.4 Fabricación de artículos de menaje
316.5 Fabricación de cocinas, calentadores y aparatos domésticos de calefacción, no eléctricos
316.6 Fabricación de mobiliario metálico
316.7 Fabricación de recipientes y envases metálicos
316.8 Fabricación de armas ligeras y sus municiones
316.9 Fabricación de otros artículos acabados en metales n.c.o.p.
319 Talleres mecánicos independientes
319.1 Mecánica general
319.9 Talleres mecánicos n.c.o.p.
321 Construcción de máquinas agrícolas y tractores agrícolas
321.1 Construcción de máquinas agrícolas
321.2 Construcción de tractores agrícolas
322 Construcción de máquinas para trabajar los metales, la madera y el corcho; útiles, equipos y repuestos para
 máquinas
322.1 Construcción de máquinas para trabajar los metales
322.2 Construcción de máquinas para trabajar la madera y el corcho
322.3 Fabricación de útiles, equipos, piezas y accesorios para máquinas-herramientas
323 Construcción de máquinas para las industrias textiles, del cuero, calzado y vestido
323.1 Construcción de máquinas textiles y sus accesorios
323.2 Construcción de máquinas para las industrias del cuero y calzado
323.3 Fabricación de máquinas de coser
324 Construcción de máquinas y aparatos para las industrias alimenticias, químicas, del plástico y del caucho
324.1 Construcción de máquinas para las industrias alimenticias, de bebidas y del tabaco
324.2 Construcción de máquinas para la industria química
324.3 Construcción de máquinas para las industrias de transformación del caucho y materias plásticas
325 Construcción de máquinas y equipo para minería, construcción y obras públicas, siderurgia y fundición y de
 elevación y manipulación
325.1 Construcción de máquinas y equipo para minería, construcción y obras públicas
325.2 Construcción de máquinas y equipo para las industrias de productos minerales no metálicos
325.3 Construcción de máquinas y equipo para la siderurgia y fundición
325.4 Construcción de maquinaria de elevación y manipulación
326 Fabricación de órganos de transmisión
326.1 Fabricación de engranajes, cadenas de transmisión y otros órganos de transmisión
326.2 Fabricación de rodamientos
329 Construcción de otras máquinas y equipo mecánico
329.1 Construcción de máquinas para las industrias del papel, cartón y artes gráficas
329.2 Construcción de máquinas de lavado y limpieza en seco
329.3 Construcción de motores y turbinas (excepto los destinados al transporte)
329.4 Construcción de maquinaria para la manipulación de fluidos
329.9 Construcción de otras máquinas y equipo mecánico n.c.o.p.
330 Construcción de máquinas de oficina y ordenadores (incluida su instalación)
*330.1 Máquinas de oficina y ordenadores
*330.2 Instalación de máquinas de oficina y ordenadores
341 Fabricación de hilos y cables eléctricos
*341.1 Hilos y cables aislados para comunicaciones
*341.2 Hilos y cables aislados para el transporte de electricidad
*341.3 Hilos y cables aislados para bobinas
*341.4 Cordones flexibles e hilos aislados para portalámparas
*341.5 Hilos y cables aislados para instalaciones de la construcción
*341.9 Otros hilos y cables aislados
342 Fabricación de material eléctrico de utilización y equipamiento
*342.1 Máquinas y aparatos para la producción y transformación de la energía eléctrica
*342.2 Otro material eléctrico de utilización y equipamiento
343 Fabricación de pilas y acumuladores
*343.1 Pilas eléctricas
*343.2 Acumuladores eléctricos
*343.3 Accesorios, partes y piezas sueltas de pilas y acumuladores eléctricos
344 Fabricación de contadores y aparatos de medida, control y verificación eléctricos
345 Fabricación de aparatos electrodomésticos
*345.1 Cocinas, hornos, placas y otros aparatos eléctricos para cocinar
*345.2 Refrigeradores y congeladores de uso doméstico
*345.3 Lavavajillas, lavadoras y secadoras de ropa, de uso doméstico
*345.4 Calentadores eléctricos de agua y aparatos eléctricos para la calefacción de locales
*345.5 Ventiladores y acondicionadores de aire de uso doméstico
*345.6 Aparatos eléctricos auxiliares de cocina
*345.7 Aparatos eléctricos para el cuidado y conservación del hogar
*345.8 Otros aparatos electrodomésticos
*345.9 Accesorios, partes y piezas sueltas de aparatos electrodomésticos
346 Fabricación de lámparas y material de alumbrado
*346.1 Lámparas eléctricas
*346.2 Luminarias para alta intensidad de descarga
*346.3 Artículos de carbón y grafito para usos eléctricos
*346.4 Otro material de alumbrado
*346.5 Accesorios, partes y piezas sueltas de lámparas y material de alumbrado
351 Fabricación de aparatos y equipo de telecomunicación
351.1 Fabricación de aparatos y equipos telefónico y telegráfico
351.2 Fabricación de aparatos y equipo de radiocomunicación, radiodifusión y televisión
352 Fabricación de aparatos y equipo electromédico y de uso profesional y científico
353 Fabricación de aparatos y equipo electrónico de señalización, control y programación
354 Fabricación de componentes electrónicos y circuitos integrados
*354.1 Válvulas y tubos electrónicos y de rayos X
*354.2 Otros componentes electrónicos activos
*354.3 Componentes electrónicos pasivos
*354.4 Accesorios, partes y piezas sueltas de componentes electrónicos y circuitos integrados
355 Fabricación de aparatos receptores, de registro y reproducción de sonido e imagen, grabación de discos y cintas
 magnéticas
355.1 Fabricación de receptores de radio y televisión y aparatos de registro y reproducción de sonido e imagen
355.2 Edición de soportes grabados de sonido, de vídeo y de informática
361 Construcción y montaje de vehículos automóviles y sus motores
*361.1 Automóviles de turismo
*361.2 Autobuses y autocares
*361.3 Camiones
*361.4 Otros vehículos automóviles
*361.5 Motores para vehículos automóviles
*361.6 Chasis con motor para vehículos automóviles
*361.7 Componentes para vehículos automóviles
362 Construcción de carrocerías, remolques y volquetes
*362.1 Carrocerías para vehículos automóviles y remolques
*362.2 Remolques y volquetes
363 Fabricación de equipo, componentes, accesorios y piezas de repuesto para vehículos automóviles
*363.1 Equipo, componentes, accesorios y piezas de repuesto de motores para vehículos automóviles (excepto equipo
 eléctrico)
*363.2 Equipo, componentes, accesorios y piezas de repuesto de carrocerías para vehículos automóviles
*363.9 Otro equipo, componentes, accesorios y piezas de repuesto para vehículos automóviles (excepto equipo
 eléctrico)
371 Construcción naval
*371.1 Buques de casco de acero
*371.2 Buques y embarcaciones de casco de madera
*371.3 Buques y embarcaciones de casco de plástico y otros materiales
*371.4 Artefactos flotantes
*371.5 Motores, turbinas y otra maquinaria de propulsión para buques y embarcaciones
*371.6 Accesorios, partes y piezas sueltas (excepto estructuras metálicas para construcción naval) de buques,
 embarcaciones y artefactos flotantes y su maquinaria de propulsión
372 Reparación y mantenimiento de buques
*372.1 Servicios de reparación y mantenimiento de buques, embarcaciones y artefactos flotantes
*372.2 Servicios de desguace de buques, embarcaciones y artefactos flotantes
381 Construcción, reparación y mantenimiento de material ferroviario
*381.1 Material ferroviario
*381.2 Servicios de reparación y mantenimiento de material ferroviario
382 Construcción, reparación y mantenimiento de aeronaves
*382.1 Aeronaves e ingenios aeronáuticos espaciales
*382.2 Servicios de reparación, revisión y mantenimiento de aeronaves
383 Construcción de bicicletas, motocicletas y sus piezas de repuesto
*383.1 Motocicletas, «scooters» y ciclomotores
*383.2 Bicicletas, triciclos y monociclos (excepto de niño)
*383.3 Vehículos especiales con mecanismos de propulsión
*383.4 Motores para motocicletas, «scooters», ciclomotores y vehículos especiales
*383.5 Accesorios, partes y piezas sueltas de bicicletas y motocicletas
389 Construcción de otro material de transporte n.c.o.p.
*389.1 Remolques agrícolas y vehículos de tracción animal
*389.2 Vehículos accionados a mano
*389.9 Accesorios, partes y piezas sueltas de otro material de transporte n.c.o.p.
391 Fabricación de instrumentos de precisión, medida y control
*391.1 Contadores no eléctricos
*391.2 Instrumentos y aparatos para la navegación y aeronáutica
*391.3 Instrumentos y aparatos de topografía, meteorología, hidrología y geofísica
*391.4 Instrumentos y aparatos de medida, control y regulación de densidad, temperatura, presión, humedad y
 similares
*391.5 Instrumentos y aparatos para ensayos mecánicos de materiales
*391.6 Balanzas de precisión y otros instrumentos y aparatos de medida dimensional de precisión
*391.7 Otros instrumentos y aparatos de precisión, medida y control
*391.8 Accesorios, partes y piezas sueltas de instrumentos y aparatos de precisión, medida y control
392 Fabricación de material médico-quirúrgico y de aparatos ortopédicos
392.1 Fabricación de material médico-quirúrgico
392.2 Fabricación de aparatos de prótesis y ortopedia
393 Fabricación de instrumentos ópticos y material fotográfico y cinematográfico
393.1 Instrumentos ópticos y material fotográfico y cinematográfico (excepto monturas para gafas)
393.2 Fabricación de monturas para gafas (excepto las de plástico)
399 Fabricación de relojes y otros instrumentos n.c.o.p.
*399.1 Relojes y cronógrafos de pulsera y bolsillo
*399.2 Relojes despertadores
*399.3 Relojes de pared y sobremesa
*399.4 Relojes de bordo para coches, barcos, aviones, etcétera
*399.5 Relojes de torre, fachada, estación y análogos y relojes para unificación horaria
*399.6 Aparatos de control, contadores de tiempo y otros instrumentos provistos de mecanismos de relojería
*399.7 Máquinas de reloj montadas
*399.8 Cajas de relojes
*399.9 Accesorios, partes y piezas sueltas de relojes y otros instrumentos n.c.o.p.
411 Fabricación y envasado de aceite de oliva
411.1 Fabricación y envasado de aceite de oliva
411.2 Fabricación de aceite de oliva
411.3 Envasado de aceite de oliva
412 Fabricación de aceites y grasas, vegetales y animales (excepto aceite de oliva)
412.1 Extracción y envasado de aceites de semillas oleaginosas y de orujo de aceituna
412.2 Obtención y envasado de aceites y grasas de animales marinos
412.3 Refinado, hidrogenación, envasado y otros tratamientos similares de cuerpos grasos vegetales y animales
412.4 Obtención y envasado de margarina y grasas alimenticias similares
413 Sacrificio de ganado, preparación y conservas de carne e incubación de aves
413.1 Sacrificio y despiece de ganado en general
413.2 Fabricación de productos cárnicos de todas clases
413.3 Salas de despiece autónomas, industrias de aprovechamiento y transformación de subproductos cárnicos para usos
 industriales y alimentación animal
413.4 Incubación y venta de polluelos recién nacidos, mediante la compra de huevos fértiles
414 Industrias lácteas
414.1 Preparación de leche
414.2 Preparación de leche en conserva
414.3 Fabricación de queso y mantequilla
414.4 Elaboración de helados y similares
415 Fabricación de jugos y conservas vegetales
*415.1 Conservas vegetales
*415.2 Extractos, zumos y otros preparados vegetales
*415.3 Limpieza, clasificación y envase de frutas y otros productos vegetales
416 Fabricación de conservas de pescado y otros productos marinos
*416.1 Conservas de pescado y otros productos marinos
*416.2 Productos residuales de la preparación y conservación de pescado y otros productos marinos
417 Fabricación de productos de molinería
417.1 Fabricación de harinas y sémolas
417.2 Fabricación de otros productos de molinería
418 Fabricación de pastas alimenticias y productos amiláceos
418.1 Fabricación de pastas alimenticias
418.2 Fabricación de productos amiláceos
419 Industrias del pan, bollería, pastelería y galletas
419.1 Industria del pan y de la bollería
419.2 Industrias de la bollería, pastelería y galletas
419.3 Industrias de elaboración de masas fritas
420 Industria del azúcar
*420.1 Azúcar y jarabes de azúcar
*420.2 Productos residuales de la industria del azúcar
421 Industria del cacao, chocolate y productos de confitería
421.1 Industria del cacao y chocolate
421.2 Elaboración de productos de confitería
422 Industrias de productos para la alimentación animal (incluidas las harinas de pescado)
422.1 Forrajes deshidratados, melazados, etc., para la alimentación animal
422.2 Harinas de pescado y subproductos animales, productos derivados del reciclaje y transformación de residuos
 alimenticios y otros preparados para la elaboración de piensos
422.3 Elaboración de piensos compuestos de cualquier clase, a excepción de los incluidos en el epígrafe 422.4
422.4 Elaboración de piensos compuestos para perros, gatos y otros animales familiares
423 Elaboración de productos alimenticios diversos
423.1 Elaboración de café y té y sucedáneos de café
423.2 Elaboración de sopas preparadas, extractos y condimentos
423.3 Elaboración de productos dietéticos y de régimen
423.9 Elaboración de otros productos alimenticios n.c.o.p.
424 Industrias de alcoholes etílicos de fermentación
424.1 Destilación y rectificación de alcoholes
424.2 Obtención de aguardientes naturales
424.3 Obtención de aguardientes compuestos, licores y aperitivos no procedentes de vino
425 Industria vinícola
425.1 Elaboración y crianza de vinos
425.2 Elaboración de vinos espumosos
425.3 Elaboración de otros vinos especiales
425.9 Otras industrias vinícolas n.c.o.p.
426 Sidrerías
*426.1 Sidra y otras bebidas fermentadas similares
*426.2 Productos residuales de sidrerías
427 Fabricación de cerveza y malta cervecera
*427.1 Cerveza y malta cervecera
*427.2 Subproductos y productos residuales de la fabricación de cerveza
428 Industria de las aguas minerales, aguas gaseosas y otras bebidas analcohólicas
428.1 Preparación y envasado de aguas minerales naturales
428.2 Fabricación de aguas gaseosas y otras bebidas analcohólicas
429 Industria del tabaco
429.1 Elaboración de cigarros y cigarrillos y otros productos de tabaco
429.2 Primera transformación del tabaco sin elaboración de cigarros, cigarrillos, picadura, etc.
431 Industria del algodón y sus mezclas
431.1 Preparación de las fibras de algodón (desmotado, cardado, peinado)
431.2 Hilado y retorcido del algodón y sus mezclas
431.3 Tejido del algodón y sus mezclas
432 Industria de la lana y sus mezclas
432.1 Preparación de las fibras de lana (clasificación, lavado, cardado, peinado)
432.2 Hilado y retorcido de la lana y sus mezclas
432.3 Tejido de la lana y de sus mezclas
433 Industria de la seda natural y sus mezclas y de las fibras artificiales y sintéticas
*433.1 Productos de la industria de la seda natural y sus mezclas
*433.2 Preparación, hilado y tejido de las fibras artificiales y sintéticas
434 Industria de las fibras duras y sus mezclas
*434.1 Fibras duras preparadas para el hilado
*434.2 Subproductos y productos residuales de la preparación de las fibras duras
*434.3 Hilados y retorcidos de fibras duras y sus mezclas
*434.4 Tejidos de fibras duras y sus mezclas
435 Fabricación de géneros de punto
435.1 Fabricación de géneros de punto en pieza
435.2 Fabricación de calcetería
435.3 Fabricación de prendas interiores y ropa de dormir de punto
435.4 Fabricación de prendas exteriores de punto
436 Acabado de textiles
*436.1 Textiles blanqueados
*436.2 Textiles teñidos
*436.3 Textiles estampados
*436.9 Textiles aprestados, mercerizados o acabados de otra forma
437 Fabricación de alfombras y tapices y de tejidos impregnados
437.1 Fabricación de alfombras y tapices
437.2 Fabricación de tejidos impregnados
439 Otras industrias textiles
439.1 Cordelería
439.2 Fabricación de fieltros, tules, encajes, pasamanería, etc.
439.3 Fabricación de textiles con fibras de recuperación
439.9 Otras industrias textiles n.c.o.p.
441 Curtición y acabado de cueros y pieles
*441.1 Cueros y pieles no acabadas
*441.2 Cueros y pieles acabadas
*441.3 Cueros y pieles regeneradas, subproductos y productos residuales de la curtición
442 Fabricación de artículos de cuero y similares
442.1 Fabricación de artículos de marroquinería y viajes
442.2 Fabricación de guantes de piel
442.9 Fabricación de otros artículos de cuero n.c.o.p.
451 Fabricación en serie de calzado (excepto el de caucho y madera)
*451.1 Productos intermedios para la fabricación de calzado y servicios de acabado
*451.2 Calzado de calle fabricado en serie
*451.3 Zapatillas de casa, calzados especiales, polainas y similares, fabricados en serie
*451.4 Recortes y desperdicios de cuero de todas procedencias
452 Fabricación de calzado de artesanía y a medida (incluido el calzado ortopédico)
*452.1 Calzado de artesanía y a medida
*452.2 Calzado ortopédico
453 Confección en serie de toda clase de prendas de vestir y sus complementos
454 Confección a medida de prendas de vestir y sus complementos
*454.1 Prendas de vestir hechas a medida
*454.2 Sombreros y accesorios para el vestido hechos a medida
455 Confección de otros artículos con materias textiles
455.1 Confección de artículos textiles para el hogar y tapicería
455.9 Confección de otros artículos con materias textiles n.c.o.p.
456 Industria de la peletería
456.1 Peletería natural
456.2 Peletería artificial
461 Aserrado y preparación industrial de la madera (aserrado, cepillado, pulido, lavado, etc.)
*461.1 Productos del aserrado y preparación industrial de la madera
*461.2 Productos residuales del aserrado y preparación industrial de la madera
462 Fabricación de productos semielaborados de madera (chapas, tableros, maderas mejoradas, etc.)
462.1 Chapas de madera
462.2 Maderas chapadas, contrachapadas y tableros celulares
462.3 Tableros y paneles de fibras y de partículas
462.4 Maderas mejoradas
463 Fabricación en serie de piezas de carpintería, parquet y estructuras de madera para la construcción
*463.1 Puertas y ventanas de madera
*463.2 Parqué, entarimado y adoquines de madera
*463.3 Otras piezas de carpintería para la construcción
*463.4 Elementos estructurales y construcciones prefabricadas de madera
464 Fabricación de envases y embalajes de madera
*464.1 Envases y embalajes industriales de madera (excepto tonelería)
*464.2 Tonelería
*464.3 Estuches, baúles, maletas y otros envases de madera
465 Fabricación de objetos diversos de madera (excepto muebles)
*465.1 Objetos de madera de uso doméstico y decorativo
*465.2 Herramientas, mangos, monturas y artículos similares de madera
*465.3 Artículos de madera para la fabricación y conservación del calzado
*465.4 Artículos de madera para la industria textil
*465.5 Calzado de madera
*465.6 Harina y lana de madera
*465.9 Otros objetos diversos de madera (excepto muebles) n.c.o.p.
466 Fabricación de productos de corcho
*466.1 Productos de corcho
*466.2 Productos residuales de la fabricación de artículos de corcho
467 Fabricación de artículos de junco y caña, cestería, brochas, cepillos, etc. (excepto muebles)
*467.1 Artículos de materias trenzables
*467.2 Cepillos, brochas, escobas y artículos similares
468 Industria del mueble de madera
468.1 Fabricación de mobiliario de madera para el hogar
468.2 Fabricación de mobiliario de madera escolar y de oficina
468.3 Fabricación de muebles diversos de madera, junco, mimbre y caña
468.4 Fabricación de ataúdes
468.5 Actividades anexas a la industria del mueble (acabado, barnizado, tapizado, dorado, etc.)
471 Fabricación de pasta papelera
*471.1 Pasta papelera
*471.2 Subproductos y productos residuales de la fabricación de la pasta papelera
472 Fabricación de papel y cartón
*472.1 Papel y cartón
*472.2 Productos residuales de la fabricación y transformación del papel y cartón
473 Transformación de papel y cartón
473.1 Fabricación de cartón ondulado y artículos de cartón ondulado
473.2 Fabricación de otros artículos de envase y embalaje en papel y cartón
473.3 Fabricación de artículos de oficina, escritorio, etc., de papel y cartón
473.4 Fabricación de artículos de decoración y de uso doméstico de papel y cartón
473.9 Fabricación de otros manipulados de papel y cartón n.c.o.p.
474 Artes gráficas (impresión gráfica)
*474.1 Impresión de textos o imágenes por cualquier procedimiento o sistema
*474.2 Impresión de prensa diaria por cualquier procedimiento
*474.3 Reproducción de textos o imágenes por procedimientos tales como multicopistas, fotocopias por procedimientos
 fotográficos y electroestáticos, sistemas de reproducción de planos, etc.
475 Actividades anexas a las artes gráficas
*475.1 Estereotipia, galvanotipia y galvanoplastia, fabricados de goma y caucho, fabricación de rodillos y de otros
 elementos dedicados a los procesos de impresión
*475.2 Composición de textos por cualquier procedimiento
*475.3 Reproducción de textos o imágenes destinados a la impresión
*475.4 Encuadernación
476 Edición
476.1 Edición de libros
476.2 Edición de periódicos y revistas
476.9 Otras ediciones n.c.o.p.
481 Transformación del caucho
481.1 Fabricación de cubiertas y cámaras
481.2 Recauchutado y reconstrucción de cubiertas
481.9 Fabricación de otros artículos de caucho n.c.o.p.
482 Transformación de materias plásticas
482.1 Fabricación de productos semielaborados de materias plásticas
482.2 Fabricación de artículos acabados de materias plásticas
491 Joyería y bisutería
491.1 Joyería
491.2 Bisutería
492 Fabricación de instrumentos de música
*492.1 Instrumentos de cuerda de teclado
*492.2 Instrumentos de viento de teclado
*492.3 Instrumentos de cuerda
*492.4 Instrumentos de viento
*492.5 Instrumentos de percusión
*492.6 Instrumentos musicales electrónicos
*492.7 Otros instrumentos musicales
*492.8 Partes, piezas sueltas y accesorios de instrumentos musicales
493 Laboratorios fotográficos y cinematográficos
*493.1 Películas y copias cinematográficas reveladas
*493.2 Placas, películas fotográficas negativas y diapositivas reveladas
*493.3 Copias fotográficas y ampliaciones
494 Fabricación de juegos, juguetes y artículos de deporte
494.1 Fabricación de juegos, juguetes y artículos de puericultura
494.2 Fabricación de artículos de deporte
495 Industrias manufactureras diversas
495.1 Fabricación de artículos de escritorio
495.9 Fabricación de otros artículos n.c.o.p.
"""
