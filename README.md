# Dictado

Dictado por voz que convierte lo que dices en texto limpio y bien puntuado mientras hablas. Sirve para escribir ensayos, notas o ideas sueltas, incluso manejando o con audífonos.

Hay dos versiones: una **app de Android** que funciona sin internet (con teclado propio) y una **versión web** que usa Claude para puntuar.

## App de Android (sin internet)

En la carpeta `android/` está la app nativa: **un teclado de dictado** para escribir con la voz en cualquier app (WhatsApp, Gmail, Docs…) y **una pantalla de ensayo** para textos largos.

- **Todo en el teléfono**: usa Whisper (whisper.cpp) dentro del dispositivo. Tu voz no sale del teléfono y funciona sin señal. Sólo necesitas internet una vez, para descargar el modelo de voz.
- **Texto puntuado y limpio**: Whisper entrega el texto con comas, puntos y mayúsculas. Después, la app quita muletillas ("eh", "mmm", palabras repetidas), agrega los ¿ y ¡ que falten y descarta frases fantasma típicas del silencio ("Subtítulos por la comunidad de Amara.org").
- **Por frases**: el texto aparece en cada pausa (0,9 s por defecto, configurable), no letra por letra.
- **Comandos**: "punto y aparte" / "nuevo párrafo" siempre funcionan. "Coma", "punto", "dos puntos", "abre comillas"… se activan en Ajustes.
- **Audífonos Bluetooth**: si están conectados, usa su micrófono.

### Instalar en Android

1. En GitHub, entra a **Releases** del repositorio y abre la versión más reciente "Dictado Android".
2. Desde el teléfono, descarga **Dictado.apk** y ábrelo. Android pedirá permiso para instalar apps de esa fuente (Chrome o Archivos).
3. Abre Dictado → menú ⋮ → **Ajustes y teclado**:
   1. Permite el micrófono.
   2. Descarga el modelo **Equilibrado** (≈190 MB, con Wi-Fi).
   3. Activa el teclado «Dictado (voz)» y elígelo.
4. En cualquier app, cambia al teclado Dictado (ícono de teclado abajo o en notificaciones) y habla. El botón ⌨ vuelve a tu teclado normal.

Requisitos: Android 8 o superior, procesador ARM de 64 bits de 2018 en adelante (ARMv8.2).

Cada cambio en `android/` hace que GitHub Actions ejecute las pruebas, compile el APK y lo publique como versión de prueba. Todos los APK van firmados con la misma clave de desarrollo (`android/app/dictado-dev.keystore`), así que cada versión se instala encima de la anterior sin perder el modelo descargado.

## Versión web

Funciona en el navegador (Chrome, Edge, Safari) con un pequeño servidor Node y la API de Claude.

- **Reconocimiento de voz en vivo**: el navegador transcribe mientras hablas. El texto gris es lo que todavía está oyendo.
- **Puntuación con IA (Claude)**: cada vez que haces una pausa, la IA puntúa el tramo. Pone comas, puntos, signos ¿? y ¡!, comillas, mayúsculas y acentos. También corrige palabras que el reconocedor escuchó mal. Los últimos tramos se vuelven a puntuar juntos, así que una frase cortada por una pausa queda bien unida. El texto azul es esa parte que todavía puede cambiar.
- **Dos modos**:
  - **Fiel**: tus palabras exactas. Sólo agrega puntuación y quita muletillas ("eh", "este", "o sea"…).
  - **Pulido**: mantiene tu voz y tus ideas, pero corrige la gramática y deja el texto listo para publicar.
- **Revisión final**: la IA revisa el documento completo y arregla las uniones entre tramos. Con «Deshacer» recuperas la versión anterior.
- **Modo conducción**: deja sólo el texto en grande y un botón enorme, con pitidos al empezar y al parar. La pantalla no se apaga mientras dictas.
- **Lectura en voz alta**: «Leer último» (o di "léeme lo último") lee el último párrafo. El micrófono se pausa mientras lee para no transcribirse a sí mismo.
- El documento se guarda en el navegador. Puedes copiarlo, descargarlo como `.txt` o compartirlo desde el móvil.

### Comandos de voz (web)

| Dices | Resultado |
|---|---|
| "punto", "coma", "dos puntos", "punto y coma" | Inserta el signo |
| "entre comillas…", "abre/cierra paréntesis" | Comillas o paréntesis |
| "punto y aparte", "nuevo párrafo" | Empieza un párrafo nuevo |
| "nueva línea" | Salto de línea |
| "no, mejor dicho…" | Se queda sólo la versión corregida |
| "borra eso" | Elimina lo último que dijiste |
| "deshacer" | Revierte el último borrado o revisión |
| "léeme lo último" | Lee en voz alta el último párrafo |
| "detén el dictado" | Deja de escuchar |

Atajo en computadora: **Ctrl/Cmd + Shift + D** empieza o detiene el dictado.

### Puesta en marcha (web)

Necesitas Node.js 22.9 o más reciente y una clave de API de Anthropic (https://console.anthropic.com).

```bash
npm install
cp .env.example .env      # y pon tu ANTHROPIC_API_KEY
npm start
```

Abre http://localhost:3000 en **Chrome, Edge o Safari**. Firefox no tiene reconocimiento de voz.

### Usar la versión web en el celular

Para usar el micrófono, el navegador exige **HTTPS**. La forma más sencilla es publicarla gratis en Render:

1. Entra a https://render.com con tu cuenta de GitHub.
2. **New → Blueprint** y elige este repositorio (y la rama donde está el código). Render lee `render.yaml`.
3. Te pedirá dos valores:
   - `ANTHROPIC_API_KEY`: tu clave de API.
   - `APP_TOKEN`: un código que sólo tú conozcas, para que nadie más gaste tu saldo.
4. Cuando termine, abre la URL `https://dictado-xxxx.onrender.com` en **Chrome para Android**, acepta el permiso de micrófono y escribe tu código.
5. Menú ⋮ → **Añadir a pantalla de inicio** para tenerla como app.

En el plan gratuito, el servidor se duerme tras 15 minutos sin uso; la primera petición después tarda unos 30 a 60 segundos.

En Android, el reconocimiento escucha frase por frase y se reinicia solo. Es posible que oigas el sonido del sistema al reiniciarse. Si te molesta, baja el volumen de notificaciones.

**Alternativa sin publicar**: arráncala en tu PC (`npm start`) y crea un túnel HTTPS temporal con `cloudflared tunnel --url http://localhost:3000`. Abre en el teléfono la URL que te dé.

### Variables de entorno (web)

| Variable | Para qué |
|---|---|
| `ANTHROPIC_API_KEY` | Clave de la API (obligatoria) |
| `APP_TOKEN` | Código de acceso opcional para proteger el servidor |
| `PORT` | Puerto (3000 por defecto) |
| `DICTADO_MODEL` | Modelo de Claude (`claude-opus-5-5` por defecto) |

### Cómo funciona (web)

```
voz ──► reconocimiento del navegador ──► tramos crudos (en cada pausa)
                                           │
                                           ▼
                          servidor Node ──► Claude (streaming, esfuerzo bajo)
                                           │
                                           ▼
             texto fijo  +  ventana revisable (últimos tramos, se vuelve a puntuar)
```

- `public/app.js`: reconocimiento de voz, cola de tramos, comandos, edición, lectura y exportación.
- `server.js`: sirve la página y expone `/api/pulir` (puntúa un tramo con el texto anterior como contexto) y `/api/revisar` (revisión final), los dos en streaming. La clave de API se queda en el servidor.
- Si la IA falla, el tramo se guarda tal cual lo oyó el reconocedor, así nunca pierdes lo que dijiste.

## Consejos para manejar

- Activa el **modo conducción** y empieza a dictar antes de arrancar. El reconocimiento se reanuda solo después de los silencios.
- Usa "léeme lo último" para confirmar lo escrito sin mirar la pantalla.
- Si el teléfono bloquea la pantalla o cambias de app, el navegador deja de escuchar. Mantén la app en primer plano.
- Respeta las leyes de tránsito: no toques la pantalla mientras manejas.
