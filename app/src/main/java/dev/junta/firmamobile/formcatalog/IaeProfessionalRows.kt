package dev.junta.firmamobile.formcatalog

// Basado en datos de la Agencia Estatal Boletín Oficial del Estado: https://www.boe.es
// Texto consolidado de carácter meramente informativo. Última actualización: 21/03/2026.
// https://www.boe.es/buscar/act.php?id=BOE-A-1990-23930&tn=1&p=20260321
// Condiciones de reutilización: https://www.boe.es/informacion/aviso_legal/index.php
// RDL 1175/1990, anexo I, sección 2, profesionales.
// Extracto adaptado: códigos y títulos, sin notas ni tarifas. Ver FormCatalogSources.
// Una línea con espacio inicial prolonga el título anterior.
// * señala un desglose que el anexo identifica como meramente informativo.
internal const val IAE_PROFESSIONAL_ROWS = """
011 Doctores y Licenciados en Ciencias Biológicas
012 Ingenieros Agrónomos y de Montes
013 Veterinarios
021 Técnicos en Biología, Agronomía y Silvicultura
022 Ingenieros Técnicos Agrícolas e Ingenieros Técnicos Forestales
023 Ingenieros Técnicos Topógrafos
024 Auxiliares y Ayudantes en Veterinaria (Sexadores de pollos, Castradores, etc.)
099 Otros profesionales relacionados con la agricultura, ganadería, caza, silvicultura y pesca, n.c.o.p.
111 Doctores y Licenciados en Ciencias Físicas, Doctores y Licenciados en Ciencias Geofísicas y Doctores y
 Licenciados en Ciencias Geológicas
112 Ingenieros de Minas
121 Doctores y Licenciados en Ciencias Químicas
131 Ingenieros Técnicos de Minas, Facultativos y Peritos
199 Otros profesionales relacionados con las actividades propias de la energía, agua, minería e industria química,
 n.c.o.p.
211 Ingenieros Aeronáuticos
212 Ingenieros Navales
213 Ingenieros de Telecomunicación
214 Ingenieros de Armamento y Construcción, de Armas Navales y Electromecánicos del ICAI
221 Ingenieros Técnicos Aeronáuticos, Ayudantes y Peritos
222 Ingenieros Técnicos de Telecomunicación, Ayudantes y Peritos
223 Ayudantes de Ingenieros de Armamento y Construcción, de Armas Navales e Ingenieros técnicos Electromecánicos del
 ICAI
224 Dibujantes técnicos
225 Técnicos en Telecomunicación
226 Técnicos en Sonido
227 Técnicos en Iluminación
228 Ingenieros Técnicos Navales, Ayudantes y Peritos
299 Otros profesionales relacionados con las industrias de la aeronáutica, de la telecomunicación y de la mecánica
 de precisión, n.c.o.p.
311 Ingenieros Industriales y Textiles
321 Ingenieros Técnicos Industriales y Textiles, Ayudantes y Peritos
322 Técnicos en Artes Gráficas
399 Otros profesionales relacionados con otras industrias manufactureras, n.c.o.p.
411 Arquitectos
412 Ingenieros de Caminos, Canales y Puertos
421 Arquitectos Técnicos y Aparejadores
422 Ingenieros Técnicos de Obras Públicas, Ayudantes y Peritos
431 Delineantes
432 Decoradores-Diseñadores de interiores
441 Técnicos Superiores en Desarrollo de Proyectos Urbanísticos y Operaciones Topográficas
451 Ingenieros en geodesia y cartografía
499 Otros profesionales relacionados con la construcción, n.c.o.p.
511 Agentes Comerciales
521 Técnicos en hostelería
599 Otros profesionales relacionados con el comercio y la hostelería, n.c.o.p.
611 Agentes de ferrocarriles
612 Conductores de vehículos terrestres
699 Otros profesionales relacionados con el transporte y las comunicaciones, n.c.o.p.
711 Actuarios de seguros
712 Agentes y corredores de seguros
721 Agentes colegiados de la propiedad industrial y de la propiedad inmobiliaria
722 Gestores administrativos
723 Administradores de fincas
724 Intermediarios en la promoción de edificaciones
725 Habilitados de Clases Pasivas
726 Graduados Sociales
727 Agentes o intermediarios en facilitar préstamos
728 Agentes de Aduanas
731 Abogados
732 Procuradores
733 Notarios
734 Registradores
741 Economistas
742 Intendentes y Profesores Mercantiles
743 Peritos Mercantiles
744 Diplomados en Ciencias Empresariales
746 Corredores de comercio libres
747 Auditores de cuentas y Censores jurados de cuentas
748 Administradores de la cartera de valores
749 Corredores intérpretes y Corredores marítimos
751 Profesionales de la Publicidad, relaciones públicas y similares
761 Doctores y Licenciados en Ciencias Exactas y Estadísticas
762 Doctores, licenciados e ingenieros en informática
763 Programadores y Analistas de Informática
764 Diplomados en Informática
765 Grabadores, Informáticos y otros profesionales auxiliares del tratamiento electrónico de datos
771 Agentes cobradores de facturas, de efectos comerciales, de préstamos y derechos de todas clases
772 Estenotipistas, Mecanógrafos, Taquígrafos y otros profesionales administrativos
773 Detectives privados y profesionales que prestan servicios de vigilancia, protección y seguridad
774 Traductores e Intérpretes
775 Doctores y Licenciados en Filosofía y Letras
776 Doctores y Licenciados en Ciencias Políticas y Sociales, Psicólogos, Antropólogos, Historiadores y similares
777 Especialistas en asuntos de personal y orientación y análisis profesional
778 Diplomados en Biblioteconomía y Documentación
799 Otros profesionales relacionados con las actividades financieras, jurídicas, de seguros y de alquileres,
 n.c.o.p.
811 Profesionales que prestan servicios de limpieza
821 Personal docente de Enseñanza Superior
822 Personal docente de Enseñanza Media
823 Personal docente de Enseñanza General Básica y Preescolar
824 Profesores de formación y perfeccionamiento profesional
825 Profesores de conducción de vehículos terrestres, acuáticos, aeronáuticos, etc.
826 Personal docente de enseñanzas diversas, tales como Educación Física y Deportes, Idiomas, Mecanografía,
 preparación de exámenes y oposiciones y similares
831 Médicos de Medicina General
832 Médicos Especialistas (excluidos Estomatólogos y Odontólogos)
833 Estomatólogos
834 Odontólogos
835 Farmacéuticos
836 Ayudantes Técnicos Sanitarios y Fisoterapéutas
837 Protésicos e Higienistas dentales
838 Ópticos-Optometristas y Podólogos
839 Masajistas, Bromatólogos, Dietistas y Auxiliares de enfermería
841 Naturópatas, Acupuntores y otros profesionales parasanitarios
851 Representantes técnicos del espectáculo
852 Apoderados y representantes taurinos
853 Agentes de colocación de artistas
854 Expertos en organización de congresos, asambleas y similares
855 Agentes y Corredores de apuestas en los espectáculos
861 Pintores, Escultores, Ceramistas, Artesanos, Grabadores, Artistas Falleros y artistas similares
862 Restauradores de obras de arte
863 Periodistas y otros profesionales de la información y la comunicación
864 Escritores y guionistas
869 Otros profesionales relacionados con las actividades artísticas y culturales no clasificadas en la sección
 tercera
871 Expendedores oficiales de loterías, apuestas deportivas y otros juegos, incluidos en la red comercial del
 Organismo Nacional de Loterías y Apuestas del Estado (excluidos los clasificados en el grupo 855)
872 Expendedores oficiales de loterías, apuestas deportivas y otros juegos, pertenecientes a otros Organismos
 distintos del Organismo Nacional de Loterías y Apuestas del Estado
873 Expendedores no oficiales autorizados para la recepción de apuestas deportivas, de otros juegos y de loterías
 diversas
881 Astrólogos y similares
882 Guías de turismo
883 Guías intérpretes de turismo
884 Peritos tasadores de seguros, alhajas, géneros y efectos
885 Liquidadores y Comisarios de averías
886 Cronometradores
887 Maquilladores y Esteticistas
888 Grafólogos
889 Guías de montaña
899 Otros profesionales relacionados con los servicios a que se refiere esta división
"""
