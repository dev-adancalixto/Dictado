# Recon map: Utter (Android, inspirado en la app de Mac/iPhone)

Scope: el bucle central de dictado. Hablas en cualquier app, el texto se transcribe, un «modo» lo limpia o lo reescribe y se inserta en el cursor. Incluye el teclado, los modos, el historial y la edición por voz del texto seleccionado.
For: uso personal del dueño del repositorio, en su propio teléfono Android, **sin conexión** (motor Whisper local ya construido en `android/`).
Date: 2026-11-29

> Varias apps usan el nombre «Utter». La referencia principal es **Utter de Third Tech** (utter.to, Mac y iPhone).
> En Android existe otra app distinta con el mismo nombre (`com.arran.dicta`), de otro desarrollador. Se anotan sus funciones aparte, como referencia secundaria.
> Las páginas originales (App Store, Product Hunt, Google Play, utter.to) **no se pudieron abrir** desde esta sesión porque la red las bloquea. Todo lo de abajo sale de los resúmenes de búsqueda de esas páginas y del hilo de Hacker News. Por eso cada dato lleva su nivel de confianza.

## Sources

| # | source | URL | notes |
| --- | --- | --- | --- |
| 1 | marketing site | https://utter.to/ | Estilos, «probar otro estilo sin volver a grabar», instrucciones propias. Menciona un teclado Android con el mismo nombre de otro desarrollador. |
| 2 | help center | https://utter.to/docs/guides/use-utter-locally | Uso local: transcripción y posprocesado en el dispositivo. |
| 3 | app store listing | https://apps.apple.com/us/app/utter-dictation-voice-notes/id6753176013 | Teclado iOS «en cualquier app» (Slack, WhatsApp, Gmail, Notion, ChatGPT…), más de 100 idiomas, Pro anual. |
| 4 | public post (dev) | https://news.ycombinator.com/item?id=47296554 | Local-first, BYOK opcional, sincronización por iCloud sin cuenta, atajo para alternar o mantener pulsado, contexto del campo en el prompt, notas en Markdown. |
| 5 | marketing (dev) | https://utter.to/blog/utter-vs-speakmac/ | Comparativa del propio desarrollador; tiene un error de copia sobre BYOK. |
| 6 | product listing | https://www.producthunt.com/products/utter-ai-dictation-for-mac-iphone | «Custom AI prompts» para limpiar, reescribir o estructurar; uso en todo el sistema. |
| 7 | feature board | https://utter.featurebase.app/ | Petición marcada como planned: modo que formatee solo según el contexto (correo, nota, mensaje). |
| 8 | app store listing (otra app) | https://play.google.com/store/apps/details?id=com.arran.dicta | «Utter: AI Voice Keyboard» para Android: teclado QWERTY completo con emojis, voz integrada, herramientas Polish y Translate. |
| 9 | review roundup | https://techcrunch.com/2025/12/30/the-best-ai-powered-dictation-apps-of-2025/ | Contexto del mercado. |

## Core loop

Hablar en cualquier campo de texto y obtener, en el cursor, texto ya limpio en el formato que querías: mensaje, correo o nota.

## Screens

Las pantallas de Utter se infieren de las fuentes (no hubo acceso a capturas). Las de la columna «ruta» son las de **nuestra** versión en Android.

| ID | screen | route / how to reach | purpose | key components | states seen |
| --- | --- | --- | --- | --- | --- |
| S01 | Bienvenida y configuración | primera apertura → Ajustes | permisos, modelo de voz, activar teclado | pasos con ✓, botones Permitir / Descargar / Activar | sin permiso, descargando, listo, teléfono incompatible |
| S02 | Teclado de dictado | teclado del sistema en cualquier app | dictar e insertar en el cursor | botón de micrófono grande, selector de modo, «otro estilo», deshacer, espacio, borrar, intro, cambiar teclado | detenido, escuchando, procesando, error, sin modelo |
| S03 | Selector de modo (en el teclado) | tocar el chip de modo en S02 | elegir cómo se transforma el dictado | lista de chips: Limpio, Mensaje, Correo, Notas, personalizados | normal, modo activo |
| S04 | Historial de dictados | app → Historial; o desde el teclado | recuperar, copiar o reinsertar dictados | lista por fecha, texto crudo y final, modo usado | vacío, lleno |
| S05 | Detalle de un dictado | tocar un elemento de S04 | ver crudo y final, reaplicar otro modo, copiar, compartir, borrar | texto, chips de modo, botones | normal, reprocesando |
| S06 | Modos | app → Modos | ver, crear y editar modos | lista de modos con descripción, botón Nuevo | sólo predeterminados, con personalizados |
| S07 | Editor de modo | S06 → Nuevo o un modo | definir nombre e instrucciones | nombre, instrucciones, opciones (muletillas, formato), probar con un ejemplo | nuevo, editando, error de validación |
| S08 | Vocabulario | app → Vocabulario | nombres y términos que deben escribirse bien | lista, añadir, reemplazos «dicho → escrito» | vacío, lleno |
| S09 | Ensayo (documento largo) | app → inicio | dictar textos largos dentro de la app | editor, micrófono, copiar, compartir, leer en voz alta | vacío, lleno, escuchando |
| S10 | Ajustes | app → Ajustes | idioma, pausa, modelo de voz, modelo de IA local, sonidos, Bluetooth | interruptores, deslizadores, filas de modelo | — |

## Flows

```
F01 Dictar en cualquier app (el bucle central)
    app ajena → S02 (cambiar a teclado Dictado) → hablar → pausa → texto en el cursor
    happy path clicks: 1 (cambiar de teclado; con «escuchar al abrir», hablar es automático)
    edge: sin permiso de micrófono, sin modelo, cambio de campo a mitad, ruido, silencio que alucina

F02 Dictar con un modo concreto (correo, mensaje, notas)
    S02 → S03 elegir modo → hablar → texto transformado en el cursor
    happy path clicks: 2
    edge: modo que necesita IA local sin modelo de IA descargado, texto muy largo, idioma mezclado

F03 Probar otro estilo sin volver a grabar
    S02 (tras insertar) → «otro estilo» → S03 → el último texto insertado se reemplaza
    happy path clicks: 2
    edge: el texto del campo cambió desde la inserción (no se puede reemplazar con seguridad)

F04 Editar con la voz el texto seleccionado
    seleccionar texto en la app → S02 → botón «editar por voz» → decir la instrucción («hazlo más formal») → reemplazo
    happy path clicks: 2 + selección
    edge: nada seleccionado, la instrucción no se entiende, sin modelo de IA

F05 Recuperar un dictado anterior
    S02 o app → S04 → S05 → copiar / insertar / reaplicar modo
    happy path clicks: 3
    edge: historial vacío, dictado muy antiguo

F06 Crear un modo propio
    S06 → S07 → nombre + instrucciones → probar → guardar → aparece en S03
    happy path clicks: 4
    edge: instrucciones vacías, nombre repetido

F07 Configuración inicial
    S01 → permiso → descargar modelo de voz (y, opcional, el de IA) → activar teclado → elegirlo
    happy path clicks: 6
    edge: sin Wi-Fi, descarga cortada, procesador incompatible
```

## Components

| component | variants | states | used on |
| --- | --- | --- | --- |
| Botón de micrófono | grande (teclado), FAB extendido (app) | detenido, escuchando (halo según nivel), procesando, deshabilitado | S02, S09 |
| Chip de modo | normal, activo, personalizado | normal, seleccionado | S02, S03, S05 |
| Tecla | icono, texto, ancha (espacio) | normal, pulsada, pulsación larga | S02 |
| Línea de estado | información, error | — | S02, S09 |
| Fila de dictado | — | normal, pulsada | S04 |
| Fila de modelo | voz, IA | no instalado, descargando (barra), instalado, activo | S01, S10 |
| Interruptor y deslizador | — | on/off | S10, S07 |
| Diálogo de confirmación | borrar, documento nuevo | — | S04, S06, S09 |

## Inferred data model

```
Dictado     id, creado_en, texto_crudo, texto_final, modo_id, idioma, app_origen (paquete), duracion_ms
            evidence: historial y «otro estilo sin volver a grabar» (utter.to), sincronización de transcripciones (HN)
            confidence: high que existe; medium en los campos

Modo        id, nombre, instrucciones, predeterminado (bool), orden, quitar_muletillas, formato (texto | markdown | correo)
            evidence: «custom AI prompts», «write your own instructions», notas en Markdown, correo (utter.to, PH, HN)
            confidence: high

ModoPorApp  paquete_app, modo_id
            evidence: «remembers the last mode used per app» en la versión Mac (búsqueda)
            confidence: medium

Termino     id, escrito, dicho (opcional, para reemplazos)
            evidence: los comentarios de HN destacan la precisión en nombres y jerga; no se confirmó un diccionario en Utter
            confidence: guess (función nuestra, motivada por esa queja)

Ajustes     idioma, pausa_ms, modelo_voz, modelo_ia, sonidos, bluetooth, escuchar_al_abrir
            evidence: nuestra app
            confidence: high
```

Relationships: Modo 1-n Dictado, Modo 1-n ModoPorApp.

## Feature matrix

See `features.csv`. Must: 9, should: 9, could: 5, skip: 6.
La columna `clone` refleja lo que **ya existe** en `android/` hoy, y no empieza en `no`, porque el motor y el teclado ya se construyeron antes de esta recon.

## Out of scope (cannot or should not be cloned)

- **Transcripción en la nube con GPT-4o y la opción BYOK**: van contra el requisito de funcionar sin internet. Queda como posible «could» en el futuro.
- **Sincronización por iCloud entre dispositivos**: es infraestructura de Apple. Además, el usuario quiere todo en un solo teléfono.
- **Notas de reuniones (grabar y resumir reuniones)**: es otro producto, fuera del bucle de dictado.
- **Suscripción Pro y pagos**: es uso personal, no hay nada que cobrar.
- **Atajos globales de teclado de Mac**: es otra plataforma. En Windows se verá aparte.
- **Nombre, logo, textos y colores de Utter**: la app se llama Dictado y tiene su propia marca.

## Size

Screens 10, flows 7, entities 5. Hard parts:
1. **Modos con IA sin internet**: necesita un modelo de lenguaje pequeño dentro del teléfono (llama.cpp con un modelo de unos 0,5 a 1,5 mil millones de parámetros) compartiendo ggml con whisper.cpp, con tiempos razonables en móvil.
2. **«Otro estilo» y «editar por voz» en apps ajenas**: reemplazar texto con seguridad mediante el InputConnection, sin borrar lo que no es nuestro.
3. **Calidad en español** de un modelo de IA pequeño, sin que invente contenido.

Size: **M** (unas semanas). Los modos sin IA (reglas) y el historial son S; los modos con IA local son la parte M.
