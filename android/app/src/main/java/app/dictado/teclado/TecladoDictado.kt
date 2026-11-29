package app.dictado.teclado

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import app.dictado.Ajustes
import app.dictado.R
import app.dictado.Sonido
import app.dictado.motor.Limpiador
import app.dictado.motor.MotorDictado
import app.dictado.ui.MainActivity

/**
 * Teclado de dictado: se elige como cualquier otro teclado y escribe lo que dictas en la app que estés usando.
 */
class TecladoDictado : InputMethodService(), MotorDictado.Oyente {

    private var vista: View? = null
    private lateinit var estado: TextView
    private lateinit var ultimo: TextView
    private lateinit var mic: ImageButton
    private lateinit var halo: View

    /** Identifica el campo de texto actual, para no escribir en otro si cambias de app. */
    private var campoActual: String? = null
    private var campoDeDictado: String? = null
    private val insertados = ArrayDeque<String>()
    private var problemaActual: String? = null

    override fun onCreateInputView(): View {
        val v = layoutInflater.inflate(R.layout.teclado, null)
        estado = v.findViewById(R.id.estado)
        ultimo = v.findViewById(R.id.ultimo)
        mic = v.findViewById(R.id.mic)
        halo = v.findViewById(R.id.halo)

        mic.setOnClickListener { tocar(it); alternar() }
        mic.setOnLongClickListener { abrirApp(); true }
        v.findViewById<View>(R.id.cambiar).apply {
            setOnClickListener { tocar(it); cambiarTeclado() }
            setOnLongClickListener { selectorDeTeclados(); true }
        }
        v.findViewById<View>(R.id.deshacer).setOnClickListener { tocar(it); deshacer() }
        v.findViewById<View>(R.id.espacio).setOnClickListener { tocar(it); currentInputConnection?.commitText(" ", 1) }
        v.findViewById<View>(R.id.borrar).apply {
            setOnClickListener { tocar(it); borrarCaracter() }
            setOnLongClickListener { tocar(it); borrarPalabra(); true }
        }
        v.findViewById<View>(R.id.intro).setOnClickListener { tocar(it); intro() }
        vista = v
        return v
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        val campo = "${info.packageName}:${info.fieldId}"
        if (campo != campoActual) insertados.clear()
        campoActual = campo
        // Si ya estabas dictando y pasas a otro campo de la misma app, se sigue escribiendo en el nuevo.
        if (MotorDictado.escuchando && MotorDictado.esOyente(this)) campoDeDictado = campo

        problemaActual = MotorDictado.problema(this)
        if (problemaActual != null) {
            mostrarProblema(problemaActual!!)
            return
        }
        alCambiarEstado(if (MotorDictado.esOyente(this)) MotorDictado.estado else MotorDictado.Estado.DETENIDO)
        MotorDictado.precargar(this)
        if (Ajustes(this).escucharAlAbrir && !MotorDictado.escuchando) empezar()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        if (MotorDictado.esOyente(this) && MotorDictado.escuchando) {
            MotorDictado.detener()
            Sonido.detener(this)
        }
        super.onFinishInputView(finishingInput)
    }

    override fun onDestroy() {
        if (MotorDictado.esOyente(this)) MotorDictado.detener()
        super.onDestroy()
    }

    // ---------- Dictado ----------

    private fun alternar() {
        if (problemaActual != null) {
            abrirApp()
            return
        }
        if (MotorDictado.escuchando && MotorDictado.esOyente(this)) {
            MotorDictado.detener()
            Sonido.detener(this)
        } else {
            empezar()
        }
    }

    private fun empezar() {
        campoDeDictado = campoActual
        val antes = currentInputConnection?.getTextBeforeCursor(400, 0)?.toString() ?: ""
        Sonido.empezar(this)
        MotorDictado.iniciar(this, this, antes)
    }

    override fun alTexto(texto: String) {
        val ic = currentInputConnection
        if (ic == null || campoDeDictado == null || campoDeDictado != campoActual) {
            // Cambiaste de app antes de que terminara la transcripción: no se escribe en otro sitio.
            val portapapeles = getSystemService(ClipboardManager::class.java)
            portapapeles.setPrimaryClip(ClipData.newPlainText("Dictado", texto))
            Toast.makeText(this, "Dictado copiado al portapapeles", Toast.LENGTH_SHORT).show()
            return
        }
        val antes = ic.getTextBeforeCursor(200, 0)?.toString() ?: ""
        val insertar = Limpiador.unir(antes, texto)
        if (insertar.isEmpty()) return
        ic.commitText(insertar, 1)
        insertados.addLast(insertar)
        if (insertados.size > 30) insertados.removeFirst()
        if (vista != null) ultimo.text = texto.trim()
    }

    override fun alCambiarEstado(estado: MotorDictado.Estado) {
        if (vista == null || problemaActual != null) return
        val escuchando = MotorDictado.esOyente(this) && MotorDictado.escuchando
        this.estado.text = when (estado) {
            MotorDictado.Estado.PREPARANDO -> "Cargando el modelo de voz…"
            MotorDictado.Estado.ESCUCHANDO -> "Escuchando… haz una pausa y el texto aparece"
            MotorDictado.Estado.TRANSCRIBIENDO -> if (escuchando) "Escribiendo… (puedes seguir hablando)" else "Escribiendo…"
            MotorDictado.Estado.DETENIDO -> "Toca el micrófono para dictar · mantén pulsado para abrir la app"
        }
        mic.setImageResource(if (escuchando) R.drawable.ic_stop else R.drawable.ic_mic)
        mic.contentDescription = if (escuchando) getString(R.string.detener) else getString(R.string.dictar)
        if (!escuchando) alNivel(0f)
    }

    override fun alNivel(nivel: Float) {
        if (vista == null) return
        val escala = 1f + nivel.coerceIn(0f, 1f) * 0.45f
        halo.scaleX = escala
        halo.scaleY = escala
    }

    override fun alError(mensaje: String) {
        if (vista == null) return
        estado.text = mensaje
        Sonido.detener(this)
    }

    private fun mostrarProblema(mensaje: String) {
        if (vista == null) return
        estado.text = "$mensaje\nToca el micrófono para abrir Dictado."
        mic.setImageResource(R.drawable.ic_mic)
    }

    // ---------- Teclas ----------

    private fun deshacer() {
        val ic = currentInputConnection ?: return
        val anterior = insertados.removeLastOrNull() ?: return
        val antes = ic.getTextBeforeCursor(anterior.length, 0)?.toString()
        if (antes == anterior) {
            ic.deleteSurroundingText(anterior.length, 0)
            ultimo.text = ""
        } else {
            Toast.makeText(this, "El texto cambió; no se puede deshacer", Toast.LENGTH_SHORT).show()
        }
    }

    private fun borrarCaracter() {
        val ic = currentInputConnection ?: return
        val seleccion = ic.getSelectedText(0)
        if (!seleccion.isNullOrEmpty()) ic.commitText("", 1)
        else sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        insertados.clear()
    }

    private fun borrarPalabra() {
        val ic = currentInputConnection ?: return
        val antes = ic.getTextBeforeCursor(60, 0)?.toString() ?: return
        if (antes.isEmpty()) return
        var i = antes.length
        while (i > 0 && antes[i - 1].isWhitespace()) i--
        while (i > 0 && !antes[i - 1].isWhitespace()) i--
        ic.deleteSurroundingText(antes.length - i, 0)
        insertados.clear()
    }

    private fun intro() {
        val ic = currentInputConnection ?: return
        val info = currentInputEditorInfo
        val accion = info.imeOptions and EditorInfo.IME_MASK_ACTION
        val sinAccion = info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0
        if (!sinAccion && accion != EditorInfo.IME_ACTION_NONE && accion != EditorInfo.IME_ACTION_UNSPECIFIED) {
            ic.performEditorAction(accion)
        } else {
            ic.commitText("\n", 1)
        }
    }

    private fun cambiarTeclado() {
        val volvio = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) switchToPreviousInputMethod() else false
        if (!volvio) selectorDeTeclados()
    }

    private fun selectorDeTeclados() {
        getSystemService(InputMethodManager::class.java).showInputMethodPicker()
    }

    private fun abrirApp() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun tocar(v: View) {
        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }
}
