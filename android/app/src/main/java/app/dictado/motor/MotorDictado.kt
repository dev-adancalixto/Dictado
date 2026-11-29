package app.dictado.motor

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import app.dictado.Ajustes
import app.dictado.Registro
import app.dictado.datos.Historial
import app.dictado.datos.Modo
import app.dictado.datos.RepoVocabulario
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * El motor de dictado, compartido por el teclado y la pantalla de ensayo:
 * micrófono -> detector de pausas -> Whisper (en el teléfono) -> limpieza -> vocabulario -> modo -> texto.
 *
 * - Modos sin IA (Limpio, Inglés): cada frase se entrega al terminarla, para escribir mientras hablas.
 * - Modos con IA (Mensaje, Correo, Notas…): se junta todo lo dictado y, al detener, la IA local lo transforma.
 * Todo ocurre en el dispositivo; no se envía audio ni texto a internet.
 */
object MotorDictado {

    enum class Estado { DETENIDO, PREPARANDO, ESCUCHANDO, TRANSCRIBIENDO, REDACTANDO }

    /** Qué se hace con lo dictado en esta sesión. */
    data class Peticion(
        val modo: Modo,
        val textoPrevio: String,
        val appOrigen: String?,
        /** true: sólo se quiere el texto (por ejemplo, una instrucción para editar); no se aplica el modo ni se guarda. */
        val soloCaptura: Boolean = false,
    )

    data class Resultado(val crudo: String, val final: String, val modo: Modo, val aviso: String?)

    interface Oyente {
        fun alCambiarEstado(estado: Estado)
        fun alNivel(nivel: Float) {}
        /** Frase lista para escribir ya (modos sin IA). */
        fun alTexto(texto: String)
        /** Lo dictado hasta ahora, como vista previa (modos con IA y capturas). */
        fun alParcial(texto: String) {}
        /** Al terminar todo después de detener. En modos con IA trae el texto ya transformado. */
        fun alTerminar(resultado: Resultado) {}
        fun alError(mensaje: String)
    }

    /** Estado de un dictado, desde que se pulsa el micrófono hasta que termina de procesarse. */
    private class Sesion(val peticion: Peticion, val oyente: Oyente, val idioma: String, val opciones: OpcionesLimpieza) {
        val tramos = mutableListOf<String>()   // sólo desde el hilo "whisper"
        /** Toda la grabación (hasta 60 s), por si el detector de voz no encontró nada: red de seguridad. */
        val audioCompleto = ArrayList<ShortArray>()
        var muestras = 0
        val inicio = SystemClock.uptimeMillis()
        @Volatile var redactando = false
        val porTramos: Boolean get() = !peticion.modo.usaIa && !peticion.soloCaptura
    }

    private val principal = Handler(Looper.getMainLooper())
    private val trabajador = Executors.newSingleThreadExecutor { r ->
        Thread(r, "whisper").apply { priority = Thread.MAX_PRIORITY }
    }

    // Sólo se tocan desde el hilo "whisper".
    private var contexto = 0L
    private var rutaCargada: String? = null

    @Volatile private var modeloListo: String? = null
    private var rutaPedida: String? = null
    @Volatile private var ultimoTexto = ""
    @Volatile private var vocabulario: List<Pair<String, String?>> = emptyList()
    private val enCola = AtomicInteger(0)
    private var grabador: Grabador? = null
    private var sesion: Sesion? = null

    var estado = Estado.DETENIDO
        private set

    val escuchando: Boolean get() = grabador != null

    fun esOyente(o: Oyente) = sesion?.oyente === o

    /** Mensaje con lo que falta para poder dictar, o null si todo está listo. */
    fun problema(c: Context): String? = when {
        !Cpu.compatible -> "El procesador de este teléfono no es compatible (se necesita un ARM de 64 bits de 2018 o más reciente)."
        !WhisperNativo.disponible() -> "No se pudo cargar el motor de voz en este teléfono."
        ContextCompat.checkSelfPermission(c, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ->
            "Falta el permiso del micrófono. Abre la app Dictado para darlo."
        Modelos.rutaActiva(c) == null -> "Falta el modelo de voz. Abre la app Dictado para descargarlo (sólo una vez)."
        else -> null
    }

    /** Carga el modelo en segundo plano para que el primer dictado no espere. */
    fun precargar(c: Context) {
        if (problema(c) != null) return
        val ruta = Modelos.rutaActiva(c)?.path ?: return
        if (modeloListo == ruta) return
        trabajador.execute { asegurarModelo(ruta) }
    }

    fun iniciar(c: Context, oyente: Oyente, peticion: Peticion) {
        detener()
        val error = problema(c)
        if (error != null) {
            oyente.alError(error)
            return
        }
        val app = c.applicationContext
        val ajustes = Ajustes(app)
        val ruta = Modelos.rutaActiva(app)!!.path
        val nueva = Sesion(peticion, oyente, ajustes.idioma, ajustes.opcionesLimpieza())
        sesion = nueva
        rutaPedida = ruta
        ultimoTexto = peticion.textoPrevio.takeLast(400)
        vocabulario = RepoVocabulario(app).listar().map { it.escrito to it.dicho }

        trabajador.execute {
            val ok = asegurarModelo(ruta)
            principal.post {
                if (!ok) {
                    if (sesion === nueva) {
                        oyente.alError("No se pudo cargar el modelo de voz. Bórralo y vuelve a descargarlo en Ajustes.")
                        detener()
                    }
                } else {
                    actualizarEstado()
                }
            }
        }

        Registro.i(
            "MotorDictado",
            "Inicio: modo=${peticion.modo.clave}, idioma=${nueva.idioma}, modelo=${java.io.File(ruta).name} " +
                "(${java.io.File(ruta).length() / 1_000_000} MB), pausa=${ajustes.pausaMs} ms, bluetooth=${ajustes.bluetooth}",
        )
        val segmentador = Segmentador(pausaMs = ajustes.pausaMs) { audio ->
            Registro.i("MotorDictado", "Tramo de voz detectado: ${audio.size / 16} ms")
            transcribirEnCola(app, audio, nueva)
        }
        var ultimoNivel = 0L
        val nuevo = Grabador(
            app,
            ajustes.bluetooth,
            alAudio = { bufer, n ->
                segmentador.alimentar(bufer, n)
                if (nueva.muestras < Segmentador.FRECUENCIA * 60) {
                    nueva.audioCompleto += bufer.copyOf(n)
                    nueva.muestras += n
                }
                val ahora = SystemClock.uptimeMillis()
                if (ahora - ultimoNivel > 70) {
                    ultimoNivel = ahora
                    val nivel = segmentador.nivel
                    principal.post { if (sesion === nueva) oyente.alNivel(nivel) }
                }
            },
            alTerminar = {
                // Hilo del grabador: se entrega el último tramo y después se cierra la sesión,
                // en orden, detrás de las transcripciones pendientes.
                segmentador.vaciar()
                Registro.i(
                    "MotorDictado",
                    "Fin de grabación: nivel máximo=%.4f, ruido=%.4f, tramos=%d".format(
                        segmentador.maxRms, segmentador.ruidoFondo, segmentador.tramosEntregados,
                    ),
                )
                trabajador.execute { finalizar(app, nueva) }
            },
            alError = { mensaje ->
                Registro.e("MotorDictado", "Error del micrófono: $mensaje")
                principal.post {
                    if (sesion === nueva) {
                        oyente.alError(mensaje)
                        detener()
                    }
                }
            },
        )
        grabador = nuevo
        nuevo.iniciar()
        actualizarEstado()
    }

    /** Deja de escuchar. Lo que ya se dijo se sigue procesando y se entrega al mismo oyente. */
    fun detener() {
        grabador?.detener()
        grabador = null
        actualizarEstado()
    }

    /** Cancela la redacción con IA en curso; se entrega el dictado limpio sin transformar. */
    fun cancelarRedaccion() {
        if (sesion?.redactando == true) MotorIA.cancelar()
    }

    private fun transcribirEnCola(c: Context, audio: FloatArray, s: Sesion) {
        enCola.incrementAndGet()
        principal.post { actualizarEstado() }
        trabajador.execute {
            val limpio = transcribir(audio, s)
            if (limpio.isNotEmpty()) {
                s.tramos += limpio
                ultimoTexto = (ultimoTexto + " " + limpio).takeLast(400)
            }
            val acumulado = unirTramos(s.tramos)
            enCola.decrementAndGet()
            principal.post {
                if (limpio.isNotEmpty()) {
                    if (s.porTramos) s.oyente.alTexto(limpio) else s.oyente.alParcial(acumulado)
                }
                actualizarEstado()
            }
        }
    }

    /** Hilo "whisper": Whisper + limpieza + vocabulario de un trozo de audio. */
    private fun transcribir(audio: FloatArray, s: Sesion): String = try {
        if (contexto == 0L) {
            Registro.e("MotorDictado", "No hay modelo de voz cargado; se descarta el tramo")
            ""
        } else {
            val inicio = SystemClock.uptimeMillis()
            val idioma = if (s.peticion.modo.traduce) "auto" else s.idioma
            val bruto = WhisperNativo.transcribir(
                contexto, amplificar(audio), idioma, indicacion(s.idioma), Cpu.hilos, s.peticion.modo.traduce,
            )
            val opciones = if (s.peticion.modo.traduce) s.opciones.copy(espanol = false) else s.opciones
            val limpio = Redaccion.aplicarVocabulario(Limpiador.limpiar(bruto, opciones), vocabulario)
            Registro.i(
                "MotorDictado",
                "Whisper: ${audio.size / 16} ms de audio en ${SystemClock.uptimeMillis() - inicio} ms → «${bruto.trim()}»" +
                    if (limpio.isEmpty() && bruto.isNotBlank()) " (descartado por la limpieza)" else "",
            )
            limpio
        }
    } catch (e: Throwable) {
        Registro.e("MotorDictado", "Error transcribiendo", e)
        ""
    }

    /** Sube el volumen si el micrófono llega muy bajo (habitual en algunos teléfonos), sin saturar. */
    private fun amplificar(audio: FloatArray): FloatArray {
        var pico = 0f
        for (x in audio) { val a = kotlin.math.abs(x); if (a > pico) pico = a }
        if (pico <= 0.001f || pico >= 0.3f) return audio
        val ganancia = (0.6f / pico).coerceAtMost(25f)
        return FloatArray(audio.size) { audio[it] * ganancia }
    }

    /** Hilo "whisper", después del último tramo: aplica el modo (si usa IA) y guarda en el historial. */
    private fun finalizar(c: Context, s: Sesion) {
        if (s.tramos.isEmpty() && s.muestras > Segmentador.FRECUENCIA / 2) {
            // Red de seguridad: el detector no encontró voz; se transcribe la grabación completa.
            Registro.i("MotorDictado", "El detector no separó tramos; se transcribe toda la grabación (${s.muestras / 16} ms)")
            val todo = FloatArray(s.muestras)
            var i = 0
            for (trozo in s.audioCompleto) for (m in trozo) todo[i++] = m / 32768f
            val paso = Segmentador.FRECUENCIA * 28
            var desde = 0
            while (desde < todo.size) {
                val trozo = todo.copyOfRange(desde, minOf(todo.size, desde + paso))
                val limpio = transcribir(trozo, s)
                if (limpio.isNotEmpty()) s.tramos += limpio
                desde += paso
            }
            if (s.porTramos && s.tramos.isNotEmpty()) {
                val texto = unirTramos(s.tramos)
                principal.post { s.oyente.alTexto(texto) }
            }
        }
        s.audioCompleto.clear()
        val crudo = unirTramos(s.tramos)
        Registro.i("MotorDictado", "Resultado (${s.tramos.size} tramos): «$crudo»")
        val p = s.peticion
        val terminar = { final: String, aviso: String? ->
            if (!p.soloCaptura && final.isNotBlank()) {
                val duracion = SystemClock.uptimeMillis() - s.inicio
                Thread { Historial(c).guardar(crudo, final, p.modo.clave, s.idioma, p.appOrigen, duracion) }.start()
            }
            s.redactando = false
            s.oyente.alTerminar(Resultado(crudo, final, p.modo, aviso))
            actualizarEstado()
        }
        if (crudo.isBlank() || !p.modo.usaIa || p.soloCaptura) {
            principal.post { terminar(crudo, null) }
            return
        }
        s.redactando = true
        principal.post {
            actualizarEstado()
            MotorIA.aplicarModo(c, p.modo, crudo, p.textoPrevio) { final, aviso -> terminar(final, aviso) }
        }
    }

    /** Une los tramos con los mismos espacios y mayúsculas que al escribirlos uno tras otro. */
    private fun unirTramos(tramos: List<String>): String {
        val sb = StringBuilder()
        for (t in tramos) sb.append(Limpiador.unir(sb.toString(), t))
        return sb.toString()
    }

    /**
     * Indicación inicial para Whisper: el glosario personal y el final de lo ya escrito,
     * para que mantenga el estilo y los nombres. Al empezar de cero se usa una frase bien puntuada.
     */
    private fun indicacion(idioma: String): String {
        val glosario = Redaccion.glosario(vocabulario.map { it.first })
        val previo = ultimoTexto.trim()
        val base = if (previo.length > 20) {
            val corte = previo.length - 200
            val desde = if (corte <= 0) 0 else previo.indexOf(' ', corte).let { if (it < 0) corte else it + 1 }
            previo.substring(desde)
        } else {
            when (idioma) {
                "es" -> "Hola, ¿qué tal? Muy bien, gracias. Hoy quiero contarte algo importante."
                "en" -> "Hello, how are you? I'm fine, thanks. Today I want to tell you something."
                else -> ""
            }
        }
        return listOf(glosario, base).filter { it.isNotEmpty() }.joinToString(" ")
    }

    private fun asegurarModelo(ruta: String): Boolean {
        if (rutaCargada == ruta && contexto != 0L) return true
        if (contexto != 0L) {
            WhisperNativo.liberar(contexto)
            contexto = 0L
            rutaCargada = null
            modeloListo = null
        }
        val inicio = SystemClock.uptimeMillis()
        contexto = runCatching { WhisperNativo.cargar(ruta) }
            .onFailure { Registro.e("MotorDictado", "Fallo al cargar el modelo de voz", it) }
            .getOrDefault(0L)
        if (contexto == 0L) {
            Registro.e("MotorDictado", "No se pudo cargar el modelo de voz: $ruta")
            return false
        }
        rutaCargada = ruta
        modeloListo = ruta
        Registro.i("MotorDictado", "Modelo de voz cargado en ${SystemClock.uptimeMillis() - inicio} ms · ${WhisperNativo.infoSistema().trim()}")
        return true
    }

    private fun actualizarEstado() {
        val s = sesion
        val nuevo = when {
            grabador != null && modeloListo != rutaPedida -> Estado.PREPARANDO
            s?.redactando == true -> Estado.REDACTANDO
            enCola.get() > 0 -> Estado.TRANSCRIBIENDO
            grabador != null -> Estado.ESCUCHANDO
            else -> Estado.DETENIDO
        }
        estado = nuevo
        s?.oyente?.alCambiarEstado(nuevo)
    }
}
