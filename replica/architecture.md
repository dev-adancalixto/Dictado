# Arquitectura: Dictado para Android (funciones al estilo Utter, sin internet)

Lee `replica/recon.md` y `replica/features.csv`. Todo corre en el teléfono: no hay servidor, cuentas ni red, salvo para descargar los modelos una vez.

## 1. Stack

| capa | elección | por qué |
| --- | --- | --- |
| app | Kotlin + vistas XML (la app ya existe en `android/`) | ya funciona y compila en CI; no conviene cambiar de framework a mitad |
| teclado | `InputMethodService` (`TecladoDictado`) | la única forma de escribir en cualquier app en Android |
| voz a texto | whisper.cpp v1.9.6 por JNI (`libdictado.so`) | ya integrado; transcribe con puntuación en el dispositivo |
| IA para los modos | llama.cpp b12800 por JNI, en **otra** biblioteca (`libdictado_ia.so`) | cada .so enlaza su propia copia de ggml de forma estática con símbolos ocultos (`--exclude-libs,ALL`); así no chocan las dos versiones de ggml |
| modelo de IA | Qwen2.5 Instruct en GGUF Q4_K_M: 1.5B (≈1,1 GB, recomendado) o 0.5B (≈0,4 GB, rápido), o un .gguf importado | licencia Apache 2.0, buen español, plantilla de chat incluida en el archivo |
| base de datos | SQLite del sistema (`SQLiteOpenHelper`), sin dependencias | historial, modos, modo por app y vocabulario; consultas simples |
| ajustes | `SharedPreferences` (clase `Ajustes`, ya existe) | valores sueltos |
| CI | GitHub Actions: pruebas, APK y versión de prueba (ya existe) | el entorno de desarrollo no tiene SDK de Android |

## 2. Esquema

En `replica/schema.sql`; se aplica en `BaseDatos.onCreate`. En SQLite no hay uuid ni timestamptz: los ids son `INTEGER PRIMARY KEY` y las fechas son milisegundos UTC en `INTEGER`. No hay usuarios porque la app es de una sola persona en un solo teléfono, así que no hace falta control de acceso. La base está en el almacenamiento privado de la app.

## 3. «API» interna (no hay servidor)

Cada flujo se apoya en llamadas Kotlin, no en rutas HTTP.

| llamada | qué hace | quién la usa | entrada | salida | flujo |
| --- | --- | --- | --- | --- | --- |
| `MotorDictado.iniciar(oyente, previo, modo)` | escucha, segmenta y transcribe | teclado, ensayo | contexto, modo | tramos limpios (modo sin IA) o el texto completo al detener (modo con IA) | F01, F02 |
| `MotorDictado.detener()` | cierra el tramo actual y procesa | teclado, ensayo | — | texto final | F01, F02 |
| `Modos.aplicar(crudo, modo, contexto)` | reglas (Limpio, Fiel) o IA local (resto) | motor, historial | texto crudo, modo | texto final | F02, F03, F05 |
| `MotorIA.generar(sistema, usuario, maxTokens)` | inferencia de llama.cpp, cancelable | Modos | prompts | texto | F02–F04, F06 |
| `MotorDictado.instruccion(oyente)` | graba una sola instrucción hablada y la devuelve sin modo | teclado (editar selección) | — | texto de la instrucción | F04 |
| `Historial.guardar/listar/obtener/borrar` | CRUD del historial | motor, pantalla Historial | Dictado | — | F05 |
| `Modos.listar/guardar/borrar`, `Modos.paraApp(paquete)` | CRUD de modos y modo recordado por app | teclado, pantalla Modos | Modo | — | F02, F06 |
| `Vocabulario.indicacion()`, `Vocabulario.aplicar(texto)` | glosario para Whisper y reemplazos «dicho → escrito» | motor | — | — | F01 |

Trabajos en segundo plano: la descarga de modelos (ya existe) y la carga perezosa del modelo de IA en un hilo propio («ia»), separado del de Whisper para que transcribir no espere a la IA.

## 4. Partes delicadas

- **Memoria**: Whisper small (≈0,5 GB en RAM) más Qwen 1.5B (≈1,3 GB) pueden no caber juntos en teléfonos de 4 GB. La IA se carga sólo al usar un modo con IA y se libera tras 2 minutos sin uso o con `onTrimMemory`.
- **Tiempo**: la IA tarda unos 5 a 15 s en un correo de 100 palabras. El teclado muestra «Redactando…» con un botón Cancelar. Los modos sin IA siguen siendo instantáneos.
- **No inventar**: prompts estrictos («no añadas información»), temperatura 0.2 y un tope de tokens de 2× la entrada más 64. Si la salida mide más de 3× la entrada o sale vacía, se inserta el texto Limpio y se avisa.
- **Reemplazos en apps ajenas** («otro estilo», «editar selección»): sólo se reemplaza si el texto justo antes del cursor coincide exactamente con lo que insertamos, o si hay una selección activa. Si no, el resultado se copia al portapapeles.
- **Ocultar el teclado a mitad de proceso**: el resultado se guarda en el historial y se copia al portapapeles.
- **Idiomas**: Whisper admite unos 99. La IA de 0.5B/1.5B funciona bien en español e inglés y peor en idiomas minoritarios; se avisa en la pantalla de modos.
- **Borrar datos**: el historial se puede vaciar desde Ajustes. Todo es local; desinstalar la app lo borra todo.

## 5. Orden de construcción

1. **Rebanada vertical**: modo con IA de punta a punta (F02 con «Correo»): biblioteca `libdictado_ia.so`, descarga del modelo, `MotorIA`, `Modos.aplicar`, y el teclado inserta el resultado al detener.
   Pantallas S02, S03, S10. Tablas `modos`.
2. **Imprescindibles**:
   - Historial (S04, S05; tabla `dictados`).
   - Selector de modos predeterminados más modos propios (S03, S06, S07).
   - «Otro estilo» (F03).
   - Idiomas ampliados (S10).
3. **Deseables**:
   - Editar la selección por voz (F04).
   - Vocabulario (S08; tabla `terminos`).
   - Mantener pulsado para hablar.
   - Modo recordado por app (tabla `modo_por_app`).
   - Modo Notas en Markdown.
   - Contexto del campo en el prompt.
4. **Opcionales**: traducir al dictar (Whisper `translate`, sin IA) y formato automático según la app.
5. **Arreglos** de `/replica-entrepreneur` cuando se ejecute.
