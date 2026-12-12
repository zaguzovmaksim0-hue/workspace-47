package dev.junta.firmamobile.formcatalog

// Basado en datos de la Agencia Estatal Boletín Oficial del Estado: https://www.boe.es
// Texto consolidado de carácter meramente informativo. Última actualización: 15/01/2025.
// https://www.boe.es/buscar/act.php?id=BOE-A-2007-8824&tn=1&p=20250115
// Condiciones de reutilización: https://www.boe.es/informacion/aviso_legal/index.php
// RD 475/2007, anexo: clases CNAE-2009, no CNAE-2025.
// Extracto adaptado: códigos y títulos, sin notas ni tarifas. Ver FormCatalogSources.
// Una línea con espacio inicial prolonga el título anterior.
internal const val CNAE_2009_ROWS = """
01.11 Cultivo de cereales (excepto arroz), leguminosas y semillas oleaginosas
01.12 Cultivo de arroz
01.13 Cultivo de hortalizas, raíces y tubérculos
01.14 Cultivo de caña de azúcar
01.15 Cultivo de tabaco
01.16 Cultivo de plantas para fibras textiles
01.19 Otros cultivos no perennes
01.21 Cultivo de la vid
01.22 Cultivo de frutos tropicales y subtropicales
01.23 Cultivo de cítricos
01.24 Cultivo de frutos con hueso y pepitas
01.25 Cultivo de otros árboles y arbustos frutales y frutos secos
01.26 Cultivo de frutos oleaginosos
01.27 Cultivo de plantas para bebidas
01.28 Cultivo de especias, plantas aromáticas, medicinales y farmacéuticas
01.29 Otros cultivos perennes
01.30 Propagación de plantas
01.41 Explotación de ganado bovino para la producción de leche
01.42 Explotación de otro ganado bovino y búfalos
01.43 Explotación de caballos y otros equinos
01.44 Explotación de camellos y otros camélidos
01.45 Explotación de ganado ovino y caprino
01.46 Explotación de ganado porcino
01.47 Avicultura
01.49 Otras explotaciones de ganado
01.50 Producción agrícola combinada con la producción ganadera
01.61 Actividades de apoyo a la agricultura
01.62 Actividades de apoyo a la ganadería
01.63 Actividades de preparación posterior a la cosecha
01.64 Tratamiento de semillas para reproducción
01.70 Caza, captura de animales y servicios relacionados con las mismas
02.10 Silvicultura y otras actividades forestales
02.20 Explotación de la madera
02.30 Recolección de productos silvestres, excepto madera
02.40 Servicios de apoyo a la silvicultura
03.11 Pesca marina
03.12 Pesca en agua dulce
03.21 Acuicultura marina
03.22 Acuicultura en agua dulce
05.10 Extracción de antracita y hulla
05.20 Extracción de lignito
06.10 Extracción de crudo de petróleo
06.20 Extracción de gas natural
07.10 Extracción de minerales de hierro
07.21 Extracción de minerales de uranio y torio
07.29 Extracción de otros minerales metálicos no férreos
08.11 Extracción de piedra ornamental y para la construcción, piedra caliza, yeso, creta y pizarra
08.12 Extracción de gravas y arenas; extracción de arcilla y caolín
08.91 Extracción de minerales para productos químicos y fertilizantes
08.92 Extracción de turba
08.93 Extracción de sal
08.99 Otras industrias extractivas n.c.o.p.
09.10 Actividades de apoyo a la extracción de petróleo y gas natural
09.90 Actividades de apoyo a otras industrias extractivas
10.11 Procesado y conservación de carne
10.12 Procesado y conservación de volatería
10.13 Elaboración de productos cárnicos y de volatería
10.21 Procesado de pescados, crustáceos y moluscos
10.22 Fabricación de conservas de pescado
10.31 Procesado y conservación de patatas
10.32 Elaboración de zumos de frutas y hortalizas
10.39 Otro procesado y conservación de frutas y hortalizas
10.42 Fabricación de margarina y grasas comestibles similares
10.43 Fabricación de aceite de oliva
10.44 Fabricación de otros aceites y grasas
10.52 Elaboración de helados
10.53 Fabricación de quesos
10.54 Preparación de leche y otros productos lácteos
10.61 Fabricación de productos de molinería
10.62 Fabricación de almidones y productos amiláceos
10.71 Fabricación de pan y de productos frescos de panadería y pastelería
10.72 Fabricación de galletas y productos de panadería y pastelería de larga duración
10.73 Fabricación de pastas alimenticias, cuscús y productos similares
10.81 Fabricación de azúcar
10.82 Fabricación de cacao, chocolate y productos de confitería
10.83 Elaboración de café, té e infusiones
10.84 Elaboración de especias, salsas y condimentos
10.85 Elaboración de platos y comidas preparados
10.86 Elaboración de preparados alimenticios homogeneizados y alimentos dietéticos
10.89 Elaboración de otros productos alimenticios n.c.o.p.
10.91 Fabricación de productos para la alimentación de animales de granja
10.92 Fabricación de productos para la alimentación de animales de compañía
11.01 Destilación, rectificación y mezcla de bebidas alcohólicas
11.02 Elaboración de vinos
11.03 Elaboración de sidra y otras bebidas fermentadas a partir de frutas
11.04 Elaboración de otras bebidas no destiladas, procedentes de la fermentación
11.05 Fabricación de cerveza
11.06 Fabricación de malta
11.07 Fabricación de bebidas no alcohólicas; producción de aguas minerales y otras aguas embotelladas
12.00 Industria del tabaco
13.10 Preparación e hilado de fibras textiles
13.20 Fabricación de tejidos textiles
13.30 Acabado de textiles
13.91 Fabricación de tejidos de punto
13.92 Fabricación de artículos confeccionados con textiles, excepto prendas de vestir
13.93 Fabricación de alfombras y moquetas
13.94 Fabricación de cuerdas, cordeles, bramantes y redes
13.95 Fabricación de telas no tejidas y artículos confeccionados con ellas, excepto prendas de vestir
13.96 Fabricación de otros productos textiles de uso técnico e industrial
13.99 Fabricación de otros productos textiles n.c.o.p.
14.11 Confección de prendas de vestir de cuero
14.12 Confección de ropa de trabajo
14.13 Confección de otras prendas de vestir exteriores
14.14 Confección de ropa interior
14.19 Confección de otras prendas de vestir y accesorios
14.20 Fabricación de artículos de peletería
14.31 Confección de calcetería
14.39 Confección de otras prendas de vestir de punto
15.11 Preparación, curtido y acabado del cuero; preparación y teñido de pieles
15.12 Fabricación de artículos de marroquinería, viaje y de guarnicionería y talabartería
15.20 Fabricación de calzado
16.10 Aserrado y cepillado de la madera
16.21 Fabricación de chapas y tableros de madera
16.22 Fabricación de suelos de madera ensamblados
16.23 Fabricación de otras estructuras de madera y piezas de carpintería y ebanistería para la construcción
16.24 Fabricación de envases y embalajes de madera
16.29 Fabricación de otros productos de madera; artículos de corcho, cestería y espartería
17.11 Fabricación de pasta papelera
17.12 Fabricación de papel y cartón
17.21 Fabricación de papel y cartón ondulados; fabricación de envases y embalajes de papel y cartón
17.22 Fabricación de artículos de papel y cartón para uso doméstico, sanitario e higiénico
17.23 Fabricación de artículos de papelería
17.24 Fabricación de papeles pintados
17.29 Fabricación de otros artículos de papel y cartón
18.11 Impresión de periódicos
18.12 Otras actividades de impresión y artes gráficas
18.13 Servicios de preimpresión y preparación de soportes
18.14 Encuadernación y servicios relacionados con la misma
18.20 Reproducción de soportes grabados
19.10 Coquerías
19.20 Refino de petróleo
20.11 Fabricación de gases industriales
20.12 Fabricación de colorantes y pigmentos
20.13 Fabricación de otros productos básicos de química inorgánica
20.14 Fabricación de otros productos básicos de química orgánica
20.15 Fabricación de fertilizantes y compuestos nitrogenados
20.16 Fabricación de plásticos en formas primarias
20.17 Fabricación de caucho sintético en formas primarias
20.20 Fabricación de pesticidas y otros productos agroquímicos
20.30 Fabricación de pinturas, barnices y revestimientos similares; tintas de imprenta y masillas
20.41 Fabricación de jabones, detergentes y otros artículos de limpieza y abrillantamiento
20.42 Fabricación de perfumes y cosméticos
20.51 Fabricación de explosivos
20.52 Fabricación de colas
20.53 Fabricación de aceites esenciales
20.59 Fabricación de otros productos químicos n.c.o.p.
20.60 Fabricación de fibras artificiales y sintéticas
21.10 Fabricación de productos farmacéuticos de base
21.20 Fabricación de especialidades farmacéuticas
22.11 Fabricación de neumáticos y cámaras de caucho; reconstrucción y recauchutado de neumáticos
22.19 Fabricación de otros productos de caucho
22.21 Fabricación de placas, hojas, tubos y perfiles de plástico
22.22 Fabricación de envases y embalajes de plástico
22.23 Fabricación de productos de plástico para la construcción
22.29 Fabricación de otros productos de plástico
23.11 Fabricación de vidrio plano
23.12 Manipulado y transformación de vidrio plano
23.13 Fabricación de vidrio hueco
23.14 Fabricación de fibra de vidrio
23.19 Fabricación y manipulado de otro vidrio, incluido el vidrio técnico
23.20 Fabricación de productos cerámicos refractarios
23.31 Fabricación de azulejos y baldosas de cerámica
23.32 Fabricación de ladrillos, tejas y productos de tierras cocidas para la construcción
23.41 Fabricación de artículos cerámicos de uso doméstico y ornamental
23.42 Fabricación de aparatos sanitarios cerámicos
23.43 Fabricación de aisladores y piezas aislantes de material cerámico
23.44 Fabricación de otros productos cerámicos de uso técnico
23.49 Fabricación de otros productos cerámicos
23.51 Fabricación de cemento
23.52 Fabricación de cal y yeso
23.61 Fabricación de elementos de hormigón para la construcción
23.62 Fabricación de elementos de yeso para la construcción
23.63 Fabricación de hormigón fresco
23.64 Fabricación de mortero
23.65 Fabricación de fibrocemento
23.69 Fabricación de otros productos de hormigón, yeso y cemento
23.70 Corte, tallado y acabado de la piedra
23.91 Fabricación de productos abrasivos
23.99 Fabricación de otros productos minerales no metálicos n.c.o.p.
24.10 Fabricación de productos básicos de hierro, acero y ferroaleaciones
24.20 Fabricación de tubos, tuberías, perfiles huecos y sus accesorios, de acero
24.31 Estirado en frío
24.32 Laminación en frío
24.33 Producción de perfiles en frío por conformación con plegado
24.34 Trefilado en frío
24.41 Producción de metales preciosos
24.42 Producción de aluminio
24.43 Producción de plomo, zinc y estaño
24.44 Producción de cobre
24.45 Producción de otros metales no férreos
24.46 Procesamiento de combustibles nucleares
24.51 Fundición de hierro
24.52 Fundición de acero
24.53 Fundición de metales ligeros
24.54 Fundición de otros metales no férreos
25.11 Fabricación de estructuras metálicas y sus componentes
25.12 Fabricación de carpintería metálica
25.21 Fabricación de radiadores y calderas para calefacción central
25.29 Fabricación de otras cisternas, grandes depósitos y contenedores de metal
25.30 Fabricación de generadores de vapor, excepto calderas para calefacción central
25.40 Fabricación de armas y municiones
25.50 Forja, estampación y embutición de metales; metalurgia de polvos
25.61 Tratamiento y revestimiento de metales
25.62 Ingeniería mecánica por cuenta de terceros
25.71 Fabricación de artículos de cuchillería y cubertería
25.72 Fabricación de cerraduras y herrajes
25.73 Fabricación de herramientas
25.91 Fabricación de bidones y toneles de hierro o acero
25.92 Fabricación de envases y embalajes metálicos ligeros
25.93 Fabricación de productos de alambre, cadenas y muelles
25.94 Fabricación de pernos y productos de tornillería
25.99 Fabricación de otros productos metálicos n.c.o.p.
26.11 Fabricación de componentes electrónicos
26.12 Fabricación de circuitos impresos ensamblados
26.20 Fabricación de ordenadores y equipos periféricos
26.30 Fabricación de equipos de telecomunicaciones
26.40 Fabricación de productos electrónicos de consumo
26.51 Fabricación de instrumentos y aparatos de medida, verificación y navegación
26.52 Fabricación de relojes
26.60 Fabricación de equipos de radiación, electromédicos y electroterapéuticos
26.70 Fabricación de instrumentos de óptica y equipo fotográfico
26.80 Fabricación de soportes magnéticos y ópticos
27.11 Fabricación de motores, generadores y transformadores eléctricos
27.12 Fabricación de aparatos de distribución y control eléctrico
27.20 Fabricación de pilas y acumuladores eléctricos
27.31 Fabricación de cables de fibra óptica
27.32 Fabricación de otros hilos y cables electrónicos y eléctricos
27.33 Fabricación de dispositivos de cableado
27.40 Fabricación de lámparas y aparatos eléctricos de iluminación
27.51 Fabricación de electrodomésticos
27.52 Fabricación de aparatos domésticos no eléctricos
27.90 Fabricación de otro material y equipo eléctrico
28.11 Fabricación de motores y turbinas, excepto los destinados a aeronaves, vehículos automóviles y ciclomotores
28.12 Fabricación de equipos de transmisión hidráulica y neumática
28.13 Fabricación de otras bombas y compresores
28.14 Fabricación de otra grifería y válvulas
28.15 Fabricación de cojinetes, engranajes y órganos mecánicos de transmisión
28.21 Fabricación de hornos y quemadores
28.22 Fabricación de maquinaria de elevación y manipulación
28.23 Fabricación de máquinas y equipos de oficina, excepto equipos informáticos
28.24 Fabricación de herramientas eléctricas manuales
28.25 Fabricación de maquinaria de ventilación y refrigeración no doméstica
28.29 Fabricación de otra maquinaria de uso general n.c.o.p.
28.30 Fabricación de maquinaria agraria y forestal
28.41 Fabricación de maquinas herramienta para trabajar el metal
28.49 Fabricación de otras máquinas herramienta
28.91 Fabricación de maquinaria para la industria metalúrgica
28.92 Fabricación de maquinaria para las industrias extractivas y de la construcción
28.93 Fabricación de maquinaria para la industria de la alimentación, bebidas y tabaco
28.94 Fabricación de maquinaria para las industrias textil, de la confección y del cuero
28.95 Fabricación de maquinaria para la industria del papel y del cartón
28.96 Fabricación de maquinaria para las industrias del plástico y del caucho
28.99 Fabricación de otra maquinaria para usos específicos n.c.o.p.
29.10 Fabricación de vehículos de motor
29.20 Fabricación de carrocerías para vehículos de motor; fabricación de remolques y semirremolques
29.31 Fabricación de equipos eléctricos y electrónicos para vehículos de motor
29.32 Fabricación de otros componentes, piezas y accesorios para vehículos de motor
30.11 Construcción de barcos y estructuras flotantes
30.12 Construcción de embarcaciones de recreo y deporte
30.20 Fabricación de locomotoras y material ferroviario
30.30 Construcción aeronáutica y espacial y su maquinaria
30.40 Fabricación de vehículos militares de combate
30.91 Fabricación de motocicletas
30.92 Fabricación de bicicletas y de vehículos para personas con discapacidad
30.99 Fabricación de otro material de transporte n.c.o.p.
31.01 Fabricación de muebles de oficina y de establecimientos comerciales
31.02 Fabricación de muebles de cocina
31.03 Fabricación de colchones
31.09 Fabricación de otros muebles
32.11 Fabricación de monedas
32.12 Fabricación de artículos de joyería y artículos similares
32.13 Fabricación de artículos de bisutería y artículos similares
32.20 Fabricación de instrumentos musicales
32.30 Fabricación de artículos de deporte
32.40 Fabricación de juegos y juguetes
32.50 Fabricación de instrumentos y suministros médicos y odontológicos
32.91 Fabricación de escobas, brochas y cepillos
32.99 Otras industrias manufactureras n.c.o.p.
33.11 Reparación de productos metálicos
33.12 Reparación de maquinaria
33.13 Reparación de equipos electrónicos y ópticos
33.14 Reparación de equipos eléctricos
33.15 Reparación y mantenimiento naval
33.16 Reparación y mantenimiento aeronáutico y espacial
33.17 Reparación y mantenimiento de otro material de transporte
33.19 Reparación de otros equipos
33.20 Instalación de máquinas y equipos industriales
35.12 Transporte de energía eléctrica
35.13 Distribución de energía eléctrica
35.14 Comercio de energía eléctrica
35.15 Producción de energía hidroeléctrica
35.16 Producción de energía eléctrica de origen térmico convencional
35.17 Producción de energía eléctrica de origen nuclear
35.18 Producción de energía eléctrica de origen eólico
35.19 Producción de energía eléctrica de otros tipos
35.21 Producción de gas
35.22 Distribución por tubería de combustibles gaseosos
35.23 Comercio de gas por tubería
35.30 Suministro de vapor y aire acondicionado
36.00 Captación, depuración y distribución de agua
37.00 Recogida y tratamiento de aguas residuales
38.11 Recogida de residuos no peligrosos
38.12 Recogida de residuos peligrosos
38.21 Tratamiento y eliminación de residuos no peligrosos
38.22 Tratamiento y eliminación de residuos peligrosos
38.31 Separación y clasificación de materiales
38.32 Valorización de materiales ya clasificados
39.00 Actividades de descontaminación y otros servicios de gestión de residuos
41.10 Promoción inmobiliaria
41.21 Construcción de edificios residenciales
41.22 Construcción de edificios no residenciales
42.11 Construcción de carreteras y autopistas
42.12 Construcción de vías férreas de superficie y subterráneas
42.13 Construcción de puentes y túneles
42.21 Construcción de redes para fluidos
42.22 Construcción de redes eléctricas y de telecomunicaciones
42.91 Obras hidráulicas
42.99 Construcción de otros proyectos de ingeniería civil n.c.o.p.
43.11 Demolición
43.12 Preparación de terrenos
43.13 Perforaciones y sondeos
43.21 Instalaciones eléctricas
43.22 Fontanería, instalaciones de sistemas de calefacción y aire acondicionado
43.29 Otras instalaciones en obras de construcción
43.31 Revocamiento
43.32 Instalación de carpintería
43.33 Revestimiento de suelos y paredes
43.34 Pintura y acristalamiento
43.39 Otro acabado de edificios
43.91 Construcción de cubiertas
43.99 Otras actividades de construcción especializada n.c.o.p.
45.11 Venta de automóviles y vehículos de motor ligeros
45.19 Venta de otros vehículos de motor
45.20 Mantenimiento y reparación de vehículos de motor
45.31 Comercio al por mayor de repuestos y accesorios de vehículos de motor
45.32 Comercio al por menor de repuestos y accesorios de vehículos de motor
45.40 Venta, mantenimiento y reparación de motocicletas y de sus repuestos y accesorios
46.11 Intermediarios del comercio de materias primas agrarias, animales vivos, materias primas textiles y productos
 semielaborados
46.12 Intermediarios del comercio de combustibles, minerales, metales y productos químicos industriales
46.13 Intermediarios del comercio de la madera y materiales de construcción
46.14 Intermediarios del comercio de maquinaria, equipo industrial, embarcaciones y aeronaves
46.15 Intermediarios del comercio de muebles, artículos para el hogar y ferretería
46.16 Intermediarios del comercio de textiles, prendas de vestir, peletería, calzado y artículos de cuero
46.17 Intermediarios del comercio de productos alimenticios, bebidas y tabaco
46.18 Intermediarios del comercio especializados en la venta de otros productos específicos
46.19 Intermediarios del comercio de productos diversos
46.21 Comercio al por mayor de cereales, tabaco en rama, simientes y alimentos para animales
46.22 Comercio al por mayor de flores y plantas
46.23 Comercio al por mayor de animales vivos
46.24 Comercio al por mayor de cueros y pieles
46.31 Comercio al por mayor de frutas y hortalizas
46.32 Comercio al por mayor de carne y productos cárnicos
46.33 Comercio al por mayor de productos lácteos, huevos, aceites y grasas comestibles
46.34 Comercio al por mayor de bebidas
46.35 Comercio al por mayor de productos del tabaco
46.36 Comercio al por mayor de azúcar, chocolate y confitería
46.37 Comercio al por mayor de café, té, cacao y especias
46.38 Comercio al por mayor de pescados, mariscos y otros productos alimenticios
46.39 Comercio al por mayor, no especializado, de productos alimenticios, bebidas y tabaco
46.41 Comercio al por mayor de textiles
46.42 Comercio al por mayor de prendas de vestir y calzado
46.43 Comercio al por mayor de aparatos electrodomésticos
46.44 Comercio al por mayor de porcelana, cristalería y artículos de limpieza
46.45 Comercio al por mayor de productos de perfumería y cosmética
46.46 Comercio al por mayor de productos farmacéuticos
46.47 Comercio al por mayor de muebles, alfombras y aparatos de iluminación
46.48 Comercio al por mayor de artículos de relojería y joyería
46.49 Comercio al por mayor de otros artículos de uso doméstico
46.51 Comercio al por mayor de ordenadores, equipos periféricos y programas informáticos
46.52 Comercio al por mayor de equipos electrónicos y de telecomunicaciones y sus componentes
46.61 Comercio al por mayor de maquinaria, equipos y suministros agrícolas
46.62 Comercio al por mayor de máquinas herramienta
46.63 Comercio al por mayor de maquinaria para la minería, la construcción y la ingeniería civil
46.64 Comercio al por mayor de maquinaria para la industria textil y de máquinas de coser y tricotar
46.65 Comercio al por mayor de muebles de oficina
46.66 Comercio al por mayor de otra maquinaria y equipo de oficina
46.69 Comercio al por mayor de otra maquinaria y equipo
46.71 Comercio al por mayor de combustibles sólidos, líquidos y gaseosos, y productos similares
46.72 Comercio al por mayor de metales y minerales metálicos
46.73 Comercio al por mayor de madera, materiales de construcción y aparatos sanitarios
46.74 Comercio al por mayor de ferretería, fontanería y calefacción
46.75 Comercio al por mayor de productos químicos
46.76 Comercio al por mayor de otros productos semielaborados
46.77 Comercio al por mayor de chatarra y productos de desecho
46.90 Comercio al por mayor no especializado
47.11 Comercio al por menor en establecimientos no especializados, con predominio en productos alimenticios, bebidas
 y tabaco
47.19 Otro comercio al por menor en establecimientos no especializados
47.21 Comercio al por menor de frutas y hortalizas en establecimientos especializados
47.22 Comercio al por menor de carne y productos cárnicos en establecimientos especializados
47.23 Comercio al por menor de pescados y mariscos en establecimientos especializados
47.24 Comercio al por menor de pan y productos de panadería, confitería y pastelería en establecimientos
 especializados
47.25 Comercio al por menor de bebidas en establecimientos especializados
47.26 Comercio al por menor de productos de tabaco en establecimientos especializados
47.29 Otro comercio al por menor de productos alimenticios en establecimientos especializados
47.30 Comercio al por menor de combustible para la automoción en establecimientos especializados
47.41 Comercio al por menor de ordenadores, equipos periféricos y programas informáticos en establecimientos
 especializados
47.42 Comercio al por menor de equipos de telecomunicaciones en establecimientos especializados
47.43 Comercio al por menor de equipos de audio y vídeo en establecimientos especializados
47.51 Comercio al por menor de textiles en establecimientos especializados
47.52 Comercio al por menor de ferretería, pintura y vidrio en establecimientos especializados
47.53 Comercio al por menor de alfombras, moquetas y revestimientos de paredes y suelos en establecimientos
 especializados
47.54 Comercio al por menor de aparatos electrodomésticos en establecimientos especializados
47.59 Comercio al por menor de muebles, aparatos de iluminación y otros artículos de uso doméstico en
 establecimientos especializados
47.61 Comercio al por menor de libros en establecimientos especializados
47.62 Comercio al por menor de periódicos y artículos de papelería en establecimientos especializados
47.63 Comercio al por menor de grabaciones de música y vídeo en establecimientos especializados
47.64 Comercio al por menor de artículos deportivos en establecimientos especializados
47.65 Comercio al por menor de juegos y juguetes en establecimientos especializados
47.71 Comercio al por menor de prendas de vestir en establecimientos especializados
47.72 Comercio al por menor de calzado y artículos de cuero en establecimientos especializados
47.73 Comercio al por menor de productos farmacéuticos en establecimientos especializados
47.74 Comercio al por menor de artículos médicos y ortopédicos en establecimientos especializados
47.75 Comercio al por menor de productos cosméticos e higiénicos en establecimientos especializados
47.76 Comercio al por menor de flores, plantas, semillas, fertilizantes, animales de compañía y alimentos para los
 mismos en establecimientos especializados
47.77 Comercio al por menor de artículos de relojería y joyería en establecimientos especializados
47.78 Otro comercio al por menor de artículos nuevos en establecimientos especializados
47.79 Comercio al por menor de artículos de segunda mano en establecimientos especializados
47.81 Comercio al por menor de productos alimenticios, bebidas y tabaco en puestos de venta y mercadillos
47.82 Comercio al por menor de productos textiles, prendas de vestir y calzado en puestos de venta y mercadillos
47.89 Comercio al por menor de otros productos en puestos de venta y mercadillos
47.91 Comercio al por menor por correspondencia o Internet
47.99 Otro comercio al por menor no realizado ni en establecimientos, ni en puestos de venta ni en mercadillos
49.10 Transporte interurbano de pasajeros por ferrocarril
49.20 Transporte de mercancías por ferrocarril
49.31 Transporte terrestre urbano y suburbano de pasajeros
49.32 Transporte por taxi
49.39 Otros tipos de transporte terrestre de pasajeros n.c.o.p.
49.41 Transporte de mercancías por carretera
49.42 Servicios de mudanza
49.50 Transporte por tubería
50.10 Transporte marítimo de pasajeros
50.20 Transporte marítimo de mercancías
50.30 Transporte de pasajeros por vías navegables interiores
50.40 Transporte de mercancías por vías navegables interiores
51.10 Transporte aéreo de pasajeros
51.21 Transporte aéreo de mercancías
51.22 Transporte espacial
52.10 Depósito y almacenamiento
52.21 Actividades anexas al transporte terrestre
52.22 Actividades anexas al transporte marítimo y por vías navegables interiores
52.23 Actividades anexas al transporte aéreo
52.24 Manipulación de mercancías
52.29 Otras actividades anexas al transporte
53.10 Actividades postales sometidas a la obligación del servicio universal
53.20 Otras actividades postales y de correos
55.10 Hoteles y alojamientos similares
55.20 Alojamientos turísticos y otros alojamientos de corta estancia
55.30 Campings
55.90 Otros alojamientos
56.10 Restaurantes y puestos de comidas
56.21 Provisión de comidas preparadas para eventos
56.29 Otros servicios de comidas
56.30 Establecimientos de bebidas
58.11 Edición de libros
58.12 Edición de directorios y guías de direcciones postales
58.13 Edición de periódicos
58.14 Edición de revistas
58.19 Otras actividades editoriales
58.21 Edición de videojuegos
58.29 Edición de otros programas informáticos
59.12 Actividades de postproducción cinematográfica, de vídeo y de programas de televisión
59.14 Actividades de exhibición cinematográfica
59.15 Actividades de producción cinematográfica y de vídeo
59.16 Actividades de producción de programas de televisión
59.17 Actividades de distribución cinematográfica y de vídeo
59.18 Actividades de distribución de programas de televisión
59.20 Actividades de grabación de sonido y edición musical
60.10 Actividades de radiodifusión
60.20 Actividades de programación y emisión de televisión
61.10 Telecomunicaciones por cable
61.20 Telecomunicaciones inalámbricas
61.30 Telecomunicaciones por satélite
61.90 Otras actividades de telecomunicaciones
62.01 Actividades de programación informática
62.02 Actividades de consultoría informática
62.03 Gestión de recursos informáticos
62.09 Otros servicios relacionados con las tecnologías de la información y la informática
63.11 Proceso de datos, hosting y actividades relacionadas
63.12 Portales web
63.91 Actividades de las agencias de noticias
63.99 Otros servicios de información n.c.o.p.
64.11 Banco central
64.19 Otra intermediación monetaria
64.20 Actividades de las sociedades holding
64.30 Inversión colectiva, fondos y entidades financieras similares
64.91 Arrendamiento financiero
64.92 Otras actividades crediticias
64.99 Otros servicios financieros, excepto seguros y fondos de pensiones n.c.o.p.
65.11 Seguros de vida
65.12 Seguros distintos de los seguros de vida
65.20 Reaseguros
65.30 Fondos de pensiones
66.11 Administración de mercados financieros
66.12 Actividades de intermediación en operaciones con valores y otros activos
66.19 Otras actividades auxiliares a los servicios financieros, excepto seguros y fondos de pensiones
66.21 Evaluación de riesgos y daños
66.22 Actividades de agentes y corredores de seguros
66.29 Otras actividades auxiliares a seguros y fondos de pensiones
66.30 Actividades de gestión de fondos
68.10 Compraventa de bienes inmobiliarios por cuenta propia
68.20 Alquiler de bienes inmobiliarios por cuenta propia
68.31 Agentes de la propiedad inmobiliaria
68.32 Gestión y administración de la propiedad inmobiliaria
69.10 Actividades jurídicas
69.20 Actividades de contabilidad, teneduría de libros, auditoría y asesoría fiscal
70.10 Actividades de las sedes centrales
70.21 Relaciones públicas y comunicación
70.22 Otras actividades de consultoría de gestión empresarial
71.11 Servicios técnicos de arquitectura
71.12 Servicios técnicos de ingeniería y otras actividades relacionadas con el asesoramiento técnico
71.20 Ensayos y análisis técnicos
72.11 Investigación y desarrollo experimental en biotecnología
72.19 Otra investigación y desarrollo experimental en ciencias naturales y técnicas
72.20 Investigación y desarrollo experimental en ciencias sociales y humanidades
73.11 Agencias de publicidad
73.12 Servicios de representación de medios de comunicación
73.20 Estudios de mercado y realización de encuestas de opinión pública
74.10 Actividades de diseño especializado
74.20 Actividades de fotografía
74.30 Actividades de traducción e interpretación
74.90 Otras actividades profesionales, científicas y técnicas n.c.o.p.
75.00 Actividades veterinarias
77.11 Alquiler de automóviles y vehículos de motor ligeros
77.12 Alquiler de camiones
77.21 Alquiler de artículos de ocio y deportivos
77.22 Alquiler de cintas de vídeo y discos
77.29 Alquiler de otros efectos personales y artículos de uso doméstico
77.31 Alquiler de maquinaria y equipo de uso agrícola
77.32 Alquiler de maquinaria y equipo para la construcción e ingeniería civil
77.33 Alquiler de maquinaria y equipo de oficina, incluidos ordenadores
77.34 Alquiler de medios de navegación
77.35 Alquiler de medios de transporte aéreo
77.39 Alquiler de otra maquinaria, equipos y bienes tangibles n.c.o.p.
77.40 Arrendamiento de la propiedad intelectual y productos similares, excepto trabajos protegidos por los derechos
 de autor
78.10 Actividades de las agencias de colocación
78.20 Actividades de las empresas de trabajo temporal
78.30 Otra provisión de recursos humanos
79.11 Actividades de las agencias de viajes
79.12 Actividades de los operadores turísticos
79.90 Otros servicios de reservas y actividades relacionadas con los mismos
80.10 Actividades de seguridad privada
80.20 Servicios de sistemas de seguridad
80.30 Actividades de investigación
81.10 Servicios integrales a edificios e instalaciones
81.21 Limpieza general de edificios
81.22 Otras actividades de limpieza industrial y de edificios
81.29 Otras actividades de limpieza
81.30 Actividades de jardinería
82.11 Servicios administrativos combinados
82.19 Actividades de fotocopiado, preparación de documentos y otras actividades especializadas de oficina
82.20 Actividades de los centros de llamadas
82.30 Organización de convenciones y ferias de muestras
82.91 Actividades de las agencias de cobros y de información comercial
82.92 Actividades de envasado y empaquetado
82.99 Otras actividades de apoyo a las empresas n.c.o.p.
84.11 Actividades generales de la Administración Pública
84.12 Regulación de las actividades sanitarias, educativas y culturales y otros servicios sociales, excepto
 Seguridad Social
84.13 Regulación de la actividad económica y contribución a su mayor eficiencia
84.21 Asuntos exteriores
84.22 Defensa
84.23 Justicia
84.24 Orden público y seguridad
84.25 Protección civil
84.30 Seguridad Social obligatoria
85.10 Educación preprimaria
85.20 Educación primaria
85.31 Educación secundaria general
85.32 Educación secundaria técnica y profesional
85.41 Educación postsecundaria no terciaria
85.43 Educación universitaria
85.44 Educación terciaria no universitaria
85.51 Educación deportiva y recreativa
85.52 Educación cultural
85.53 Actividades de las escuelas de conducción y pilotaje
85.59 Otra educación n.c.o.p.
85.60 Actividades auxiliares a la educación
86.10 Actividades hospitalarias
86.21 Actividades de medicina general
86.22 Actividades de medicina especializada
86.23 Actividades odontológicas
86.90 Otras actividades sanitarias
87.10 Asistencia en establecimientos residenciales con cuidados sanitarios
87.20 Asistencia en establecimientos residenciales para personas con discapacidad intelectual, enfermedad mental y
 drogodependencia
87.31 Asistencia en establecimientos residenciales para personas mayores
87.32 Asistencia en establecimientos residenciales para personas con discapacidad física
87.90 Otras actividades de asistencia en establecimientos residenciales
88.11 Actividades de servicios sociales sin alojamiento para personas mayores
88.12 Actividades de servicios sociales sin alojamiento para personas con discapacidad
88.91 Actividades de cuidado diurno de niños
88.99 Otras actividades de servicios sociales sin alojamiento n.c.o.p.
90.01 Artes escénicas
90.02 Actividades auxiliares a las artes escénicas
90.03 Creación artística y literaria
90.04 Gestión de salas de espectáculos
91.02 Actividades de museos
91.03 Gestión de lugares y edificios históricos
91.04 Actividades de los jardines botánicos, parques zoológicos y reservas naturales
91.05 Actividades de bibliotecas
91.06 Actividades archivos
92.00 Actividades de juegos de azar y apuestas
93.11 Gestión de instalaciones deportivas
93.12 Actividades de los clubes deportivos
93.13 Actividades de los gimnasios
93.19 Otras actividades deportivas
93.21 Actividades de los parques de atracciones y los parques temáticos
93.29 Otras actividades recreativas y de entretenimiento
94.11 Actividades de organizaciones empresariales y patronales
94.12 Actividades de organizaciones profesionales
94.20 Actividades sindicales
94.91 Actividades de organizaciones religiosas
94.92 Actividades de organizaciones políticas
94.99 Otras actividades asociativas n.c.o.p.
95.11 Reparación de ordenadores y equipos periféricos
95.12 Reparación de equipos de comunicación
95.21 Reparación de aparatos electrónicos de audio y vídeo de uso doméstico
95.22 Reparación de aparatos electrodomésticos y de equipos para el hogar y el jardín
95.23 Reparación de calzado y artículos de cuero
95.24 Reparación de muebles y artículos de menaje
95.25 Reparación de relojes y joyería
95.29 Reparación de otros efectos personales y artículos de uso doméstico
96.01 Lavado y limpieza de prendas textiles y de piel
96.02 Peluquería y otros tratamientos de belleza
96.03 Pompas fúnebres y actividades relacionadas
96.04 Actividades de mantenimiento físico
96.09 Otros servicios personales n.c.o.p.
97.00 Actividades de los hogares como empleadores de personal doméstico
98.10 Actividades de los hogares como productores de bienes para uso propio
98.20 Actividades de los hogares como productores de servicios para uso propio
99.00 Actividades de organizaciones y organismos extraterritoriales
"""
