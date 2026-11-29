# Dictado

Dictado por voz que convierte lo que dices en texto limpio y bien puntuado mientras hablas. Sirve para escribir ensayos, notas o ideas sueltas, incluso manejando o con audífonos.

- **Reconocimiento de voz en vivo**: el navegador transcribe mientras hablas. El texto gris es lo que todavía está oyendo.
- **Puntuación con IA (Claude)**: cada vez que haces una pausa, la IA puntúa el tramo. Pone comas, puntos, signos ¿? y ¡!, comillas, mayúsculas y acentos. También corrige palabras que el reconocedor escuchó mal. Los últimos tramos se vuelven a puntuar juntos, así que una frase cortada por una pausa queda bien unida. El texto azul es esa parte que todavía puede cambiar.
- **Dos modos**:
  - **Fiel**: tus palabras exactas. Sólo agrega puntuación y quita muletillas ("eh", "este", "o sea"…).
  - **Pulido**: mantiene tu voz y tus ideas, pero corrige la gramática y deja el texto listo para publicar.
- **Revisión final**: la IA revisa el documento completo y arregla las uniones entre tramos. Con «Deshacer» recuperas la versión anterior.
- **Modo conducción**: deja sólo el texto en grande y un botón enorme, con pitidos al empezar y al parar. La pantalla no se apaga mientras dictas.
- **Lectura en voz alta**: «Leer último» (o di "léeme lo último") lee el último párrafo. El micrófono se pausa mientras lee para no transcribirse a sí mismo.
- El documento se guarda en el navegador. Puedes copiarlo, descargarlo como `.txt` o compartirlo desde el móvil.

## Comandos de voz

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

## Puesta en marcha

Necesitas Node.js 22.9 o más reciente y una clave de API de Anthropic (https://console.anthropic.com).

```bash
npm install
cp .env.example .env      # y pon tu ANTHROPIC_API_KEY
npm start
```

Abre http://localhost:3000 en **Chrome, Edge o Safari**. Firefox no tiene reconocimiento de voz.

### Usarlo en el celular

Para usar el micrófono, el navegador exige **HTTPS** (o `localhost`). Tienes dos opciones:

1. **Desplegarlo** en un servicio con HTTPS, como Render, Railway o Fly.io. Configura `ANTHROPIC_API_KEY` y **también `APP_TOKEN`** con un código que sólo tú conozcas, para que nadie más gaste tu saldo. La app te lo pedirá una vez.
2. **Túnel temporal** desde tu computadora (por ejemplo `cloudflared tunnel --url http://localhost:3000`). Abre la URL HTTPS que te dé en el móvil.

Desde el menú del navegador, «Añadir a pantalla de inicio» la deja como una app.

## Variables de entorno

| Variable | Para qué |
|---|---|
| `ANTHROPIC_API_KEY` | Clave de la API (obligatoria) |
| `APP_TOKEN` | Código de acceso opcional para proteger el servidor |
| `PORT` | Puerto (3000 por defecto) |
| `DICTADO_MODEL` | Modelo de Claude (`claude-opus-5-5` por defecto) |

## Cómo funciona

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
