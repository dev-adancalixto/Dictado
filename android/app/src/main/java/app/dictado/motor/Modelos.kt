package app.dictado.motor

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import app.dictado.Ajustes
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

data class Modelo(
    val id: String,
    val nombre: String,
    val archivo: String,
    val megas: Int,
    val descripcion: String,
    val url: String = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/$archivo",
    val esIa: Boolean = false,
)

/** Modelos de Whisper disponibles: se descargan una vez y después todo funciona sin internet. */
object Modelos {
    const val IMPORTADO = "importado"

    val lista = listOf(
        Modelo("base", "Rápido", "ggml-base-q5_1.bin", 60,
            "Responde casi al instante. Puntuación correcta, comete más errores con palabras difíciles."),
        Modelo("small", "Equilibrado (recomendado)", "ggml-small-q5_1.bin", 190,
            "Buena precisión en español con una espera de 1 a 3 segundos por frase en teléfonos actuales."),
        Modelo("turbo", "Preciso", "ggml-large-v3-turbo-q5_0.bin", 550,
            "La mejor precisión. Lento: sólo para teléfonos de gama alta y textos donde cada palabra importa."),
    )

    /** Modelos de lenguaje para los modos con IA (Mensaje, Correo, Notas…). Licencia Apache 2.0. */
    const val IMPORTADO_IA = "importado-ia"
    val listaIa = listOf(
        Modelo("qwen15", "IA equilibrada (recomendada)", "qwen2.5-1.5b-instruct-q4_k_m.gguf", 1120,
            "Reescribe bien en español. Un correo de 100 palabras tarda unos 5 a 15 segundos. Necesita 4 GB de RAM o más.",
            url = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
            esIa = true),
        Modelo("qwen05", "IA rápida", "qwen2.5-0.5b-instruct-q4_k_m.gguf", 490,
            "Tres veces más rápida, pero sigue peor las instrucciones y a veces cambia el sentido. Para teléfonos con poca memoria.",
            url = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
            esIa = true),
    )

    fun carpeta(c: Context) = File(c.filesDir, "modelos").apply { mkdirs() }
    fun archivo(c: Context, m: Modelo) = File(carpeta(c), m.archivo)
    fun archivoImportado(c: Context) = File(carpeta(c), "importado.bin")
    fun archivoImportadoIa(c: Context) = File(carpeta(c), "importado-ia.gguf")
    fun hayImportadoIa(c: Context) = archivoImportadoIa(c).length() > 1_000_000
    fun todos() = lista + listaIa

    /** Modelo de IA elegido; si no está, cualquier otro instalado; null si no hay ninguno. */
    fun rutaIa(c: Context): File? {
        val elegido = Ajustes(c).modeloIa
        if (elegido == IMPORTADO_IA && hayImportadoIa(c)) return archivoImportadoIa(c)
        listaIa.firstOrNull { it.id == elegido && instalado(c, it) }?.let { return archivo(c, it) }
        listaIa.firstOrNull { instalado(c, it) }?.let { return archivo(c, it) }
        return if (hayImportadoIa(c)) archivoImportadoIa(c) else null
    }
    fun instalado(c: Context, m: Modelo) = archivo(c, m).length() > 1_000_000
    fun hayImportado(c: Context) = archivoImportado(c).length() > 1_000_000

    /** Archivo del modelo elegido; si no está, cualquier otro instalado; null si no hay ninguno. */
    fun rutaActiva(c: Context): File? {
        val elegido = Ajustes(c).modelo
        if (elegido == IMPORTADO && hayImportado(c)) return archivoImportado(c)
        lista.firstOrNull { it.id == elegido && instalado(c, it) }?.let { return archivo(c, it) }
        lista.firstOrNull { instalado(c, it) }?.let { return archivo(c, it) }
        return if (hayImportado(c)) archivoImportado(c) else null
    }

    // ---------- Descargas (sobreviven aunque se cierre la pantalla de ajustes) ----------

    interface Oyente {
        fun alProgresar(id: String, fraccion: Float)
        fun alTerminar(id: String, error: String?)
    }

    private val principal = Handler(Looper.getMainLooper())
    private val progreso = ConcurrentHashMap<String, Float>()
    private val cancelados = ConcurrentHashMap.newKeySet<String>()
    var oyente: Oyente? = null

    fun descargando(id: String): Float? = progreso[id]

    fun cancelar(id: String) {
        cancelados += id
    }

    fun descargar(c: Context, m: Modelo) {
        if (progreso.containsKey(m.id)) return
        val app = c.applicationContext
        progreso[m.id] = 0f
        cancelados -= m.id
        thread(name = "descarga-${m.id}") {
            val error = try {
                bajar(m, archivo(app, m))
                null
            } catch (e: Exception) {
                if (m.id in cancelados) "Descarga cancelada." else "No se pudo descargar: ${e.message ?: "error de red"}"
            }
            progreso.remove(m.id)
            principal.post { oyente?.alTerminar(m.id, error) }
        }
    }

    private fun bajar(m: Modelo, destino: File) {
        val parcial = File(destino.path + ".parcial")
        var url = URL(m.url)
        var conexion: HttpURLConnection
        var saltos = 0
        while (true) {
            conexion = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 20_000
                readTimeout = 30_000
            }
            val codigo = conexion.responseCode
            if (codigo in 300..399 && saltos++ < 5) {
                url = URL(url, conexion.getHeaderField("Location"))
                conexion.disconnect()
                continue
            }
            if (codigo != 200) throw IOException("el servidor respondió $codigo")
            break
        }
        val total = conexion.contentLengthLong.takeIf { it > 0 } ?: (m.megas * 1_000_000L)
        var leidos = 0L
        var ultimoAviso = 0L
        conexion.inputStream.use { entrada ->
            parcial.outputStream().use { salida ->
                val bufer = ByteArray(256 * 1024)
                while (true) {
                    if (m.id in cancelados) throw IOException("cancelada")
                    val n = entrada.read(bufer)
                    if (n < 0) break
                    salida.write(bufer, 0, n)
                    leidos += n
                    if (leidos - ultimoAviso > 1_000_000) {
                        ultimoAviso = leidos
                        val f = (leidos.toFloat() / total).coerceAtMost(1f)
                        progreso[m.id] = f
                        principal.post { oyente?.alProgresar(m.id, f) }
                    }
                }
            }
        }
        conexion.disconnect()
        if (leidos < 1_000_000) throw IOException("archivo incompleto")
        if (!parcial.renameTo(destino)) throw IOException("no se pudo guardar")
    }

    /** Copia un modelo de IA .gguf elegido por la persona. */
    fun importarIa(c: Context, uri: Uri) {
        val destino = archivoImportadoIa(c)
        val temporal = File(destino.path + ".parcial")
        c.contentResolver.openInputStream(uri)?.use { entrada ->
            temporal.outputStream().use { entrada.copyTo(it, 256 * 1024) }
        } ?: throw IOException("no se pudo abrir el archivo")
        val cabecera = temporal.inputStream().use { val b = ByteArray(4); it.read(b); String(b, Charsets.US_ASCII) }
        if (cabecera != "GGUF") {
            temporal.delete()
            throw IOException("no es un modelo GGUF de llama.cpp")
        }
        if (!temporal.renameTo(destino)) throw IOException("no se pudo guardar")
    }

    /** Copia un modelo .bin elegido por la persona (por ejemplo, pasado por USB). */
    fun importar(c: Context, uri: Uri) {
        val destino = archivoImportado(c)
        val temporal = File(destino.path + ".parcial")
        c.contentResolver.openInputStream(uri)?.use { entrada ->
            temporal.outputStream().use { entrada.copyTo(it, 256 * 1024) }
        } ?: throw IOException("no se pudo abrir el archivo")
        val cabecera = temporal.inputStream().use { val b = ByteArray(4); it.read(b); b }
        // Los modelos ggml empiezan con el número mágico "lmgg" (0x67676d6c en little-endian).
        if (!(cabecera[0] == 0x6c.toByte() && cabecera[1] == 0x6d.toByte() && cabecera[2] == 0x67.toByte() && cabecera[3] == 0x67.toByte())) {
            temporal.delete()
            throw IOException("no es un modelo de whisper.cpp (archivo ggml .bin)")
        }
        if (!temporal.renameTo(destino)) throw IOException("no se pudo guardar")
    }

    fun borrar(c: Context, id: String) {
        when (id) {
            IMPORTADO -> archivoImportado(c).delete()
            IMPORTADO_IA -> archivoImportadoIa(c).delete()
            else -> todos().firstOrNull { it.id == id }?.let { archivo(c, it).delete() }
        }
    }
}
