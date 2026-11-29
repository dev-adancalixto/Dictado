package app.dictado.motor

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Detecta cuándo hablas y corta el audio en tramos en cada pausa, para transcribirlos por separado.
 * Usa la energía de la señal con un umbral que se adapta al ruido de fondo (coche, calle, oficina).
 * Recibe PCM de 16 bits a 16 kHz, mono. No depende de Android.
 */
class Segmentador(
    var pausaMs: Int = 900,
    private val maxSegundos: Int = 20,
    private val alSegmento: (FloatArray) -> Unit,
) {
    companion object {
        const val FRECUENCIA = 16_000
        private const val MARCO_MS = 30
        private const val MARCO = FRECUENCIA * MARCO_MS / 1000 // 480 muestras
        private const val PRE_ROLL = 10        // 300 ms de audio antes de detectar voz
        private const val INICIO_VOZ = 3       // 90 ms seguidos de voz para empezar un tramo
        private const val COLA_SILENCIO = 10   // 300 ms de silencio que se conservan al final
        private const val VOZ_MINIMA = 8       // menos de 240 ms de voz se considera un ruido suelto
        private const val CALIBRACION = 15     // primeros 450 ms: sólo se mide el ruido de fondo
    }

    private val marcoActual = FloatArray(MARCO)
    private var llenado = 0
    private val previos = ArrayDeque<FloatArray>()
    private val tramo = ArrayList<FloatArray>()
    private var hablando = false
    private var marcosVozSeguidos = 0
    private var marcosSilencio = 0
    private var marcosVozEnTramo = 0
    private var ruido = 0.003f
    private var marcosCalibrados = 0

    /** Nivel de voz suavizado entre 0 y 1, para dibujar el medidor. */
    @Volatile var nivel = 0f
        private set

    val estaHablando: Boolean get() = hablando

    /** Para el diagnóstico: el nivel más alto oído, el ruido de fondo estimado y los tramos entregados. */
    var maxRms = 0f
        private set
    val ruidoFondo: Float get() = ruido
    var tramosEntregados = 0
        private set

    fun alimentar(muestras: ShortArray, n: Int = muestras.size) {
        for (i in 0 until n) {
            marcoActual[llenado++] = muestras[i] / 32768f
            if (llenado == MARCO) {
                procesarMarco(marcoActual.copyOf())
                llenado = 0
            }
        }
    }

    /** Cierra el tramo en curso (al dejar de dictar) para no perder lo último que se dijo. */
    fun vaciar() {
        if (hablando) cerrarTramo()
        previos.clear()
        llenado = 0
    }

    private fun procesarMarco(m: FloatArray) {
        var suma = 0f
        for (x in m) suma += x * x
        val rms = sqrt(suma / m.size)
        nivel = nivel * 0.7f + min(1f, rms * 14f) * 0.3f

        // Al empezar se mide el ruido de fondo (motor, ventilador) antes de buscar voz.
        if (marcosCalibrados < CALIBRACION) {
            // Se toma el mínimo: si ya estás hablando, los huecos entre sílabas dan el ruido real.
            ruido = if (marcosCalibrados == 0) rms else min(ruido, rms)
            marcosCalibrados++
            previos.addLast(m)
            if (previos.size > PRE_ROLL) previos.removeFirst()
            return
        }
        // Después, el ruido baja rápido y sube lento, así la voz no lo arrastra hacia arriba.
        val subida = if (hablando) 0.002f else 0.01f
        ruido = if (rms < ruido) ruido * 0.8f + rms * 0.2f else ruido + (rms - ruido) * subida
        ruido = ruido.coerceIn(0.0008f, 0.2f)
        if (rms > maxRms) maxRms = rms
        // Umbral bajo a propósito: en muchos teléfonos el micrófono de reconocimiento llega con poco volumen.
        val esVoz = rms > max(ruido * 2.2f + 0.002f, 0.0035f)

        if (!hablando) {
            previos.addLast(m)
            if (previos.size > PRE_ROLL) previos.removeFirst()
            marcosVozSeguidos = if (esVoz) marcosVozSeguidos + 1 else 0
            if (marcosVozSeguidos >= INICIO_VOZ) {
                hablando = true
                tramo.addAll(previos)
                previos.clear()
                marcosSilencio = 0
                marcosVozEnTramo = marcosVozSeguidos
            }
            return
        }

        tramo.add(m)
        if (esVoz) {
            marcosSilencio = 0
            marcosVozEnTramo++
        } else {
            marcosSilencio++
        }
        val duracionMs = tramo.size * MARCO_MS
        if (marcosSilencio * MARCO_MS >= pausaMs) {
            cerrarTramo()
        } else if (duracionMs >= maxSegundos * 1000) {
            // Tramo demasiado largo sin pausas: se corta y se sigue grabando sin perder audio.
            cerrarTramo()
            if (esVoz) {
                hablando = true
                marcosVozEnTramo = 1
            }
        }
    }

    private fun cerrarTramo() {
        val sobrante = max(0, marcosSilencio - COLA_SILENCIO)
        repeat(min(sobrante, tramo.size)) { tramo.removeAt(tramo.size - 1) }
        if (marcosVozEnTramo >= VOZ_MINIMA && tramo.isNotEmpty()) {
            val audio = FloatArray(tramo.size * MARCO)
            tramo.forEachIndexed { i, marco -> marco.copyInto(audio, i * MARCO) }
            tramosEntregados++
            alSegmento(audio)
        }
        tramo.clear()
        hablando = false
        marcosSilencio = 0
        marcosVozSeguidos = 0
        marcosVozEnTramo = 0
    }
}
