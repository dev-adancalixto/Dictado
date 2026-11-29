package app.dictado.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.text.format.DateUtils
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import app.dictado.R
import app.dictado.datos.Dictado
import app.dictado.datos.Historial
import app.dictado.datos.RepoModos
import app.dictado.datos.RepoVocabulario
import app.dictado.motor.MotorIA
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton

/** Base de las pantallas de lista (historial, modos, vocabulario): título, detalle y acciones al tocar. */
abstract class PantallaLista<T> : AppCompatActivity() {
    protected lateinit var lista: ListView
    protected lateinit var vacio: TextView
    protected lateinit var nuevo: ExtendedFloatingActionButton
    protected var elementos: List<T> = emptyList()

    abstract val tituloPantalla: String
    abstract val textoVacio: String
    abstract fun cargar(): List<T>
    abstract fun titulo(e: T): String
    abstract fun detalle(e: T): String
    abstract fun alTocar(e: T)
    open val nota: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_lista)
        MainActivity.ajustarBordes(findViewById(R.id.raiz))
        findViewById<MaterialToolbar>(R.id.barra).apply {
            title = tituloPantalla
            setNavigationOnClickListener { finish() }
        }
        nota?.let { findViewById<TextView>(R.id.nota).apply { visibility = View.VISIBLE; text = it } }
        lista = findViewById(R.id.lista)
        vacio = findViewById(R.id.vacio)
        nuevo = findViewById(R.id.nuevo)
        lista.setOnItemClickListener { _, _, i, _ -> alTocar(elementos[i]) }
    }

    override fun onResume() {
        super.onResume()
        refrescar()
    }

    protected fun refrescar() {
        elementos = cargar()
        vacio.text = textoVacio
        vacio.visibility = if (elementos.isEmpty()) View.VISIBLE else View.GONE
        lista.adapter = object : BaseAdapter() {
            override fun getCount() = elementos.size
            override fun getItem(i: Int) = elementos[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, reciclada: View?, padre: ViewGroup): View {
                val v = reciclada ?: layoutInflater.inflate(R.layout.fila_lista, padre, false)
                v.findViewById<TextView>(R.id.titulo).text = titulo(elementos[i])
                val d = detalle(elementos[i])
                v.findViewById<TextView>(R.id.detalle).apply {
                    text = d
                    visibility = if (d.isEmpty()) View.GONE else View.VISIBLE
                }
                return v
            }
        }
    }

    protected fun copiar(texto: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Dictado", texto))
        Toast.makeText(this, "Copiado", Toast.LENGTH_SHORT).show()
    }
}

/** Historial: cada dictado con su resultado; copiar, compartir, rehacer con otro modo o borrar. */
class HistorialActivity : PantallaLista<Dictado>() {
    override val tituloPantalla = "Historial"
    override val textoVacio = "Aquí aparecerán tus dictados: lo que dijiste y cómo quedó escrito."
    private val nombres by lazy { RepoModos(this).listar().associate { it.clave to it.nombre } }

    override fun cargar() = Historial(this).listar()
    override fun titulo(e: Dictado) = e.final
    override fun detalle(e: Dictado): String {
        val cuando = DateUtils.getRelativeTimeSpanString(e.creadoEn, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
        val donde = e.appOrigen?.substringAfterLast('.')?.let { " · $it" } ?: ""
        return "$cuando · ${nombres[e.modoClave] ?: e.modoClave}$donde"
    }

    override fun alTocar(e: Dictado) {
        val mensaje = if (e.crudo != e.final) "${e.final}\n\n— Lo que dijiste —\n${e.crudo}" else e.final
        AlertDialog.Builder(this)
            .setMessage(mensaje)
            .setPositiveButton("Copiar") { _, _ -> copiar(e.final) }
            .setNeutralButton("Otro modo…") { _, _ -> rehacer(e) }
            .setNegativeButton("Más…") { _, _ -> mas(e) }
            .show()
    }

    private fun mas(e: Dictado) {
        AlertDialog.Builder(this)
            .setItems(arrayOf("Compartir", "Copiar lo que dijiste (sin modo)", "Borrar")) { _, i ->
                when (i) {
                    0 -> startActivity(Intent.createChooser(
                        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, e.final), "Compartir"))
                    1 -> copiar(e.crudo)
                    2 -> { Historial(this).borrar(e.id); refrescar() }
                }
            }
            .show()
    }

    private fun rehacer(e: Dictado) {
        val modos = RepoModos(this).listar().filter { !it.traduce }
        AlertDialog.Builder(this)
            .setTitle("Rehacer con…")
            .setItems(modos.map { it.nombre }.toTypedArray()) { _, i ->
                val m = modos[i]
                if (!m.usaIa) {
                    Historial(this).guardar(e.crudo, e.crudo, m.clave, e.idioma, e.appOrigen, 0)
                    refrescar()
                    return@setItems
                }
                MotorIA.problema(this)?.let {
                    Toast.makeText(this, it, Toast.LENGTH_LONG).show()
                    return@setItems
                }
                Toast.makeText(this, "Redactando como ${m.nombre}…", Toast.LENGTH_SHORT).show()
                MotorIA.aplicarModo(this, m, e.crudo, "") { final, aviso ->
                    Historial(this).guardar(e.crudo, final, m.clave, e.idioma, e.appOrigen, 0)
                    aviso?.let { Toast.makeText(this, it, Toast.LENGTH_LONG).show() }
                    if (!isDestroyed) refrescar()
                }
            }
            .show()
    }
}

/** Modos: los predeterminados y los propios, con sus instrucciones para la IA. */
class ModosActivity : PantallaLista<app.dictado.datos.Modo>() {
    override val tituloPantalla = "Mis modos"
    override val textoVacio = ""
    override val nota = "Los modos con IA transforman todo lo que dictas al terminar. Crea los tuyos con tus propias instrucciones."

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        nuevo.visibility = View.VISIBLE
        nuevo.text = "Nuevo modo"
        nuevo.setOnClickListener { editar(null) }
    }

    override fun cargar() = RepoModos(this).listar()
    override fun titulo(e: app.dictado.datos.Modo) = e.nombre + if (e.predeterminado) "" else "  ·  propio"
    override fun detalle(e: app.dictado.datos.Modo) = when {
        e.traduce -> "Traduce al inglés desde la voz. No necesita la IA de texto."
        !e.usaIa -> "Tus palabras con puntuación, sin muletillas. Escribe mientras hablas."
        else -> e.instrucciones
    }

    override fun alTocar(e: app.dictado.datos.Modo) {
        if (!e.usaIa) {
            Toast.makeText(this, "Este modo no usa instrucciones.", Toast.LENGTH_SHORT).show()
            return
        }
        editar(e)
    }

    private fun editar(m: app.dictado.datos.Modo?) {
        val v = layoutInflater.inflate(R.layout.dialogo_modo, null)
        val nombre = v.findViewById<EditText>(R.id.nombre)
        val instrucciones = v.findViewById<EditText>(R.id.instrucciones)
        nombre.setText(m?.nombre)
        instrucciones.setText(m?.instrucciones)
        val dialogo = AlertDialog.Builder(this)
            .setTitle(if (m == null) "Nuevo modo" else "Editar «${m.nombre}»")
            .setView(v)
            .setPositiveButton("Guardar", null)
            .setNegativeButton("Cancelar", null)
        if (m != null && !m.predeterminado) {
            dialogo.setNeutralButton("Borrar") { _, _ ->
                RepoModos(this).borrar(m.clave)
                refrescar()
            }
        }
        val d = dialogo.show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val n = nombre.text.toString().trim()
            val i = instrucciones.text.toString().trim()
            when {
                n.isEmpty() -> nombre.error = "Ponle un nombre"
                i.length < 10 -> instrucciones.error = "Describe qué debe hacer la IA"
                else -> {
                    RepoModos(this).guardar(n, i, m?.clave)
                    d.dismiss()
                    refrescar()
                }
            }
        }
    }
}

/** Vocabulario: nombres y términos que Whisper debe escribir bien. */
class VocabularioActivity : PantallaLista<app.dictado.datos.Termino>() {
    override val tituloPantalla = "Vocabulario"
    override val textoVacio = "Añade nombres de personas, lugares, marcas o términos técnicos para que se escriban siempre bien."
    override val nota = "Se le enseñan al motor de voz antes de cada dictado, y lo que suele oír mal se corrige automáticamente."

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        nuevo.visibility = View.VISIBLE
        nuevo.text = "Añadir término"
        nuevo.setOnClickListener { anadir() }
    }

    override fun cargar() = RepoVocabulario(this).listar()
    override fun titulo(e: app.dictado.datos.Termino) = e.escrito
    override fun detalle(e: app.dictado.datos.Termino) = e.dicho?.let { "Corrige: «$it»" } ?: ""

    override fun alTocar(e: app.dictado.datos.Termino) {
        AlertDialog.Builder(this)
            .setMessage("¿Quitar «${e.escrito}» del vocabulario?")
            .setPositiveButton("Quitar") { _, _ ->
                RepoVocabulario(this).borrar(e.id)
                refrescar()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun anadir() {
        val v = layoutInflater.inflate(R.layout.dialogo_termino, null)
        val escrito = v.findViewById<EditText>(R.id.escrito)
        val dicho = v.findViewById<EditText>(R.id.dicho)
        val d = AlertDialog.Builder(this)
            .setTitle("Añadir término")
            .setView(v)
            .setPositiveButton("Guardar", null)
            .setNegativeButton("Cancelar", null)
            .show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val e = escrito.text.toString().trim()
            if (e.isEmpty()) {
                escrito.error = "Escribe el término"
                return@setOnClickListener
            }
            RepoVocabulario(this).guardar(e, dicho.text.toString())
            d.dismiss()
            refrescar()
        }
    }
}
