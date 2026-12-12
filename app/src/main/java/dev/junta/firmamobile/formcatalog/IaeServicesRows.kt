package dev.junta.firmamobile.formcatalog

// Basado en datos de la Agencia Estatal Boletín Oficial del Estado: https://www.boe.es
// Texto consolidado de carácter meramente informativo. Última actualización: 21/03/2026.
// https://www.boe.es/buscar/act.php?id=BOE-A-1990-23930&tn=1&p=20260321
// Condiciones de reutilización: https://www.boe.es/informacion/aviso_legal/index.php
// RDL 1175/1990, anexo I, sección 1, divisiones 5 a 9.
// Extracto adaptado: códigos y títulos, sin notas ni tarifas. Ver FormCatalogSources.
// Una línea con espacio inicial prolonga el título anterior.
// * señala un desglose que el anexo identifica como meramente informativo.
internal const val IAE_SERVICES_ROWS = """
501 Edificación y obra civil
501.1 Construcción completa, reparación y conservación de edificaciones
501.2 Construcción completa, reparación y conservación de obras civiles
501.3 Albañilería y pequeños trabajos de construcción en general
502 Consolidación y preparación de terrenos, demoliciones, perforaciones para alumbramiento de aguas, cimentaciones
 y pavimentaciones
502.1 Demoliciones y derribos en general
502.2 Consolidación y preparación de terrenos para la construcción de edificaciones, incluidos sistemas de
 agotamiento y dragados
502.3 Consolidación y preparación de terrenos para la realización de obras civiles, incluidos sistemas de
 agotamiento y dragados
502.4 Cimentaciones y pavimentaciones para la construcción de edificaciones
502.5 Cimentaciones y pavimentaciones en obras civiles
502.6 Perforaciones para alumbramientos de aguas
503 Preparación y montaje de estructuras y cubiertas, postes y torres metálicas, carriles, compuertas, grúas, etc.
503.1 Preparación y montaje de estructuras y cubiertas y cubriciones en edificaciones
503.2 Preparación y montaje de estructuras y cubiertas y cubriciones en obras civiles
503.3 Montaje e instalación de estructuras metálicas para transportes, puertos, obras hidráulicas, puentes, postes y
 torres metálicas, carriles, etc.
503.4 Elaboración de obra en piedra natural o artificial, o con materiales para la construcción, siempre que no se
 empleen máquinas movidas mecánicamente ni más de cuatro obreros
504 Instalaciones y montajes
504.1 Instalaciones eléctricas en general. Instalación de redes telegráficas, telefónicas, telefonía sin hilos y
 televisión. Instalaciones de sistemas de balización de puertos y aeropuertos
504.2 Instalaciones de fontanería
504.3 Instalaciones de frío, calor y acondicionamiento de aire
504.4 Instalación de pararrayos y similares
504.5 Montaje e instalación de cocinas de todo tipo y clase, con todos sus accesorios, para todo uso, menos el
 industrial
504.6 Montaje e instalación de aparatos elevadores de cualquier clase y tipo
504.7 Instalaciones telefónicas, telegráficas, telegráficas sin hilos y de televisión, en edificios y construcciones
 de cualquier clase
504.8 Montajes metálicos e instalaciones industriales completas, sin vender ni aportar la maquinaria ni los
 elementos objeto de la instalación o montaje
505 Acabado de obras
505.1 Revestimientos exteriores e interiores de todas clases y en todo tipo de obras
505.2 Solados y pavimentos de todas clases y en cualquier tipo de obras
505.3 Preparación y colocación de solados y pavimentos de madera de cualquier clase
505.4 Colocación de aislamientos fónicos, térmicos y acústicos de cualquier clase y para cualquier tipo de obras;
 impermeabilización en todo tipo de edificios y construcciones por cualquier procedimiento
505.5 Carpintería y cerrajería
505.6 Pintura de cualquier tipo y clase y revestimientos con papel, tejidos o plásticos y terminación y decoración
 de edificios y locales
505.7 Trabajos en yeso y escayola y decoración de edificios y locales
506 Servicios auxiliares de la construcción y dragados
506.0 Instalación de andamios, cimbras, encofrados, etc., incluso para usos distintos de la construcción
507 Construcción, reparación y conservación de toda clase de obras
508 Agrupaciones y uniones temporales de empresas
611 Comercio al por mayor de toda clase de mercancías especificadas en los grupos 612 al 617 y 619
612 Comercio al por mayor de materias primas agrarias, productos alimenticios, bebidas y tabacos
612.1 Comercio al por mayor de toda clase de productos alimenticios, bebidas y tabacos especificados en los
 epígrafes 612.2 a 612.7 y 612.9
612.2 Comercio al por mayor de cereales, simientes, plantas, abonos, sustancias fertilizantes, plaguicidas, animales
 vivos, tabaco en rama, alimentos para el ganado y materias primas marinas (peces vivos, algas, esponjas, conchas,
 etc.)
612.3 Comercio al por mayor de frutas y frutos, verduras, patatas, legumbres frescas y hortalizas
612.4 Comercio al por mayor de carnes, productos y derivados cárnicos elaborados, huevos, aves y caza
612.5 Comercio al por mayor de leche, productos lácteos, miel, aceites y grasas comestibles
612.6 Comercio al por mayor de bebidas y tabaco
612.7 Comercio al por mayor de vinos y vinagres del país
612.8 Comercio al por mayor de pescados y otros productos de la pesca y de la acuicultura
612.9 Comercio al por mayor de otros productos alimenticios, helados de todas clases, etc.
613 Comercio al por mayor de textiles, confección, calzado y artículos de cuero
613.1 Comercio al por mayor de toda clase de productos textiles, de confección, calzado y artículos de cuero
 especificados en los epígrafes 613.2 al 613.5 y 613.9
613.2 Comercio al por mayor de tejidos por metros, textiles para el hogar y alfombras
613.3 Comercio al por mayor de prendas exteriores de vestir
613.4 Comercio al por mayor de calzado, peletería, artículos de cuero y marroquinería
613.5 Comercio al por mayor de camisería, lencería, mercería y géneros de punto
613.9 Comercio al por mayor de accesorios del vestido y otros productos textiles n.c.o.p.
614 Comercio al por mayor de productos farmacéuticos, de perfumería y para el mantenimiento y funcionamiento del
 hogar
614.1 Comercio al por mayor de productos farmacéuticos y medicamentos
614.2 Comercio al por mayor de productos de perfumería, droguería, higiene y belleza
614.3 Comercio al por mayor de productos para el mantenimiento y funcionamiento del hogar
614.4 Comercio al por mayor de productos zoosanitarios
615 Comercio al por mayor de artículos de consumo duradero
615.1 Comercio al por mayor de vehículos, motocicletas, bicicletas y sus accesorios
615.2 Comercio al por mayor de muebles
615.3 Comercio al por mayor de aparatos electrodomésticos y ferretería
615.4 Comercio al por mayor de aparatos y materiales radioeléctricos y electrónicos
615.5 Comercio al por mayor de obras de arte y antigüedades
615.6 Galerías de Arte
615.9 Comercio al por mayor de otros artículos de consumo duradero no especificados en los epígrafes anteriores
616 Comercio al por mayor interindustrial de la minería y la química
616.1 Comercio al por mayor de carbón
616.2 Comercio al por mayor de hierro y acero
616.3 Comercio al por mayor de minerales
616.4 Comercio al por mayor de metales no férreos en bruto y productos semielaborados
616.5 Comercio al por mayor de petróleo y lubricantes
616.6 Comercio al por mayor de productos químicos industriales
616.9 Otro comercio al por mayor interindustrial de la minería y química no especificado en los epígrafes anteriores
617 Otro comercio al por mayor interindustrial (excepto de la minería y de la química)
617.1 Comercio al por mayor de fibras textiles brutas y productos semielaborados
617.2 Comercio al por mayor de cueros y pieles en bruto
617.3 Comercio al por mayor de madera y corcho
617.4 Comercio al por mayor de materiales de construcción, vidrio y artículos de instalación
617.5 Comercio al por mayor de maquinaria para la madera y el metal
617.6 Comercio al por mayor de maquinaria agrícola
617.7 Comercio al por mayor de maquinaria textil
617.8 Comercio al por mayor de máquinas y material de oficina
617.9 Comercio al por mayor interindustrial (excepto minería y química) de otros productos, maquinaria y material
 n.c.o.p.
618 Comerciales exportadoras y comercio al por mayor en zonas y depósitos francos
618.1 Comerciales exportadoras (exportación de toda clase de mercancías)
618.2 Comercio al por mayor de toda clase de mercancías, exclusivamente dentro de las zonas y depósitos francos con
 productos en ellos consignados y que se limite exclusivamente al aprovisionamiento de buques extranjeros y
 españoles de gran cabotaje y altura, así como al de aeronaves extranjeras y españolas del servicio internacional,
 ya en forma directa, ya a través de una previa exportación al extranjero
619 Otro comercio al por mayor no especificado en los grupos 612 al 618
619.1 Comercio al por mayor de juguetes y artículos de deporte
619.2 Comercio al por mayor de aparatos e instrumentos médicos, ortopédicos, ópticos y fotográficos
619.3 Comercio al por mayor de metales preciosos, artículos de joyería, bisutería y de relojería
619.4 Comercio al por mayor de productos de papel y cartón
619.5 Comercio al por mayor de artículos de papelería y escritorio, artículos de dibujo y bellas artes
619.6 Comercio al por mayor de libros, periódicos y revistas
619.7 Comercio al por mayor de instrumentos de precisión, medida y similares
619.8 Compraventa de ganado
619.9 Comercio al por mayor de otros productos n.c.o.p.
621 Comercio al por mayor de chatarra y metales de desecho férreos y no férreos
622 Comercio al por mayor de otros productos de recuperación
623 Recuperación y comercio de residuos fuera de establecimiento permanente
631 Intermediarios del comercio
641 Comercio al por menor de frutas, verduras, hortalizas y tubérculos
642 Comercio al por menor de carnes y despojos; de productos y derivados cárnicos elaborados; de huevos, aves,
 conejos de granja, caza y de productos derivados de los mismos
642.1 Comercio al por menor de carnes y despojos; de productos y derivados cárnicos elaborados; de huevos, aves,
 conejos de granja, caza y de productos derivados de los mismos
642.2 Comercio al por menor, en dependencias de venta de carnicerías-charcuterías, de carnes frescas y congeladas,
 despojos y toda clase de productos y derivados cárnicos; de huevos, aves, conejos de granja, caza y de productos
 derivados de los mismos
642.3 Comercio al por menor, en dependencias de venta de carnicerías-salchicherías, de carnes frescas y congeladas,
 despojos, productos procedentes de industrias cárnicas y productos cárnicos frescos, crudos, adobados, tocino
 salado, embutidos de sangre (morcillas) y aquellos otros tradicionales de estas características para los que estén
 autorizados; así como de huevos, aves, conejos de granja, caza y de productos derivados de los mismos
642.4 Comercio al por menor, en carnicerías, de carnes frescas y congeladas, despojos y productos y derivados
 cárnicos elaborados; así como de huevos, aves, conejos de granja, caza y de productos derivados de los mismos
642.5 Comercio al por menor de huevos, aves, conejos de granja, caza y de productos derivados de los mismos
642.6 Comercio al por menor, en casquerías, de vísceras y despojos procedentes de animales de abasto, frescos y
 congelados
643 Comercio al por menor de pescados y otros productos de la pesca y de la acuicultura y de caracoles
643.1 Comercio al por menor de pescados y otros productos de la pesca y de la acuicultura y de caracoles
643.2 Comercio al por menor de bacalao y otros pescados en salazón
644 Comercio al por menor de pan, pastelería, confitería y similares y de leche y productos lácteos
644.1 Comercio al por menor de pan, pastelería, confitería y similares y de leche y productos lácteos
644.2 Despachos de pan, panes especiales y bollería
644.3 Comercio al por menor de productos de pastelería, bollería y confitería
644.4 Comercio al por menor de helados
644.5 Comercio al por menor de bombones y caramelos
644.6 Comercio al por menor de masas fritas, con o sin coberturas o rellenos, patatas fritas, productos de
 aperitivo, frutos secos, golosinas, preparados de chocolate y bebidas refrescantes
645 Comercio al por menor de vinos y bebidas de todas clases
646 Comercio al por menor de labores de tabaco y de artículos de fumador
646.1 Comercio al por menor de labores de tabaco de todas clases y formas en expendedurías generales, especiales e
 interiores
646.2 Comercio al por menor de labores de tabaco de todas clases y formas en extensiones transitorias de
 expendedurías generales
646.3 Comercio al por menor de labores de tabaco de todas clases y formas en expendedurías de carácter
 complementario
646.4 Comercio al por menor de labores de tabaco, realizado por establecimientos mercantiles, en régimen de
 autorizaciones de venta con recargo
646.5 Comercio al por menor de labores de tabaco, realizado a través de máquinas automáticas, en régimen de
 autorizaciones de venta con recargo
646.6 Comercio al por menor de tabacos de todas clases y formas, en localidades donde no esté estancada la venta
646.7 Comercio al por menor de labores de tabaco realizado por minusválidos físicos titulares de autorizaciones
 especiales
646.8 Comercio al por menor de artículos para fumadores
647 Comercio al por menor de productos alimenticios y bebidas en general
647.1 Comercio al por menor de cualquier clase de productos alimenticios y de bebidas en establecimientos con
 vendedor
647.2 Comercio al por menor de cualquier clase de productos alimenticios y de bebidas, en régimen de autoservicio o
 mixto en establecimientos cuya sala de ventas tenga una superficie inferior a 120 metros cuadrados
647.3 Comercio al por menor de cualquier clase de productos alimenticios y de bebidas, en régimen de autoservicio o
 mixto en superservicios, denominados así cuando la superficie de su sala de ventas se halle comprendida entre 120 y
 399 metros cuadrados
647.4 Comercio al por menor de cualquier clase de productos alimenticios y bebidas, en régimen de autoservicio o
 mixto en supermercados, denominados así cuando la superficie de su sala de ventas sea igual o superior a 400 metros
 cuadrados
647.5 Suministro de productos alimenticios y bebidas, excluido el tabaco, a través de máquinas expendedoras
651 Comercio al por menor de productos textiles, confección, calzado, pieles y artículos de cuero
651.1 Comercio al por menor de productos textiles, confecciones para el hogar, alfombras y similares y artículos de
 tapicería
651.2 Comercio al por menor de toda clase de prendas para el vestido y tocado
651.3 Comercio al por menor de lencería y corsetería
651.4 Comercio al por menor de artículos de mercería y paquetería
651.5 Comercio al por menor de prendas especiales
651.6 Comercio al por menor de calzado, artículos de piel e imitación o productos sustitutivos, cinturones,
 carteras, bolsos, maletas y artículos de viaje en general
651.7 Comercio al por menor de confecciones de peletería
652 Comercio al por menor de medicamentos y de productos farmacéuticos; comercio al por menor de artículos de
 droguería y limpieza; perfumería y cosméticos de todas clases y de productos químicos en general; comercio al por
 menor de hierbas y plantas en herbolarios
652.1 Farmacias: Comercio al por menor de medicamentos, productos sanitarios y de higiene personal
652.2 Comercio al por menor de productos de droguería, perfumería y cosmética, limpieza, pinturas, barnices,
 disolventes, papeles y otros productos para la decoración y de productos químicos
652.3 Comercio al por menor de productos de perfumería y cosmética, y de artículos para la higiene y el aseo
 personal
652.4 Comercio al por menor de plantas y hierbas en herbolarios
653 Comercio al por menor de artículos para el equipamiento del hogar y la construcción
653.1 Comercio al por menor de muebles (excepto los de oficina)
653.2 Comercio al por menor de material y aparatos eléctricos, electrónicos, electrodomésticos y otros aparatos de
 uso doméstico accionados por otro tipo de energía distinta de la eléctrica, así como de muebles de cocina
653.3 Comercio al por menor de artículos de menaje, ferretería, adorno, regalo o reclamo (incluyendo bisutería y
 pequeños electrodomésticos)
653.4 Comercio al por menor de materiales de construcción y de artículos y mobiliario de saneamiento
653.5 Comercio al por menor de puertas, ventanas y persianas, molduras y marcos, tarimas y parqué-mosaico, cestería
 y artículos de corcho
653.6 Comercio al por menor de artículos de «bricolaje»
653.9 Comercio al por menor de otros artículos para el equipamiento del hogar n.c.o.p.
654 Comercio al por menor de vehículos terrestres, aeronaves y embarcaciones y de maquinaria, accesorios y piezas de
 recambio
654.1 Comercio al por menor de vehículos terrestres
654.2 Comercio al por menor de accesorios y piezas de recambio para vehículos terrestres
654.3 Comercio al por menor de vehículos aéreos
654.4 Comercio al por menor de vehículos fluviales y marítimos de vela o motor y deportivos
654.5 Comercio al por menor de toda clase de maquinaria (excepto aparatos del hogar, de oficina, médicos,
 ortopédicos, ópticos y fotográficos)
654.6 Comercio al por menor de cubiertas, bandas o bandajes y cámaras de aire para toda clase de vehículos
655 Comercio al por menor de combustibles, carburantes y lubricantes
655.1 Comercio al por menor de combustibles de todas clases, excepto gases y carburantes
655.2 Comercio al por menor de gases combustibles de todas clases
655.3 Comercio al por menor de carburantes para el surtido de vehículos y aceites y grasas lubricantes
656 Comercio al por menor de bienes usados tales como muebles, prendas y enseres ordinarios de uso doméstico
657 Comercio al por menor de instrumentos musicales en general, así como de sus accesorios
659 Otro comercio al por menor
659.1 Comercio al por menor de sellos, monedas, medallas conmemorativas, billetes para coleccionistas, obras de arte
 y antigüedades, minerales sueltos o en colecciones, fósiles, insectos, conchas, plantas y animales disecados
659.2 Comercio al por menor de muebles de oficina y de máquinas y equipos de oficina
659.3 Comercio al por menor de aparatos e instrumentos médicos, ortopédicos, ópticos y fotográficos
659.4 Comercio al por menor de libros, periódicos, artículos de papelería y escritorio, y artículos de dibujo y
 bellas artes
659.5 Comercio al por menor de artículos de joyería, relojería, platería y bisutería
659.6 Comercio al por menor de juguetes, artículos de deporte, prendas deportivas de vestido, calzado y tocado,
 armas, cartuchería y artículos de pirotecnia
659.7 Comercio al por menor de semillas, abonos, flores y plantas y pequeños animales
659.8 Comercio al por menor denominado «sex-shop»
659.9 Comercio al por menor de otros productos no especificados en esta Agrupación, excepto los que deban
 clasificarse en el epígrafe 653.9
661 Comercio mixto o integrado en grandes superficies
661.1 Comercio en grandes almacenes, entendiendo por tales aquellos establecimientos que ofrecen un surtido amplio
 y, en general, profundo de varias gamas de productos (principalmente artículos para el equipamiento del hogar,
 confección, calzado, perfumería, alimentación, etc.), presentados en departamentos múltiples; en general con la
 asistencia de un personal de venta y que ponen además diversos servicios a disposición de los clientes
661.2 Comercio en hipermercados, entendiendo por tales aquellos establecimientos que ofrecen principalmente en
 autoservicio un amplio surtido de productos alimenticios y no alimenticios de gran venta, que disponen,
 normalmente, de estacionamientos y ponen además diversos servicios a disposición de los clientes
661.3 Comercio en almacenes populares, entendiendo por tales aquellos establecimientos que ofrecen en secciones
 múltiples y venden en autoservicio o en preselección un surtido relativamente amplio y poco profundo de bienes de
 consumo, con una gama de precios baja y un servicio reducido
661.9 Otro comercio mixto o integrado en grandes superficies, entendiendo por tal el realizado de forma
 especializada en establecimientos con una superficie útil para la exposición y venta al público igual o superior a
 los 2.500 m² de productos tales como los relacionados con el bricolaje y el equipamiento del hogar, mobiliario para
 el hogar y la oficina, artículos electrónicos y electrodomésticos, artículos para el automóvil, artículos para el
 deporte u otros
662 Comercio mixto o integrado al por menor
662.1 Comercio al por menor de toda clase de artículos en economatos y cooperativas de consumo
662.2 Comercio al por menor de toda clase de artículos, incluyendo alimentación y bebidas, en establecimientos
 distintos de los especificados en el grupo 661 y en el epígrafe 662.1
663 Comercio al por menor fuera de un establecimiento comercial permanente (ambulancia, mercadillos y mercados
 ocasionales o periódicos)
663.1 Comercio al por menor fuera de un establecimiento comercial permanente de productos alimenticios, incluso
 bebidas y helados
663.2 Comercio al por menor fuera de un establecimiento comercial permanente de artículos textiles y de confección
663.3 Comercio al por menor fuera de un establecimiento comercial permanente de calzado, pieles y artículos de cuero
663.4 Comercio al por menor fuera de un establecimiento comercial permanente de artículos de droguería y cosméticos
 y de productos químicos en general
663.9 Comercio al por menor fuera de un establecimiento comercial permanente de otras clases de mercancías n.c.o.p.
664 Comercio en régimen de expositores en depósito y mediante aparatos automáticos
664.1 Venta de toda clase de artículos diversos en régimen de expositores en depósito
664.2 Puntos de recarga de vehículos eléctricos
664.9 Comercio al por menor de artículos diversos n.c.o.p. mediante aparatos automáticos, excepto alimentación,
 bebidas y tabaco
665 Comercio al por menor por correo o por catálogo de productos diversos
671 Servicios en restaurantes
671.1 De cinco tenedores
671.2 De cuatro tenedores
671.3 De tres tenedores
671.4 De dos tenedores
671.5 De un tenedor
672 En cafeterías
672.1 De tres tazas
672.2 De dos tazas
672.3 De una taza
673 En cafés y bares, con y sin comida
673.1 De categoría especial
673.2 otros cafés y bares
674 Servicios especiales de restaurante, cafetería y café-bar
674.1 Servicio en vehículos de tracción mecánica
674.2 Servicio en ferrocarriles de cualquier clase
674.3 Servicio en barcos
674.4 Servicio en aeronaves
674.5 Servicios que se presten en sociedades, círculos, casinos, clubes y establecimientos análogos
674.6 Servicios establecidos en teatros y demás espectáculos que únicamente permanecen abiertos durante las horas
 del espectáculo, excepto los bailes y similares
674.7 Servicios que se prestan en parques o recintos feriales clasificados en el Epígrafe 989.3 de esta Sección 1.ª
 de las Tarifas
675 Servicios en quioscos, cajones, barracas u otros locales análogos, situados en mercados o plazas de abastos, al
 aire libre en la vía pública o jardines
676 Servicios en chocolaterías, heladerías y horchaterías
677 Servicios prestados por los establecimientos clasificados en los grupos 671, 672, 673, 681 y 682 de las
 agrupaciones 67 y 68, realizados fuera de dichos establecimientos. Otros servicios de alimentación
677.1 Servicios prestados por los establecimientos clasificados en los grupos 671, 672, 673 y 682 de las
 agrupaciones 67 y 68, realizados fuera de dichos establecimientos
677.9 Otros servicios de alimentación propios de la restauración
681 Servicio de hospedaje en hoteles y moteles
682 Servicio de hospedaje en hostales y pensiones
683 Servicio de hospedaje en fondas y casas de huéspedes
684 Servicio de hospedaje en hoteles-apartamentos
685 Alojamientos turísticos extrahoteleros
686 Explotación de apartamentos privados a través de agencia o empresa organizada
687 Campamentos turísticos en los que se prestan los servicios mínimos de salubridad, como agua potable, lavabos,
 fregaderos, etc.
687.1 Campamentos de lujo
687.2 Campamentos de primera clase
687.3 Campamentos de segunda clase
687.4 Campamentos de tercera clase
691 Reparación de artículos eléctricos para el hogar, vehículos automóviles y otros bienes de consumo
691.1 Reparación de artículos eléctricos para el hogar
691.2 Reparación de vehículos automóviles, bicicletas y otros vehículos
691.9 Reparación de otros bienes de consumo n.c.o.p.
692 Reparación de maquinaria industrial
699 Otras reparaciones n.c.o.p.
711 Transporte ferroviario por vía normal
*711.1 Transporte ferroviario de viajeros por vía normal
*711.2 Transporte ferroviario de mercancías por vía normal
712 Transporte ferroviario por vía estrecha
*712.1 Transporte ferroviario de viajeros por vía estrecha
*712.2 Transporte ferroviario de mercancías por vía estrecha
721 Transporte de viajeros
721.1 Transporte urbano colectivo
721.2 Transporte por autotaxis
721.3 Transporte de viajeros por carretera
721.4 Transporte sanitario en ambulancias
722 Transporte de mercancías por carretera
729 Otros transportes terrestres n.c.o.p.
*729.1 Servicios de transportes por ferrocarril de cremallera
*729.2 Servicios de transportes por teleféricos y funiculares
*729.3 Otros servicios de transportes terrestres n.c.o.p.
731 Transporte marítimo internacional (excepto de crudos y gases)
731.1 Transporte marítimo internacional de pasajeros
731.2 Transporte marítimo internacional de mercancías
732 Transporte marítimo de crudos y gases
*732.1 Transporte marítimo internacional de productos petrolíferos y gases
*732.2 Transporte de cabotaje de productos petrolíferos y gases
*732.3 Transporte por vías navegables interiores de productos petrolíferos y gases
733 Transporte de cabotaje y por vías navegables interiores (excepto de crudos y gases)
733.1 Transporte de cabotaje y por vías navegables interiores, de viajeros
733.2 Transporte de cabotaje y por vías navegables interiores de mercancías
733.3 Servicios de transbordadores, ferry-boats y análogos
733.4 Transporte marítimo de pasajeros mediante los denominados Jef-Foil y similares
741 Transporte aéreo regular
741.1 Transporte aéreo nacional de viajeros (servicios regulares)
741.2 Transporte aéreo nacional de mercancías (servicios regulares)
741.3 Transporte aéreo internacional de viajeros (servicios regulares)
741.4 Transporte aéreo internacional de mercancías (servicios regulares)
742 Transporte aéreo no regular
742.1 Transporte aéreo nacional de viajeros (servicios no regulares)
742.2 Transporte aéreo nacional de mercancías (servicios no regulares)
742.3 Transporte aéreo internacional de viajeros (servicios no regulares)
742.4 Transporte aéreo internacional de mercancías (servicios no regulares)
751 Actividades anexas al transporte terrestre
751.1 Guarda y custodia de vehículos en garajes y locales cubiertos
751.2 Guarda y custodia de vehículos en los denominados aparcamientos subterráneos o «parkings»
751.3 Guarda y custodia de vehículos en solares o terrenos sin edificar
751.4 Explotación de autopistas, carreteras, puentes y túneles de peaje
751.5 Engrase y lavado de vehículos
751.6 Servicios de carga y descarga de mercancías
752 Actividades anexas al transporte marítimo y por vías navegables interiores
752.1 Servicios de pilotaje y prácticos en puertos
752.2 Servicios de transbordo de unos barcos a otros
752.3 Servicios de remolque de navíos
752.4 Servicios de limpieza, desinfección y similares a cargo de personal ajeno al barco
752.5 Servicios de salvamento y recuperación de barcos
752.6 Servicios de carga y descarga de buques
752.7 Servicios de explotación y mantenimiento de puertos, canales, diques, etc.
752.8 Servicios de señales marítimas y costeras
753 Actividades anexas al transporte aéreo
753.1 Terminales de líneas de transporte aéreo en aeropuertos
753.2 Servicio de control de navegación aérea
753.3 Servicios de hangares y estacionamiento de aeronaves
753.4 Servicios de remolque, limpieza y mantenimiento de aeronaves
753.5 Explotación integral de aeropuertos
753.9 Otros servicios anexos al transporte aéreo n.c.o.p.
754 Depósitos y almacenamiento de mercancías
754.1 Depósitos y almacenes generales
754.2 Depósitos y almacenes de vehículos
754.3 Silos y otros almacenes de granos
754.4 Almacenes frigoríficos
754.5 Almacenes y depósitos de líquidos
754.6 Guardamuebles
754.9 Otros depósitos y almacenes especiales n.c.o.p.
755 Agencias de viajes
*755.1 Servicios a otras agencias de viajes
*755.2 Servicios prestados al público por las agencias de viajes
756 Actividades auxiliares y complementarias del transporte (intermediarios del transporte)
*756.1 Agencias de transporte, transitarios
*756.2 Consignatarios de buques
*756.9 Otros servicios de mediación del transporte
757 Servicios de mudanzas
761 Servicios telefónicos
761.1 Servicio de telefonía fija
761.2 Servicio de telefonía móvil
769 Otros servicios de telecomunicación
*769.1 Servicios de telecomunicación con vehículos móviles, navíos o aparatos de navegación aérea y entre éstos,
 entre sí
*769.2 Servicios de teletransmisión de datos
*769.3 Servicios de telecomunicación por medio de satélites artificiales
*769.9 Otros servicios privados de telecomunicación n.c.o.p.
811 Banca
812 Cajas de Ahorro
819 Otras instituciones financieras
819.1 Instituciones de crédito
819.2 Establecimientos financieros de crédito
819.3 Establecimientos financieros de crédito que realicen la actividad de préstamos y crédito
819.4 Establecimientos financieros de crédito que realicen la actividad de «factoring», con o sin recurso
819.5 Establecimientos financieros de crédito que realicen la actividad de arrendamiento financiero
819.6 Entidades de cambio de moneda
819.9 Otras entidades financieras n.c.o.p.
821 Entidades aseguradoras de vida y capitalización
*821.1 Seguros de vida
*821.2 Seguros de capitalización
*821.3 Seguros mixtos de vida y capitalización
822 Entidades aseguradoras de enfermedad y riesgos diversos
*822.1 Seguros de asistencia sanitaria, enfermedad y accidentes (libres)
*822.2 Seguros de entierro
*822.3 Seguros de daños materiales
*822.4 Seguros de transportes
*822.9 Otros seguros
823 Otras entidades aseguradoras (montepíos, caja de pensiones, etc.)
831 Auxiliares financieros
831.1 Servicios de compra y venta y contratación de valores mobiliarios
831.2 Servicios financieros de contratación de productos
831.3 Servicios de compensación bancaria
831.9 Otros servicios financieros n.c.o.p.
832 Auxiliares de seguros
832.1 Agencias de seguros y corredurías de seguros
832.2 Servicios de tasación y tarificación de seguros
832.9 Otros servicios auxiliares de seguros n.c.o.p.
833 Promoción inmobiliaria
833.1 Promoción de terrenos
833.2 Promoción de edificaciones
834 Servicios relativos a la propiedad inmobiliaria y a la propiedad industrial
841 Servicios jurídicos
842 Servicios financieros y contables
843 Servicios técnicos (ingeniería, arquitectura, urbanismo, etc.)
843.1 Servicios técnicos de ingeniería
843.2 Servicios técnicos de arquitectura y urbanismo
843.3 Servicios técnicos de prospecciones y estudios geológicos
843.4 Servicios técnicos de topografía
843.5 Servicios técnicos de delineación
843.6 Inspección técnica de vehículos
843.9 Otros servicios técnicos n.c.o.p.
844 Servicios de publicidad, relaciones públicas y similares
845 Explotación electrónica por cuenta de terceros
846 Empresas de estudios de mercado
847 Servicios integrales de Correos y Telecomunicaciones
848 Servicios de oficina flexible, “coworking” y centros de negocios
849 Otros servicios prestados a las empresas n.c.o.p.
849.1 Cobros de deudas y confección de facturas
849.2 Servicios mecanográficos, taquigráficos, de reproducción de escritos, planos y documentos
849.3 Servicios de traducción y similares
849.4 Servicios de custodia, seguridad y protección
849.5 Servicios de mensajería, recadería y reparto y manipulación de correspondencia
849.6 Servicios de colocación y suministro de personal
849.7 Servicios de gestión administrativa
849.8 Multiservicios intensivos en personal
849.9 Otros servicios independientes n.c.o.p.
851 Alquiler de maquinaria y equipo agrícola
852 Alquiler de maquinaria y equipo para la construcción
853 Alquiler de maquinaria y equipo contable, de oficina y cálculo electrónico
854 Alquiler de automóviles sin conductor
854.1 Alquiler de automóviles sin conductor
854.2 Alquiler de automóviles sin conductor en régimen de «renting»
855 Alquiler de otros medios de transporte
855.1 Alquiler de aeronaves de todas clases
855.2 Alquiler de embarcaciones
855.3 Alquiler de bicicletas
855.9 Alquiler de otros medios de transporte n.c.o.p.
856 Alquiler de bienes de consumo
856.1 Alquiler de bienes de consumo
856.2 Alquiler de películas de vídeo
857 Alquiler de aparatos de medida
857.1 Alquiler de básculas, balanzas y demás aparatos de pesar y medir, excepto los denominados contadores de medida
857.2 Servicio de pesa a medida sin alquiler del aparato
857.3 Alquiler de contadores para automóviles
857.4 Alquiler, lectura y conservación de contadores de energía eléctrica
857.5 Lectura y conservación por un tanto alzado de contadores de energía eléctrica
857.6 Alquiler, lectura y conservación de contadores de gas
857.7 Lectura y conservación por un tanto alzado de contadores de gas
857.8 Alquiler, lectura y conservación de contadores de agua
857.9 Lectura y conservación por un tanto alzado de contadores de agua
859 Alquiler de otros bienes muebles n.c.o.p. (sin personal permanente)
861 Alquiler de bienes inmuebles de naturaleza urbana
861.1 Alquiler de viviendas
861.2 Alquiler de locales industriales y otros alquileres n.c.o.p.
862 Alquiler de bienes inmuebles de naturaleza rústica
911 Servicios agrícolas y ganaderos
912 Servicios forestales y servicios relacionados con la pesca y la acuicultura
921 Servicios de saneamiento de vías públicas y similares
921.1 Servicios de limpieza de calles, vías públicas y jardines
921.2 Servicios de recogida de basuras y desechos
921.3 Exterminio de animales dañinos y desinfección de cualquier clase
921.4 Servicios de alcantarillado, evacuación y depuración de aguas residuales
921.5 Servicios de incineración y eliminación de basuras y desechos
921.6 Servicios de protección y acondicionamiento ambiental: Contra ruidos, vibraciones, contaminación, etc.
921.7 Servicios de protección contra incendios y accidentes
921.8 Servicios de administración de cementerios
921.9 Otros servicios de saneamiento y similares n.c.o.p.
922 Servicios de limpieza
*922.1 Servicios de limpieza de interiores (edificios, oficinas, establecimientos comerciales, residencias, centros
 sanitarios y establecimientos industriales)
*922.2 Servicios especializados de limpiezas (cristales, chimeneas, etc.)
931 Enseñanza reglada
931.1 Guardería y enseñanza de educación infantil, exclusivamente
931.2 Enseñanza de Educación Básica: Educación Primaria y/o Educación Secundaria Obligatoria, exclusivamente
931.3 Enseñanza de Bachillerato, Orientación Universitaria, Formación Profesional y ciclos formativos de Formación
 Profesional Específica de Grado Medio y Grado Superior, exclusivamente
931.4 Enseñanza de más de una modalidad de las recogidas en los epígrafes anteriores
931.5 Enseñanza de Educación Superior
932 Enseñanza no reglada de formación y perfeccionamiento profesional y educación superior
932.1 Enseñanza de formación y perfeccionamiento profesional, no superior
932.2 Enseñanza de formación y perfeccionamiento profesional superior
933 Otras actividades de enseñanza
933.1 Enseñanza de conducción de vehículos terrestres, acuáticos, aeronáuticos, etc.
933.2 Promoción de cursos y estudios en el extranjero
933.9 Otras actividades de enseñanza, tales como idiomas, corte y confección, mecanografía, taquigrafía, preparación
 de exámenes y oposiciones y similares, n.c.o.p.
934 Enseñanza fuera de establecimiento permanente
935 Colegios mayores y residencias de estudiantes
935.1 Colegios mayores
935.2 Residencia de estudiantes
936 Investigación científica y técnica
*936.1 Investigación en ciencias exactas y naturales
*936.2 Investigación en ciencias médicas
*936.3 Investigaciones agrarias
*936.4 Investigaciones en ciencias sociales, humanidades y jurídicas
*936.5 Investigación técnica industrial
*936.9 Otras investigaciones científicas y técnicas, n.c.o.p.
941 Hospitales, clínicas y sanatorios de medicina humana
941.1 Hospitales generales
941.2 Hospitales especializados (quirúrgicos, maternidades, infantiles, psiquiátricos, etc.)
942 Otros establecimientos sanitarios, balnearios y baños de agua dulce y de mar
942.1 Consultorios médicos, centros de socorro, sanitarios y clínicos de urgencia
942.2 Balnearios y baños
942.9 Otros servicios sanitarios sin internado, no clasificados en este grupo
943 Consultas y clínicas de estomatología y odontología
944 Servicios de naturopatía, acupuntura y otros servicios parasanitarios
945 Consultas y clínicas veterinarias
951 Asistencia y servicios sociales para niños, jóvenes, disminuidos físicos y ancianos, en centros residenciales
952 Asistencia y servicios sociales para niños, jóvenes, disminuidos físicos y ancianos, en centros no residenciales
961 Producción y servicios relacionados con la misma de películas cinematográficas (incluso vídeo)
961.1 Producción de películas cinematográficas (incluso vídeos)
961.2 Doblaje, sincronización y montaje de películas o cintas cinematográficas (incluso vídeos) siempre que no se
 efectúe por la propia empresa productora
961.3 Decoraciones escénicas para películas o cintas cinematográficas siempre que no se efectúe por la empresa
 productora
962 Distribución de películas cinematográficas y vídeos
962.1 Distribución y venta de películas cinematográficas, excepto películas en soporte de cinta magnetoscópica
962.2 Distribución y venta al por mayor de películas cinematográficas en soporte de cinta magnetoscópica
963 Exhibición de películas cinematográficas y vídeos
963.1 Exhibición de películas cinematográficas y vídeos
963.2 Exhibición de películas cinematográficas y vídeos al aire libre
963.3 Exhibición de películas cinematográficas y vídeos fuera de establecimiento permanente
963.4 Exhibición de películas cinematográficas y vídeos en establecimientos distintos de los especificados en los
 epígrafes 963.1, 963.2 y 963.3 anteriores
964 Servicios de radiodifusión, televisión y servicios de enlace y transmisión de señales de televisión
964.1 Servicios de radiodifusión
964.2 Servicios de televisión
964.3 Servicios de enlace y transmisión de señales de televisión
965 Espectáculos (excepto cine y deportes)
965.1 Espectáculos en salas y locales (excepto espectáculos taurinos)
965.2 Espectáculos al aire libre (excepto espectáculos taurinos)
965.3 Espectáculos fuera de establecimiento permanente (excepto espectáculos taurinos)
965.4 Empresas de espectáculos
965.5 Espectáculos taurinos
966 Bibliotecas, archivos, museos, jardines botánicos y zoológicos
966.1 Bibliotecas y museos
966.2 Parques zoológicos, jardines botánicos y similares
966.9 Otros servicios culturales n.c.o.p.
967 Instalaciones deportivas y escuelas y servicios de perfeccionamiento del deporte
967.1 Instalaciones deportivas
967.2 Escuelas y servicios de perfeccionamiento del deporte
967.3 Alquiler de artículos para deporte en instalaciones deportivas
968 Espectáculos deportivos
968.1 Instalaciones para la celebración de espectáculos deportivos
968.2 Organización de espectáculos deportivos en instalaciones que no sean de la titularidad de los organizadores
968.3 Organización de espectáculos deportivos por Federaciones españolas y de ámbito autonómico y clubes no
 profesionales
969 Otros servicios recreativos, n.c.o.p.
969.1 Salas de baile y discotecas
969.2 Casinos de juego
969.3 Juego de bingo
969.4 Máquinas recreativas y de azar
969.5 Juegos de billar, ping-pong, bolos y otros
969.6 Salones recreativos y de juego
969.7 Otras máquinas automáticas
971 Lavanderías, tintorerías y servicios similares
971.1 Tinte, limpieza en seco, lavado y planchado de ropas hechas y de prendas y artículos del hogar usados
971.2 Limpieza y teñido de calzado
971.3 Zurcido y reparación de ropas
972 Salones de peluquería e institutos de belleza
972.1 Servicios de peluquería de señora y caballero
972.2 Salones e institutos de belleza y gabinetes de estética
973 Servicios fotográficos, máquinas automáticas fotográficas y servicios de fotocopias
973.1 Servicios fotográficos
973.2 Máquinas automáticas, sin operador, para fotografías de personas y para copia de documentos
973.3 Servicios de copias de documentos con máquinas fotocopiadoras
974 Agencias de prestación de servicios domésticos
975 Servicios de enmarcación
979 Otros servicios personales n.c.o.p.
979.1 Servicios de pompas fúnebres
979.2 Adorno de templos y otros locales
979.3 Agencias matrimoniales y otros servicios de relaciones sociales
979.4 Adiestramiento de animales y otros servicios de atenciones a animales domésticos
979.9 Otros servicios personales n.c.o.p.
981 Jardines, parques de recreo o de atracciones y acuáticos y pistas de patinaje
981.1 Curiosidades, bien naturales o artificiales, en parques, castillos, grutas, cuevas, etc.
981.2 Jardines de recreo en los que la entrada es por precio
981.3 Parques de atracciones, incluidos los acuáticos y análogos, de carácter estable
982 Tómbolas, espectáculos y juegos, así como comercio al por menor y servicios de restauración, propios de ferias y
 verbenas, organización y celebración de apuestas deportivas, loterías y otros juegos
982.1 Tómbolas y tarifas autorizadas en establecimiento permanente
982.2 Tómbolas y rifas autorizadas, fuera de establecimiento permanente
982.3 Exposición de figuras de cera en establecimiento permanente
982.4 Otras atracciones, comercio al por menor y servicios de restauración propios de ferias y verbenas, fuera de
 establecimiento permanente
982.5 Organización y celebración de Apuestas Deportivas, Loterías y otros juegos
983 Agencias de colocación de artistas
989 Otras actividades relacionadas con el espectáculo y el turismo. Organización de congresos. Parques o recintos
 feriales
989.1 Expedición de billetes de espectáculos públicos
989.2 Servicios de organización de congresos, asambleas y similares
989.3 Parques o recintos feriales
991 Prestación de servicios por sociedades de desarrollo industrial regional
999 Otros servicios n.c.o.p.
"""
