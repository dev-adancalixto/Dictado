package app.dictado.motor

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import app.dictado.Registro
import kotlin.concurrent.thread

/**
 * Lee el micrófono a 16 kHz, mono, en un hilo propio y entrega el audio crudo.
 * Si hay audífonos Bluetooth conectados (y está activado en ajustes), usa su micrófono.
 */
class Grabador(
    contexto: Context,
    private val usarBluetooth: Boolean,
    private val alAudio: (ShortArray, Int) -> Unit,
    private val alTerminar: () -> Unit,
    private val alError: (String) -> Unit,
) {
    private val audio = contexto.applicationContext.getSystemService(AudioManager::class.java)
    @Volatile private var activo = false
    private var hilo: Thread? = null
    private var bluetoothActivo = false

    @SuppressLint("MissingPermission") // el permiso se comprueba antes en MotorDictado
    fun iniciar() {
        val frecuencia = Segmentador.FRECUENCIA
        val minimo = AudioRecord.getMinBufferSize(frecuencia, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val tamano = maxOf(minimo, frecuencia / 2 * 2) // medio segundo de margen
        val microBluetooth = if (usarBluetooth) activarBluetooth() else null
        val fuente = if (microBluetooth != null) {
            MediaRecorder.AudioSource.VOICE_COMMUNICATION
        } else {
            MediaRecorder.AudioSource.VOICE_RECOGNITION
        }

        val grabadora = try {
            AudioRecord(fuente, frecuencia, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, tamano)
        } catch (e: Exception) {
            desactivarBluetooth()
            alError("No se pudo abrir el micrófono.")
            return
        }
        if (grabadora.state != AudioRecord.STATE_INITIALIZED) {
            grabadora.release()
            desactivarBluetooth()
            alError("El micrófono está ocupado por otra app.")
            return
        }
        microBluetooth?.let { grabadora.setPreferredDevice(it) }
        Registro.i(
            "Grabador",
            "Micrófono abierto: fuente=${if (microBluetooth != null) "Bluetooth (${microBluetooth.productName})" else "teléfono"}, " +
                "búfer=$tamano, estado=${grabadora.state}",
        )

        activo = true
        hilo = thread(name = "grabador", priority = Thread.MAX_PRIORITY) {
            val bufer = ShortArray(1024)
            var leidas = 0L
            try {
                grabadora.startRecording()
                Registro.i("Grabador", "Grabando (recordingState=${grabadora.recordingState})")
                while (activo) {
                    val n = grabadora.read(bufer, 0, bufer.size)
                    if (n > 0) {
                        if (leidas == 0L) Registro.i("Grabador", "Primeras muestras recibidas: $n")
                        leidas += n
                        alAudio(bufer, n)
                    } else if (n < 0) {
                        alError("Se perdió el acceso al micrófono.")
                        break
                    }
                }
            } catch (e: Exception) {
                Registro.e("Grabador", "Error grabando", e)
                alError("Error del micrófono: ${e.message}")
            } finally {
                Registro.i("Grabador", "Grabación terminada: ${leidas / 16000.0} s de audio")
                runCatching { grabadora.stop() }
                grabadora.release()
                desactivarBluetooth()
                alTerminar()
            }
        }
    }

    /** Detiene la grabación. El último tramo se entrega desde el hilo del grabador al terminar. */
    fun detener() {
        activo = false
    }

    private fun activarBluetooth(): AudioDeviceInfo? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        return try {
            val tipos = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET)
            val salida = audio.availableCommunicationDevices.firstOrNull { it.type in tipos } ?: return null
            if (!audio.setCommunicationDevice(salida)) return null
            bluetoothActivo = true
            audio.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.type in tipos }
        } catch (e: Exception) {
            Registro.e("Grabador", "No se pudo usar el micrófono Bluetooth", e)
            null
        }
    }

    private fun desactivarBluetooth() {
        if (bluetoothActivo && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { audio.clearCommunicationDevice() }
            bluetoothActivo = false
        }
    }
}
