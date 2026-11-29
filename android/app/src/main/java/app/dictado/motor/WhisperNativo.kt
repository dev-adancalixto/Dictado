package app.dictado.motor

/** Funciones nativas de whisper.cpp (ver src/main/cpp/dictado_jni.cpp). */
object WhisperNativo {
    private val biblioteca: Result<Unit> by lazy { runCatching { System.loadLibrary("dictado") } }

    /** Carga la biblioteca nativa; devuelve false si el teléfono no puede usarla. */
    fun disponible(): Boolean = biblioteca.isSuccess

    external fun cargar(ruta: String): Long
    external fun liberar(ptr: Long)
    external fun transcribir(
        ptr: Long,
        audio: FloatArray,
        idioma: String,
        indicacion: String,
        hilos: Int,
        traducir: Boolean,
    ): String
    external fun infoSistema(): String
}
