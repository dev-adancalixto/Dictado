package app.dictado

import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Registro de diagnóstico: las últimas líneas de lo que hizo el motor (micrófono, niveles, Whisper, IA).
 * Se ve y se copia desde Ajustes → Diagnóstico, para poder averiguar qué falla en un teléfono concreto.
 * No guarda audio; sólo guarda el texto dictado de las pruebas.
 */
object Registro {
    private const val MAX = 300
    private val lineas = ArrayDeque<String>()
    private val hora = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    fun i(etiqueta: String, mensaje: String) {
        Log.i(etiqueta, mensaje)
        anotar("$etiqueta: $mensaje")
    }

    fun e(etiqueta: String, mensaje: String, t: Throwable? = null) {
        Log.e(etiqueta, mensaje, t)
        anotar("⚠ $etiqueta: $mensaje" + (t?.let { " (${it.javaClass.simpleName}: ${it.message})" } ?: ""))
    }

    @Synchronized private fun anotar(linea: String) {
        lineas.addLast("${hora.format(Date())} $linea")
        while (lineas.size > MAX) lineas.removeFirst()
    }

    @Synchronized fun texto(): String = lineas.joinToString("\n")

    @Synchronized fun vaciar() = lineas.clear()
}
