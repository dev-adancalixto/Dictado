package app.dictado.motor

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.dictado.Registro
import app.dictado.datos.Modo
import app.dictado.ia.IANativa
import java.util.concurrent.Executors

/**
 * IA local para los modos (Mensaje, Correo, Notas, Formal, los propios) y para editar texto por voz.
 * El modelo se carga al usarlo por primera vez y se libera tras unos minutos sin uso, para no ocupar memoria.
 */
object MotorIA {

    private val principal = Handler(Looper.getMainLooper())
    private val hilo = Executors.newSingleThreadExecutor { r -> Thread(r, "ia").apply { priority = Thread.MAX_PRIORITY } }

    // Sólo se tocan desde el hilo "ia", salvo `actual` (lectura para cancelar).
    @Volatile private var actual = 0L
    private var rutaCargada: String? = null
    private const val LIBERAR_TRAS_MS = 3 * 60 * 1000L
    private val liberar = Runnable { hilo.execute { descargar() } }

    /** Mensaje con lo que falta para usar la IA, o null si está lista. */
    fun problema(c: Context): String? = when {
        !Cpu.compatible -> "El procesador de este teléfono no es compatible con la IA local."
        !IANativa.disponible() -> "No se pudo cargar el motor de IA en este teléfono."
        Modelos.rutaIa(c) == null -> "Para este modo falta descargar el modelo de IA en Ajustes (sólo una vez)."
        else -> null
    }

    /**
     * Transforma un dictado con el modo indicado. Llama a [listo] en el hilo principal con el texto final;
     * si la IA falla o devuelve algo inválido, entrega [respaldo] (el dictado limpio) y un aviso.
     */
    fun aplicarModo(c: Context, modo: Modo, dictado: String, contexto: String, listo: (texto: String, aviso: String?) -> Unit) {
        generar(
            c,
            Redaccion.SISTEMA_MODO,
            Redaccion.usuarioModo(modo.instrucciones, dictado, contexto),
            Redaccion.maxFichas(dictado),
        ) { salida, error ->
            val limpio = salida?.let { Redaccion.limpiarSalida(it) }
            when {
                error != null -> listo(dictado, error)
                limpio == null || !Redaccion.esValida(dictado, limpio) ->
                    listo(dictado, "La IA no dio un resultado válido; se escribió el dictado limpio.")
                else -> listo(limpio, null)
            }
        }
    }

    /** Aplica una instrucción hablada ("hazlo más corto") al texto seleccionado. */
    fun editar(c: Context, instruccion: String, seleccion: String, listo: (texto: String?, aviso: String?) -> Unit) {
        generar(
            c,
            Redaccion.SISTEMA_EDICION,
            Redaccion.usuarioEdicion(instruccion, seleccion),
            Redaccion.maxFichas(seleccion),
        ) { salida, error ->
            val limpio = salida?.let { Redaccion.limpiarSalida(it) }
            when {
                error != null -> listo(null, error)
                limpio == null || !Redaccion.esValida(seleccion, limpio) -> listo(null, "La IA no dio un resultado válido.")
                else -> listo(limpio, null)
            }
        }
    }

    fun cancelar() {
        val ptr = actual
        if (ptr != 0L) IANativa.cancelar(ptr)
    }

    /** Libera la memoria del modelo (por ejemplo, cuando el sistema avisa de que falta memoria). */
    fun liberarYa() {
        principal.removeCallbacks(liberar)
        hilo.execute { descargar() }
    }

    private fun generar(
        c: Context,
        sistema: String,
        usuario: String,
        maxFichas: Int,
        listo: (salida: String?, error: String?) -> Unit,
    ) {
        problema(c)?.let { error ->
            principal.post { listo(null, error) }
            return
        }
        val ruta = Modelos.rutaIa(c)!!.path
        principal.removeCallbacks(liberar)
        hilo.execute {
            val resultado = try {
                if (!cargar(ruta)) {
                    null to "No se pudo cargar el modelo de IA. Bórralo y vuelve a descargarlo en Ajustes."
                } else {
                    val inicio = SystemClock.uptimeMillis()
                    val salida = IANativa.generar(actual, sistema, usuario, maxFichas)
                    Registro.i("MotorIA", "Generado en ${SystemClock.uptimeMillis() - inicio} ms (${salida.length} caracteres)")
                    if (salida.isEmpty()) null to "La IA no terminó (cancelada o texto demasiado largo)." else salida to null
                }
            } catch (e: Throwable) {
                Registro.e("MotorIA", "Error de IA", e)
                null to "Error de la IA: ${e.message}"
            }
            principal.post {
                listo(resultado.first, resultado.second)
                principal.postDelayed(liberar, LIBERAR_TRAS_MS)
            }
        }
    }

    private fun cargar(ruta: String): Boolean {
        if (actual != 0L && rutaCargada == ruta) return true
        descargar()
        val inicio = SystemClock.uptimeMillis()
        actual = IANativa.cargar(ruta, Cpu.hilos, 4096)
        if (actual == 0L) return false
        rutaCargada = ruta
        Registro.i("MotorIA", "Modelo de IA cargado en ${SystemClock.uptimeMillis() - inicio} ms")
        return true
    }

    private fun descargar() {
        val ptr = actual
        if (ptr != 0L) {
            // Primero se publica 0 para que cancelar() nunca use un puntero ya liberado.
            actual = 0L
            rutaCargada = null
            IANativa.liberar(ptr)
        }
    }
}
