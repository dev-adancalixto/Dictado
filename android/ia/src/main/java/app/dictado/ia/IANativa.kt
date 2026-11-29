package app.dictado.ia

/** Funciones nativas de llama.cpp (ver src/main/cpp/ia_jni.cpp). */
object IANativa {
    private val biblioteca: Result<Unit> by lazy { runCatching { System.loadLibrary("dictado_ia") } }

    fun disponible(): Boolean = biblioteca.isSuccess

    external fun cargar(ruta: String, hilos: Int, nCtx: Int): Long
    external fun liberar(ptr: Long)
    external fun cancelar(ptr: Long)
    external fun generar(ptr: Long, sistema: String, usuario: String, maxFichas: Int): String
}
