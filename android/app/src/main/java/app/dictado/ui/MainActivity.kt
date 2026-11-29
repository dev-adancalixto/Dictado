package app.dictado.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.dictado.Ajustes
import app.dictado.R
import app.dictado.Sonido
import app.dictado.datos.Modo
import app.dictado.datos.RepoModos
import app.dictado.motor.Limpiador
import app.dictado.motor.MotorDictado
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import java.util.Locale

/** Pantalla de ensayo: para dictar textos largos dentro de la app y luego copiarlos o compartirlos. */
class MainActivity : AppCompatActivity(), MotorDictado.Oyente {

    private lateinit var ajustes: Ajustes
    private lateinit var texto: EditText
    private lateinit var estado: TextView
    private lateinit var nivel: ProgressBar
    private lateinit var mic: ExtendedFloatingActionButton
    private lateinit var aviso: LinearLayout
    private lateinit var avisoTexto: TextView

    private lateinit var modo: Modo
    private lateinit var barra: MaterialToolbar
    private var voz: TextToSpeech? = null
    private var vozLista = false
    private var reanudarTrasLeer = false

    private val pedirMicrofono = registerForActivityResult(ActivityResultContracts.RequestPermission()) { concedido ->
        if (concedido) alternar() else Toast.makeText(this, "Sin permiso de micrófono no se puede dictar.", Toast.LENGTH_LONG).show()
        revisarConfiguracion()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_principal)
        ajustes = Ajustes(this)
        ajustarBordes(findViewById(R.id.raiz))

        texto = findViewById(R.id.texto)
        estado = findViewById(R.id.estado)
        nivel = findViewById(R.id.nivel)
        mic = findViewById(R.id.mic)
        aviso = findViewById(R.id.aviso)
        avisoTexto = findViewById(R.id.avisoTexto)

        barra = findViewById(R.id.barra)
        barra.inflateMenu(R.menu.principal)
        modo = RepoModos(this).obtener(ajustes.modoEnsayo) ?: RepoModos(this).predeterminado()
        mostrarModo()
        barra.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.modo -> elegirModo()
                R.id.historial -> startActivity(Intent(this, HistorialActivity::class.java))
                R.id.modos -> startActivity(Intent(this, ModosActivity::class.java))
                R.id.vocabulario -> startActivity(Intent(this, VocabularioActivity::class.java))
                R.id.copiar -> copiar()
                R.id.compartir -> compartir()
                R.id.leer -> leerUltimo()
                R.id.nuevo -> nuevo()
                R.id.ajustes -> abrirAjustes()
            }
            true
        }
        findViewById<Button>(R.id.configurar).setOnClickListener { abrirAjustes() }

        texto.setText(ajustes.ensayo)
        texto.setSelection(texto.length())
        texto.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { ajustes.ensayo = s?.toString() ?: "" }
        })

        mic.setOnClickListener { alternar() }
        voz = TextToSpeech(this) { resultado -> vozLista = resultado == TextToSpeech.SUCCESS }
        alCambiarEstado(MotorDictado.Estado.DETENIDO)
    }

    override fun onResume() {
        super.onResume()
        revisarConfiguracion()
        MotorDictado.precargar(this)
    }

    override fun onStop() {
        // Al salir de la pantalla se deja de escuchar (el teclado de dictado sigue disponible en otras apps).
        if (MotorDictado.esOyente(this) && MotorDictado.escuchando) detener()
        super.onStop()
    }

    override fun onDestroy() {
        voz?.shutdown()
        super.onDestroy()
    }

    private fun revisarConfiguracion() {
        val problema = MotorDictado.problema(this)
        val tecladoActivo = AjustesActivity.tecladoActivado(this)
        when {
            problema != null && !problema.contains("micrófono") -> {
                aviso.visibility = View.VISIBLE
                avisoTexto.text = problema.replace("Abre la app Dictado para descargarlo", "Descárgalo en Ajustes")
            }
            !tecladoActivo -> {
                aviso.visibility = View.VISIBLE
                avisoTexto.text = "Activa el teclado Dictado para dictar en cualquier app."
            }
            else -> aviso.visibility = View.GONE
        }
    }

    // ---------- Dictado ----------

    private fun mostrarModo() {
        barra.subtitle = "Modo: ${modo.nombre}"
    }

    private fun elegirModo() {
        val modos = RepoModos(this).listar()
        val actual = modos.indexOfFirst { it.clave == modo.clave }
        AlertDialog.Builder(this)
            .setTitle("Modo de escritura")
            .setSingleChoiceItems(modos.map { it.nombre }.toTypedArray(), actual) { dialogo, i ->
                modo = modos[i]
                ajustes.modoEnsayo = modo.clave
                mostrarModo()
                dialogo.dismiss()
            }
            .show()
    }

    private fun alternar() {
        if (MotorDictado.estado == MotorDictado.Estado.REDACTANDO && MotorDictado.esOyente(this)) {
            MotorDictado.cancelarRedaccion()
            return
        }
        if (MotorDictado.escuchando && MotorDictado.esOyente(this)) {
            detener()
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pedirMicrofono.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        val problema = MotorDictado.problema(this)
        if (problema != null) {
            AlertDialog.Builder(this)
                .setMessage(problema.replace("Abre la app Dictado para descargarlo", "Ve a Ajustes para descargarlo"))
                .setPositiveButton("Ir a Ajustes") { _, _ -> abrirAjustes() }
                .setNegativeButton("Cancelar", null)
                .show()
            return
        }
        voz?.stop()
        val inicio = texto.selectionStart.coerceAtLeast(0)
        Sonido.empezar(this)
        MotorDictado.iniciar(this, this, MotorDictado.Peticion(modo, texto.text.substring(0, inicio), null))
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun detener() {
        MotorDictado.detener()
        Sonido.detener(this)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun alTexto(texto: String) {
        val editable = this.texto.text
        val inicio = this.texto.selectionStart.coerceIn(0, editable.length)
        val fin = this.texto.selectionEnd.coerceIn(inicio, editable.length)
        val antes = editable.substring(0, inicio).takeLast(200)
        val insertar = Limpiador.unir(antes, texto)
        editable.replace(inicio, fin, insertar)
        this.texto.setSelection(inicio + insertar.length)
    }

    override fun alParcial(texto: String) {
        estado.text = "«${texto.takeLast(160)}»"
    }

    override fun alTerminar(resultado: MotorDictado.Resultado) {
        if (resultado.modo.usaIa && resultado.final.isNotBlank()) alTexto(resultado.final)
        resultado.aviso?.let { estado.text = it }
        if (resultado.crudo.isBlank()) {
            estado.text = "No se oyó ninguna frase. Si hablaste, ve a Ajustes → Diagnóstico → «Probar el motor»."
        }
    }

    override fun alCambiarEstado(estado: MotorDictado.Estado) {
        val escuchando = MotorDictado.esOyente(this) && MotorDictado.escuchando
        this.estado.text = when (estado) {
            MotorDictado.Estado.PREPARANDO -> "Cargando el modelo de voz…"
            MotorDictado.Estado.ESCUCHANDO ->
                if (modo.usaIa) "Escuchando (${modo.nombre})… toca Detener para redactar" else "Escuchando… el texto aparece en cada pausa"
            MotorDictado.Estado.REDACTANDO -> "Redactando con IA… toca para cancelar"
            MotorDictado.Estado.TRANSCRIBIENDO -> if (escuchando) "Escribiendo… puedes seguir hablando" else "Escribiendo lo último…"
            MotorDictado.Estado.DETENIDO -> "${contarPalabras()} palabras"
        }
        mic.text = getString(if (escuchando) R.string.detener else R.string.dictar)
        mic.setIconResource(if (escuchando) R.drawable.ic_stop else R.drawable.ic_mic)
        if (!escuchando) nivel.progress = 0
    }

    override fun alNivel(nivel: Float) {
        this.nivel.progress = (nivel * 100).toInt()
    }

    override fun alError(mensaje: String) {
        estado.text = mensaje
        Toast.makeText(this, mensaje, Toast.LENGTH_LONG).show()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun contarPalabras(): Int =
        Regex("[\\p{L}\\p{N}]+").findAll(texto.text).count()

    // ---------- Acciones ----------

    private fun copiar() {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Dictado", texto.text))
        Toast.makeText(this, "Texto copiado", Toast.LENGTH_SHORT).show()
    }

    private fun compartir() {
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, texto.text.toString())
        startActivity(Intent.createChooser(intent, "Compartir dictado"))
    }

    private fun nuevo() {
        if (texto.text.isBlank()) return
        AlertDialog.Builder(this)
            .setMessage("¿Empezar un documento nuevo? El texto actual se copiará al portapapeles por si lo necesitas.")
            .setPositiveButton("Nuevo") { _, _ ->
                copiar()
                texto.setText("")
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Lee en voz alta el último párrafo (voz del sistema, funciona sin internet si está instalada). */
    private fun leerUltimo() {
        val parrafo = texto.text.split(Regex("\\n\\s*\\n")).map { it.trim() }.lastOrNull { it.isNotEmpty() }
        if (parrafo == null || !vozLista) {
            Toast.makeText(this, "No hay texto o la voz del sistema no está disponible.", Toast.LENGTH_SHORT).show()
            return
        }
        // Se pausa el micrófono para no transcribir la propia lectura.
        reanudarTrasLeer = MotorDictado.escuchando && MotorDictado.esOyente(this)
        if (reanudarTrasLeer) MotorDictado.detener()
        voz?.setLanguage(if (ajustes.idioma == "en") Locale.US else Locale("es"))
        voz?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) = reanudar()
            @Deprecated("Requerido por la API antigua")
            override fun onError(id: String?) = reanudar()
        })
        voz?.speak(parrafo, TextToSpeech.QUEUE_FLUSH, null, "ultimo")
    }

    private fun reanudar() {
        runOnUiThread {
            if (reanudarTrasLeer) {
                reanudarTrasLeer = false
                alternar()
            }
        }
    }

    private fun abrirAjustes() {
        startActivity(Intent(this, AjustesActivity::class.java))
    }

    companion object {
        /** Respeta las barras del sistema y el teclado en pantalla (Android 15 dibuja de borde a borde). */
        fun ajustarBordes(raiz: View) {
            ViewCompat.setOnApplyWindowInsetsListener(raiz) { v, insets ->
                val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
                v.setPadding(b.left, b.top, b.right, b.bottom)
                WindowInsetsCompat.CONSUMED
            }
        }
    }
}
