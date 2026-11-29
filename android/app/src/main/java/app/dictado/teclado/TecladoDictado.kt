package app.dictado.teclado

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import app.dictado.Ajustes
import app.dictado.R
import app.dictado.Sonido
import app.dictado.datos.Historial
import app.dictado.datos.Modo
import app.dictado.datos.ModosPredeterminados
import app.dictado.datos.RepoModos
import app.dictado.motor.Limpiador
import app.dictado.motor.MotorDictado
import app.dictado.motor.MotorIA
import app.dictado.ui.MainActivity

/**
 * Teclado de dictado: se elige como cualquier otro teclado y escribe lo que dictas en la app que estés usando.
 * - Modos: Limpio escribe frase a frase; Mensaje, Correo, Notas… transforman todo con IA local al detener.
 * - ↻ rehace el último dictado con otro modo, sin volver a grabar.
 * - ✎ edita con la voz el texto seleccionado ("hazlo más corto").
 * - Toca el micrófono para empezar y detener, o mantenlo pulsado mientras hablas.
 */
class TecladoDictado : InputMethodService(), MotorDictado.Oyente {

    private var vista: View? = null
    private lateinit var estado: TextView
    private lateinit var ultimo: TextView
    private lateinit var mic: ImageButton
    private lateinit var halo: View
    private lateinit var filaModos: LinearLayout

    private lateinit var repo: RepoModos
    private var modos: List<Modo> = emptyList()
    private var modo: Modo = ModosPredeterminados.lista.first()

    /** Identifica el campo de texto actual, para no escribir en otro si cambias de app. */
    private var campoActual: String? = null
    private var campoDeDictado: String? = null
    private var problemaActual: String? = null

    /** Lo escrito en cada dictado, para deshacer y para rehacer con otro modo. */
    private val insertados = ArrayDeque<String>()
    private var insertadoEnSesion = StringBuilder()
    private var ultimoCrudo: String? = null
    private var ultimoInsertado: String? = null

    private enum class Accion { NINGUNA, RESTILO, EDITAR }
    private var accion = Accion.NINGUNA
    private var seleccionAEditar: String? = null

    private val manejador = Handler(Looper.getMainLooper())
    private var mantenido = false

    override fun onCreate() {
        super.onCreate()
        repo = RepoModos(this)
    }

    override fun onCreateInputView(): View {
        val v = layoutInflater.inflate(R.layout.teclado, null)
        estado = v.findViewById(R.id.estado)
        ultimo = v.findViewById(R.id.ultimo)
        mic = v.findViewById(R.id.mic)
        halo = v.findViewById(R.id.halo)
        filaModos = v.findViewById(R.id.modos)

        configurarMicrofono()
        v.findViewById<View>(R.id.ajustes).setOnClickListener { tocar(it); abrirApp() }
        v.findViewById<View>(R.id.restilo).setOnClickListener { tocar(it); pedirRestilo() }
        v.findViewById<View>(R.id.editar).setOnClickListener { tocar(it); editarSeleccion() }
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
        if (campo != campoActual) {
            insertados.clear()
            ultimoInsertado = null
        }
        campoActual = campo
        // Si ya estabas dictando y pasas a otro campo de la misma app, se sigue escribiendo en el nuevo.
        if (MotorDictado.escuchando && MotorDictado.esOyente(this)) campoDeDictado = campo

        modos = repo.listar()
        modo = repo.paraApp(info.packageName) ?: modos.firstOrNull { it.clave == modo.clave } ?: repo.predeterminado()
        accion = Accion.NINGUNA
        pintarModos()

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

    override fun onTrimMemory(nivel: Int) {
        super.onTrimMemory(nivel)
        if (nivel >= TRIM_MEMORY_RUNNING_LOW) MotorIA.liberarYa()
    }

    override fun onDestroy() {
        if (MotorDictado.esOyente(this)) MotorDictado.detener()
        super.onDestroy()
    }

    // ---------- Modos ----------

    private fun pintarModos() {
        if (vista == null) return
        filaModos.removeAllViews()
        val dp = resources.displayMetrics.density
        for (m in modos) {
            val chip = TextView(this).apply {
                text = m.nombre
                textSize = 14f
                gravity = Gravity.CENTER
                setPadding((14 * dp).toInt(), 0, (14 * dp).toInt(), 0)
                setBackgroundResource(R.drawable.chip)
                setTextColor(ContextCompat.getColorStateList(this@TecladoDictado, R.color.chip_texto))
                isSelected = m.clave == modo.clave
                setOnClickListener { tocar(it); elegirModo(m) }
            }
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, (32 * dp).toInt())
            lp.marginEnd = (6 * dp).toInt()
            filaModos.addView(chip, lp)
        }
    }

    private fun elegirModo(m: Modo) {
        if (accion == Accion.RESTILO) {
            accion = Accion.NINGUNA
            restilo(m)
            return
        }
        if (MotorDictado.escuchando && MotorDictado.esOyente(this)) {
            Toast.makeText(this, "Detén el dictado para cambiar de modo", Toast.LENGTH_SHORT).show()
            return
        }
        modo = m
        repo.recordarParaApp(currentInputEditorInfo?.packageName, m.clave)
        pintarModos()
        val aviso = if (m.usaIa) MotorIA.problema(this) else null
        estado.text = aviso ?: descripcionModo(m)
    }

    private fun descripcionModo(m: Modo): String = when {
        m.traduce -> "Inglés: habla en cualquier idioma y se escribe traducido al inglés."
        !m.usaIa -> "Limpio: se escribe frase a frase mientras hablas."
        else -> "${m.nombre}: dicta todo y, al detener, la IA lo redacta."
    }

    // ---------- Micrófono: tocar para alternar, mantener pulsado para hablar ----------

    @SuppressLint("ClickableViewAccessibility")
    private fun configurarMicrofono() {
        val espera = ViewConfiguration.getLongPressTimeout().toLong()
        val alMantener = Runnable {
            if (!(MotorDictado.escuchando && MotorDictado.esOyente(this))) {
                mantenido = true
                mic.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                empezar()
            }
        }
        mic.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    manejador.postDelayed(alMantener, espera)
                }
                MotionEvent.ACTION_UP -> {
                    v.isPressed = false
                    manejador.removeCallbacks(alMantener)
                    if (mantenido) {
                        mantenido = false
                        detener()
                    } else {
                        tocar(v)
                        alternar()
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    manejador.removeCallbacks(alMantener)
                    if (mantenido) {
                        mantenido = false
                        detener()
                    }
                }
            }
            true
        }
    }

    private fun alternar() {
        if (problemaActual != null) {
            abrirApp()
            return
        }
        when {
            MotorDictado.estado == MotorDictado.Estado.REDACTANDO && MotorDictado.esOyente(this) ->
                MotorDictado.cancelarRedaccion()
            MotorDictado.escuchando && MotorDictado.esOyente(this) -> detener()
            else -> empezar()
        }
    }

    private fun empezar(soloCaptura: Boolean = false) {
        campoDeDictado = campoActual
        insertadoEnSesion = StringBuilder()
        val antes = currentInputConnection?.getTextBeforeCursor(400, 0)?.toString() ?: ""
        Sonido.empezar(this)
        val peticion = MotorDictado.Peticion(
            modo = if (soloCaptura) repo.predeterminado() else modo,
            textoPrevio = antes,
            appOrigen = currentInputEditorInfo?.packageName,
            soloCaptura = soloCaptura,
        )
        MotorDictado.iniciar(this, this, peticion)
        ultimo.text = ""
    }

    private fun detener() {
        MotorDictado.detener()
        Sonido.detener(this)
    }

    // ---------- Resultados del motor ----------

    override fun alTexto(texto: String) {
        insertar(texto)?.let { insertadoEnSesion.append(it) }
        if (vista != null) ultimo.text = texto.trim()
    }

    override fun alParcial(texto: String) {
        if (vista != null) ultimo.text = "«${texto.trim()}»"
    }

    override fun alTerminar(resultado: MotorDictado.Resultado) {
        if (accion == Accion.EDITAR) {
            aplicarEdicion(resultado.crudo)
            return
        }
        if (resultado.crudo.isBlank()) return
        ultimoCrudo = resultado.crudo
        if (resultado.modo.usaIa) {
            val escrito = insertar(resultado.final)
            ultimoInsertado = escrito
            if (vista != null) ultimo.text = resultado.final.trim()
        } else {
            ultimoInsertado = insertadoEnSesion.toString().ifEmpty { null }
        }
        resultado.aviso?.let { if (vista != null) estado.text = it }
    }

    /** Escribe en el campo con el espaciado correcto; devuelve exactamente lo escrito o null si no se pudo. */
    private fun insertar(texto: String): String? {
        val ic = currentInputConnection
        if (ic == null || campoDeDictado == null || campoDeDictado != campoActual) {
            // Cambiaste de app antes de que terminara: no se escribe en otro sitio.
            copiarAlPortapapeles(texto, "Dictado copiado al portapapeles")
            return null
        }
        val antes = ic.getTextBeforeCursor(200, 0)?.toString() ?: ""
        val escrito = Limpiador.unir(antes, texto)
        if (escrito.isEmpty()) return null
        ic.commitText(escrito, 1)
        insertados.addLast(escrito)
        if (insertados.size > 50) insertados.removeFirst()
        return escrito
    }

    override fun alCambiarEstado(estado: MotorDictado.Estado) {
        if (vista == null || problemaActual != null) return
        val activo = MotorDictado.esOyente(this) && MotorDictado.escuchando
        this.estado.text = when (estado) {
            MotorDictado.Estado.PREPARANDO -> "Cargando el modelo de voz…"
            MotorDictado.Estado.ESCUCHANDO -> when {
                accion == Accion.EDITAR -> "Di qué cambiar en la selección (p. ej., «hazlo más formal»)…"
                modo.usaIa -> "Escuchando (${modo.nombre})… toca para terminar y redactar"
                else -> "Escuchando… el texto aparece en cada pausa"
            }
            MotorDictado.Estado.TRANSCRIBIENDO -> if (activo) "Escribiendo… puedes seguir hablando" else "Escribiendo…"
            MotorDictado.Estado.REDACTANDO -> "Redactando con IA… toca el micrófono para cancelar"
            MotorDictado.Estado.DETENIDO ->
                if (accion == Accion.NINGUNA) "Toca para dictar · mantén pulsado para hablar" else this.estado.text
        }
        val icono = when {
            estado == MotorDictado.Estado.REDACTANDO -> R.drawable.ic_stop
            activo -> R.drawable.ic_stop
            else -> R.drawable.ic_mic
        }
        mic.setImageResource(icono)
        mic.contentDescription = if (activo) getString(R.string.detener) else getString(R.string.dictar)
        if (!activo) alNivel(0f)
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
        accion = Accion.NINGUNA
        Sonido.detener(this)
    }

    private fun mostrarProblema(mensaje: String) {
        if (vista == null) return
        estado.text = "$mensaje\nToca el micrófono para abrir Dictado."
        mic.setImageResource(R.drawable.ic_mic)
    }

    // ---------- Rehacer con otro modo ----------

    private fun pedirRestilo() {
        if (MotorDictado.escuchando || MotorDictado.estado == MotorDictado.Estado.REDACTANDO) return
        if (ultimoCrudo == null) {
            ultimoCrudo = Historial(this).ultimo()?.crudo
        }
        if (ultimoCrudo == null) {
            estado.text = "Todavía no hay un dictado para rehacer."
            return
        }
        accion = Accion.RESTILO
        estado.text = "Elige el modo con el que rehacer el último dictado."
    }

    private fun restilo(m: Modo) {
        val crudo = ultimoCrudo ?: return
        if (m.traduce) {
            estado.text = "Para traducir hay que volver a dictar (se traduce desde la voz)."
            return
        }
        if (!m.usaIa) {
            reemplazarUltimo(crudo, m)
            return
        }
        MotorIA.problema(this)?.let {
            estado.text = it
            return
        }
        estado.text = "Rehaciendo como ${m.nombre}…"
        val antes = currentInputConnection?.getTextBeforeCursor(800, 0)?.toString().orEmpty()
        val contexto = ultimoInsertado?.let { antes.removeSuffix(it) } ?: antes
        MotorIA.aplicarModo(this, m, crudo, contexto) { final, aviso ->
            reemplazarUltimo(final, m)
            aviso?.let { estado.text = it }
        }
    }

    /** Sustituye lo último que escribimos, sólo si sigue justo antes del cursor; si no, lo copia. */
    private fun reemplazarUltimo(texto: String, m: Modo) {
        val ic = currentInputConnection
        val anterior = ultimoInsertado
        if (ic != null && anterior != null && ic.getTextBeforeCursor(anterior.length, 0)?.toString() == anterior) {
            ic.beginBatchEdit()
            ic.deleteSurroundingText(anterior.length, 0)
            val antes = ic.getTextBeforeCursor(200, 0)?.toString() ?: ""
            val escrito = Limpiador.unir(antes, texto)
            ic.commitText(escrito, 1)
            ic.endBatchEdit()
            ultimoInsertado = escrito
            insertados.addLast(escrito)
            estado.text = "Rehecho como ${m.nombre}."
        } else {
            copiarAlPortapapeles(texto, "El texto cambió: la versión ${m.nombre} se copió al portapapeles")
        }
        ultimo.text = texto.trim()
        ultimoCrudo?.let { crudo ->
            Thread { Historial(this).guardar(crudo, texto, m.clave, Ajustes(this).idioma, currentInputEditorInfo?.packageName, 0) }.start()
        }
    }

    // ---------- Editar la selección con la voz ----------

    private fun editarSeleccion() {
        if (MotorDictado.escuchando) return
        val seleccion = currentInputConnection?.getSelectedText(0)?.toString()
        if (seleccion.isNullOrBlank()) {
            estado.text = "Selecciona primero el texto que quieres cambiar y toca ✎."
            return
        }
        MotorIA.problema(this)?.let {
            estado.text = it
            return
        }
        seleccionAEditar = seleccion
        accion = Accion.EDITAR
        empezar(soloCaptura = true)
    }

    private fun aplicarEdicion(instruccion: String) {
        val seleccion = seleccionAEditar
        if (instruccion.isBlank() || seleccion == null) {
            accion = Accion.NINGUNA
            estado.text = "No se entendió la instrucción."
            return
        }
        estado.text = "Editando: «$instruccion»…"
        MotorIA.editar(this, instruccion, seleccion) { texto, aviso ->
            accion = Accion.NINGUNA
            seleccionAEditar = null
            if (texto == null) {
                estado.text = aviso ?: "No se pudo editar."
                return@editar
            }
            val ic = currentInputConnection
            if (ic != null && ic.getSelectedText(0)?.toString() == seleccion) {
                ic.commitText(texto, 1)
                estado.text = "Editado."
            } else {
                copiarAlPortapapeles(texto, "La selección cambió: el texto editado se copió al portapapeles")
            }
        }
    }

    // ---------- Teclas ----------

    private fun deshacer() {
        val ic = currentInputConnection ?: return
        val anterior = insertados.removeLastOrNull() ?: return
        val antes = ic.getTextBeforeCursor(anterior.length, 0)?.toString()
        if (antes == anterior) {
            ic.deleteSurroundingText(anterior.length, 0)
            ultimo.text = ""
            if (anterior == ultimoInsertado) ultimoInsertado = null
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
        ultimoInsertado = null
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
        ultimoInsertado = null
    }

    private fun intro() {
        val ic = currentInputConnection ?: return
        val info = currentInputEditorInfo
        val accionIme = info.imeOptions and EditorInfo.IME_MASK_ACTION
        val sinAccion = info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0
        if (!sinAccion && accionIme != EditorInfo.IME_ACTION_NONE && accionIme != EditorInfo.IME_ACTION_UNSPECIFIED) {
            ic.performEditorAction(accionIme)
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

    private fun copiarAlPortapapeles(texto: String, aviso: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Dictado", texto))
        Toast.makeText(this, aviso, Toast.LENGTH_SHORT).show()
    }

    private fun tocar(v: View) {
        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }
}
