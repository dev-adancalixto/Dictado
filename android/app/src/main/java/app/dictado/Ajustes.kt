package app.dictado

import android.content.Context
import app.dictado.motor.OpcionesLimpieza

/** Preferencias de la app, compartidas entre el teclado y la pantalla de ensayo. */
class Ajustes(contexto: Context) {
    private val p = contexto.applicationContext.getSharedPreferences("ajustes", Context.MODE_PRIVATE)

    var modelo: String
        get() = p.getString("modelo", "small") ?: "small"
        set(v) = p.edit().putString("modelo", v).apply()

    var modeloIa: String
        get() = p.getString("modeloIa", "qwen15") ?: "qwen15"
        set(v) = p.edit().putString("modeloIa", v).apply()

    /** Último modo elegido en la pantalla de ensayo. */
    var modoEnsayo: String
        get() = p.getString("modoEnsayo", "limpio") ?: "limpio"
        set(v) = p.edit().putString("modoEnsayo", v).apply()

    /** Código de idioma de Whisper ("es", "en", "pt"…) o "auto". */
    var idioma: String
        get() = p.getString("idioma", "es") ?: "es"
        set(v) = p.edit().putString("idioma", v).apply()

    /** Silencio que marca el final de un tramo. */
    var pausaMs: Int
        get() = p.getInt("pausaMs", 900)
        set(v) = p.edit().putInt("pausaMs", v).apply()

    var quitarMuletillas: Boolean
        get() = p.getBoolean("muletillas", true)
        set(v) = p.edit().putBoolean("muletillas", v).apply()

    var puntuacionHablada: Boolean
        get() = p.getBoolean("puntuacionHablada", false)
        set(v) = p.edit().putBoolean("puntuacionHablada", v).apply()

    var escucharAlAbrir: Boolean
        get() = p.getBoolean("escucharAlAbrir", true)
        set(v) = p.edit().putBoolean("escucharAlAbrir", v).apply()

    var sonidos: Boolean
        get() = p.getBoolean("sonidos", true)
        set(v) = p.edit().putBoolean("sonidos", v).apply()

    var bluetooth: Boolean
        get() = p.getBoolean("bluetooth", true)
        set(v) = p.edit().putBoolean("bluetooth", v).apply()

    var ensayo: String
        get() = p.getString("ensayo", "") ?: ""
        set(v) = p.edit().putString("ensayo", v).apply()

    fun opcionesLimpieza() = OpcionesLimpieza(
        quitarMuletillas = quitarMuletillas,
        puntuacionHablada = puntuacionHablada,
        espanol = idioma == "es",
    )
}
