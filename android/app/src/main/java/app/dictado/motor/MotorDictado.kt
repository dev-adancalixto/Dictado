package app.dictado.motor

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import app.dictado.Ajustes
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * El motor de dictado, compartido por el teclado y la pantalla de ensayo:
 * micrófono -> detector de pausas -> Whisper (en el teléfono) -> limpieza -> texto.
 * Todo ocurre en el dispositivo; no se envía audio ni texto a internet.
 */
object MotorDictado {

    enum class Estado { DETENIDO, PREPARANDO, ESCUCHANDO, TRANSCRIBIENDO }

    interface Oyente {
        fun alCambiarEstado(estado: Estado)
        fun alNivel(nivel: Float) {}
        fun alTexto(texto: String)
        fun alError(mensaje: String)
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
    private val enCola = AtomicInteger(0)
    private var grabador: Grabador? = null
    private var oyente: Oyente? = null

    var estado = Estado.DETENIDO
        private set

    val escuchando: Boolean get() = grabador != null

    fun esOyente(o: Oyente) = oyente === o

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

    fun iniciar(c: Context, nuevoOyente: Oyente, textoPrevio: String) {
        detener()
        val error = problema(c)
        if (error != null) {
            nuevoOyente.alError(error)
            return
        }
        val app = c.applicationContext
        val ajustes = Ajustes(app)
        val ruta = Modelos.rutaActiva(app)!!.path
        val idioma = ajustes.idioma
        val opciones = ajustes.opcionesLimpieza()
        oyente = nuevoOyente
        rutaPedida = ruta
        ultimoTexto = textoPrevio.takeLast(400)

        trabajador.execute {
            val ok = asegurarModelo(ruta)
            principal.post {
                if (!ok) {
                    if (oyente === nuevoOyente) {
                        nuevoOyente.alError("No se pudo cargar el modelo de voz. Bórralo y vuelve a descargarlo en Ajustes.")
                        detener()
                    }
                } else {
                    actualizarEstado()
                }
            }
        }

        val segmentador = Segmentador(pausaMs = ajustes.pausaMs) { audio ->
            transcribirEnCola(audio, idioma, opciones, nuevoOyente)
        }
        var ultimoNivel = 0L
        val nuevo = Grabador(
            app,
            ajustes.bluetooth,
            alAudio = { bufer, n ->
                segmentador.alimentar(bufer, n)
                val ahora = SystemClock.uptimeMillis()
                if (ahora - ultimoNivel > 70) {
                    ultimoNivel = ahora
                    val nivel = segmentador.nivel
                    principal.post { if (oyente === nuevoOyente) nuevoOyente.alNivel(nivel) }
                }
            },
            alTerminar = { segmentador.vaciar() },
            alError = { mensaje ->
                principal.post {
                    if (oyente === nuevoOyente) {
                        nuevoOyente.alError(mensaje)
                        detener()
                    }
                }
            },
        )
        grabador = nuevo
        nuevo.iniciar()
        actualizarEstado()
    }

    /** Deja de escuchar. Lo que ya se dijo se sigue transcribiendo y se entrega al mismo oyente. */
    fun detener() {
        grabador?.detener()
        grabador = null
        actualizarEstado()
    }

    private fun transcribirEnCola(audio: FloatArray, idioma: String, opciones: OpcionesLimpieza, destino: Oyente) {
        enCola.incrementAndGet()
        principal.post { actualizarEstado() }
        trabajador.execute {
            val limpio = try {
                if (contexto == 0L) "" else {
                    val inicio = SystemClock.uptimeMillis()
                    val bruto = WhisperNativo.transcribir(contexto, audio, idioma, indicacion(idioma), Cpu.hilos)
                    Log.i("MotorDictado", "Tramo de ${audio.size / 16}ms en ${SystemClock.uptimeMillis() - inicio}ms: $bruto")
                    Limpiador.limpiar(bruto, opciones)
                }
            } catch (e: Throwable) {
                Log.e("MotorDictado", "Error transcribiendo", e)
                ""
            }
            if (limpio.isNotEmpty()) ultimoTexto = (ultimoTexto + " " + limpio).takeLast(400)
            enCola.decrementAndGet()
            principal.post {
                if (limpio.isNotEmpty()) destino.alTexto(limpio)
                actualizarEstado()
            }
        }
    }

    /**
     * Indicación inicial para Whisper: el final de lo ya escrito, para que mantenga el estilo y los nombres.
     * Al empezar de cero se usa una frase bien puntuada, que lo anima a usar ¿? ¡! y comas.
     */
    private fun indicacion(idioma: String): String {
        val previo = ultimoTexto.trim()
        if (previo.length > 20) {
            val corte = previo.length - 220
            val desde = if (corte <= 0) 0 else previo.indexOf(' ', corte).let { if (it < 0) corte else it + 1 }
            return previo.substring(desde)
        }
        return when (idioma) {
            "en" -> "Hello, how are you? I'm fine, thanks. Today I want to tell you something."
            "auto" -> ""
            else -> "Hola, ¿qué tal? Muy bien, gracias. Hoy quiero contarte algo importante."
        }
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
        contexto = runCatching { WhisperNativo.cargar(ruta) }.getOrDefault(0L)
        if (contexto == 0L) return false
        rutaCargada = ruta
        modeloListo = ruta
        Log.i("MotorDictado", "Modelo cargado en ${SystemClock.uptimeMillis() - inicio}ms: ${WhisperNativo.infoSistema()}")
        return true
    }

    private fun actualizarEstado() {
        val nuevo = when {
            grabador != null && modeloListo != rutaPedida -> Estado.PREPARANDO
            enCola.get() > 0 -> Estado.TRANSCRIBIENDO
            grabador != null -> Estado.ESCUCHANDO
            else -> Estado.DETENIDO
        }
        estado = nuevo
        oyente?.alCambiarEstado(nuevo)
    }
}
