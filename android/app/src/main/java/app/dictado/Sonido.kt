package app.dictado

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator

/** Pitidos cortos para saber, sin mirar la pantalla, si el dictado empezó o se detuvo. */
object Sonido {
    private val tonos: ToneGenerator? by lazy {
        runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 45) }.getOrNull()
    }

    fun empezar(c: Context) {
        if (Ajustes(c).sonidos) tonos?.startTone(ToneGenerator.TONE_PROP_BEEP, 90)
    }

    fun detener(c: Context) {
        if (Ajustes(c).sonidos) tonos?.startTone(ToneGenerator.TONE_PROP_BEEP2, 140)
    }
}
