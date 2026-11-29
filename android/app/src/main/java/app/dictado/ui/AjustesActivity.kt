package app.dictado.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import app.dictado.Ajustes
import app.dictado.R
import app.dictado.Registro
import app.dictado.datos.RepoModos
import app.dictado.motor.MotorDictado
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Handler
import android.os.Looper
import app.dictado.datos.Historial
import app.dictado.motor.Cpu
import app.dictado.motor.Modelo
import app.dictado.motor.Modelos
import app.dictado.motor.WhisperNativo
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.materialswitch.MaterialSwitch
import kotlin.concurrent.thread

/** Configuración paso a paso: micrófono, modelo de voz, teclado y opciones. */
class AjustesActivity : AppCompatActivity(), Modelos.Oyente {

    private lateinit var ajustes: Ajustes
    private val filas = mutableMapOf<String, View>()

    private val pedirMicrofono = registerForActivityResult(ActivityResultContracts.RequestPermission()) { actualizar() }

    private val elegirArchivoIa = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        Toast.makeText(this, "Importando modelo de IA… puede tardar un minuto", Toast.LENGTH_SHORT).show()
        thread {
            val error = runCatching { Modelos.importarIa(this, uri) }.exceptionOrNull()
            runOnUiThread {
                if (error != null) {
                    Toast.makeText(this, "No se pudo importar: ${error.message}", Toast.LENGTH_LONG).show()
                } else {
                    ajustes.modeloIa = Modelos.IMPORTADO_IA
                    Toast.makeText(this, "Modelo de IA importado", Toast.LENGTH_SHORT).show()
                }
                construirModelos()
            }
        }
    }

    private val elegirArchivo = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        Toast.makeText(this, "Importando modelo…", Toast.LENGTH_SHORT).show()
        thread {
            val error = runCatching { Modelos.importar(this, uri) }.exceptionOrNull()
            runOnUiThread {
                if (error != null) {
                    Toast.makeText(this, "No se pudo importar: ${error.message}", Toast.LENGTH_LONG).show()
                } else {
                    ajustes.modelo = Modelos.IMPORTADO
                    Toast.makeText(this, "Modelo importado", Toast.LENGTH_SHORT).show()
                }
                construirModelos()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_ajustes)
        ajustes = Ajustes(this)
        MainActivity.ajustarBordes(findViewById(R.id.raiz))
        findViewById<MaterialToolbar>(R.id.barra).apply {
            setNavigationIcon(R.drawable.ic_atras)
            setNavigationOnClickListener { finish() }
        }

        findViewById<Button>(R.id.permiso).setOnClickListener {
            pedirMicrofono.launch(Manifest.permission.RECORD_AUDIO)
        }
        findViewById<Button>(R.id.importar).setOnClickListener {
            elegirArchivo.launch(arrayOf("application/octet-stream", "*/*"))
        }
        findViewById<Button>(R.id.importarIa).setOnClickListener {
            elegirArchivoIa.launch(arrayOf("application/octet-stream", "*/*"))
        }
        findViewById<Button>(R.id.vaciarHistorial).setOnClickListener {
            AlertDialog.Builder(this)
                .setMessage("¿Borrar todos los dictados guardados? No se puede deshacer.")
                .setPositiveButton("Vaciar") { _, _ ->
                    Historial(this).vaciar()
                    Toast.makeText(this, "Historial vacío", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }
        findViewById<Button>(R.id.activarTeclado).setOnClickListener {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
        findViewById<Button>(R.id.elegirTeclado).setOnClickListener {
            getSystemService(InputMethodManager::class.java).showInputMethodPicker()
        }

        findViewById<Button>(R.id.probar).setOnClickListener { probarMotor() }
        findViewById<Button>(R.id.copiarRegistro).setOnClickListener {
            val texto = "Dictado ${packageManager.getPackageInfo(packageName, 0).versionName} · " +
                "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE}\n" +
                Registro.texto()
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Registro de Dictado", texto))
            Toast.makeText(this, "Registro copiado. Pégalo en el chat.", Toast.LENGTH_SHORT).show()
        }

        configurarOpciones()
        construirModelos()
    }

    /** Graba 5 segundos con el motor real y muestra en pantalla qué pasó en cada paso. */
    private fun probarMotor() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pedirMicrofono.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        val boton = findViewById<Button>(R.id.probar)
        val nivel = findViewById<ProgressBar>(R.id.nivelPrueba)
        val registro = findViewById<TextView>(R.id.registro)
        Registro.vaciar()
        Registro.i("Prueba", "Habla durante 5 segundos…")
        registro.text = Registro.texto()
        boton.isEnabled = false
        boton.text = "Habla ahora…"
        val oyente = object : MotorDictado.Oyente {
            override fun alCambiarEstado(estado: MotorDictado.Estado) {
                Registro.i("Prueba", "Estado: $estado")
                registro.text = Registro.texto()
            }
            override fun alNivel(n: Float) { nivel.progress = (n * 100).toInt() }
            override fun alTexto(texto: String) {}
            override fun alParcial(texto: String) { registro.text = Registro.texto() }
            override fun alTerminar(resultado: MotorDictado.Resultado) {
                Registro.i("Prueba", if (resultado.crudo.isBlank()) "Terminado SIN texto." else "Terminado. Texto: «${resultado.crudo}»")
                registro.text = Registro.texto()
                boton.isEnabled = true
                boton.text = "Probar el motor"
                nivel.progress = 0
            }
            override fun alError(mensaje: String) {
                Registro.e("Prueba", mensaje)
                registro.text = Registro.texto()
                boton.isEnabled = true
                boton.text = "Probar el motor"
            }
        }
        MotorDictado.iniciar(
            this, oyente,
            MotorDictado.Peticion(RepoModos(this).predeterminado(), "", null, soloCaptura = true),
        )
        Handler(Looper.getMainLooper()).postDelayed({
            if (MotorDictado.esOyente(oyente) && MotorDictado.escuchando) {
                boton.text = "Procesando…"
                MotorDictado.detener()
            }
            registro.text = Registro.texto()
        }, 5000)
    }

    override fun onResume() {
        super.onResume()
        Modelos.oyente = this
        actualizar()
    }

    override fun onPause() {
        if (Modelos.oyente === this) Modelos.oyente = null
        super.onPause()
    }

    private fun actualizar() {
        val incompatible = findViewById<TextView>(R.id.incompatible)
        if (!Cpu.compatible) {
            incompatible.visibility = View.VISIBLE
            incompatible.text = "Este teléfono no es compatible: el motor necesita un procesador ARM de 64 bits " +
                "con instrucciones ARMv8.2 (la mayoría de teléfonos de 2018 en adelante)."
        }

        val conPermiso = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        findViewById<TextView>(R.id.permisoTexto).text =
            if (conPermiso) "✓ Permiso concedido" else "Dictado necesita el micrófono para escucharte."
        findViewById<Button>(R.id.permiso).visibility = if (conPermiso) View.GONE else View.VISIBLE

        val activo = tecladoActivado(this)
        findViewById<TextView>(R.id.tecladoTexto).text =
            if (activo) "✓ Teclado Dictado activado" else "Activa «Dictado (voz)» en la lista de teclados del sistema."
        findViewById<Button>(R.id.activarTeclado).visibility = if (activo) View.GONE else View.VISIBLE

        val info = buildString {
            append("Procesador compatible: ${if (Cpu.compatible) "sí" else "no"} · hilos: ${Cpu.hilos}")
            if (Cpu.compatible && WhisperNativo.disponible()) append("\n").append(WhisperNativo.infoSistema().trim())
        }
        findViewById<TextView>(R.id.info).text = info
    }

    // ---------- Modelos ----------

    private fun construirModelos() {
        filas.clear()
        val voz = Modelos.lista.map { it.id } + if (Modelos.hayImportado(this)) listOf(Modelos.IMPORTADO) else emptyList()
        val ia = Modelos.listaIa.map { it.id } + if (Modelos.hayImportadoIa(this)) listOf(Modelos.IMPORTADO_IA) else emptyList()
        for ((contenedorId, ids) in listOf(R.id.modelos to voz, R.id.modelosIa to ia)) {
            val contenedor = findViewById<LinearLayout>(contenedorId)
            contenedor.removeAllViews()
            for (id in ids) {
                val fila = layoutInflater.inflate(R.layout.fila_modelo, contenedor, false)
                filas[id] = fila
                contenedor.addView(fila)
                pintarFila(id)
            }
        }
    }

    private fun modelo(id: String): Modelo? = Modelos.todos().firstOrNull { it.id == id }
    private fun esIa(id: String) = id == Modelos.IMPORTADO_IA || modelo(id)?.esIa == true

    private fun instalado(id: String) = when (id) {
        Modelos.IMPORTADO -> Modelos.hayImportado(this)
        Modelos.IMPORTADO_IA -> Modelos.hayImportadoIa(this)
        else -> modelo(id)?.let { Modelos.instalado(this, it) } == true
    }

    private fun elegirModelo(id: String) {
        if (esIa(id)) ajustes.modeloIa = id else ajustes.modelo = id
    }

    private fun pintarFila(id: String) {
        val fila = filas[id] ?: return
        val m = modelo(id)
        val elegir = fila.findViewById<RadioButton>(R.id.elegir)
        val accion = fila.findViewById<Button>(R.id.accion)
        val descripcion = fila.findViewById<TextView>(R.id.descripcion)
        val barra = fila.findViewById<ProgressBar>(R.id.progreso)
        val instalado = instalado(id)
        val ruta = if (esIa(id)) Modelos.rutaIa(this) else Modelos.rutaActiva(this)
        val activo = ruta != null && ruta == when (id) {
            Modelos.IMPORTADO -> Modelos.archivoImportado(this)
            Modelos.IMPORTADO_IA -> Modelos.archivoImportadoIa(this)
            else -> m?.let { Modelos.archivo(this, it) }
        }
        val progreso = Modelos.descargando(id)

        elegir.text = if (m != null) "${m.nombre} · ≈${m.megas} MB" else "Modelo importado"
        elegir.isChecked = activo
        elegir.isEnabled = instalado
        elegir.setOnClickListener {
            elegirModelo(id)
            filas.keys.forEach { pintarFila(it) }
        }
        descripcion.text = m?.descripcion ?: "Archivo que importaste desde el teléfono."

        when {
            progreso != null -> {
                barra.visibility = View.VISIBLE
                barra.progress = (progreso * 1000).toInt()
                accion.text = "Cancelar"
                accion.setOnClickListener { Modelos.cancelar(id) }
            }
            instalado -> {
                barra.visibility = View.GONE
                accion.text = "Borrar"
                accion.setOnClickListener { confirmarBorrado(id) }
            }
            else -> {
                barra.visibility = View.GONE
                accion.text = "Descargar"
                accion.setOnClickListener {
                    m?.let {
                        elegirModelo(id)
                        Modelos.descargar(this, it)
                        pintarFila(id)
                    }
                }
            }
        }
    }

    private fun confirmarBorrado(id: String) {
        AlertDialog.Builder(this)
            .setMessage("¿Borrar este modelo del teléfono? Tendrás que volver a descargarlo para usarlo.")
            .setPositiveButton("Borrar") { _, _ ->
                Modelos.borrar(this, id)
                construirModelos()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    override fun alProgresar(id: String, fraccion: Float) {
        filas[id]?.findViewById<ProgressBar>(R.id.progreso)?.apply {
            visibility = View.VISIBLE
            progress = (fraccion * 1000).toInt()
        }
    }

    override fun alTerminar(id: String, error: String?) {
        if (error != null) Toast.makeText(this, error, Toast.LENGTH_LONG).show()
        else Toast.makeText(this, "Modelo listo. Ya puedes dictar sin internet.", Toast.LENGTH_LONG).show()
        filas.keys.forEach { pintarFila(it) }
    }

    // ---------- Opciones ----------

    private fun configurarOpciones() {
        val idioma = findViewById<Spinner>(R.id.idioma)
        idioma.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, IDIOMAS.map { it.second })
        idioma.setSelection(IDIOMAS.indexOfFirst { it.first == ajustes.idioma }.coerceAtLeast(0))
        idioma.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: android.widget.AdapterView<*>?, v: View?, i: Int, id: Long) {
                ajustes.idioma = IDIOMAS[i].first
            }
            override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
        }

        val pausa = findViewById<SeekBar>(R.id.pausa)
        val pausaTexto = findViewById<TextView>(R.id.pausaTexto)
        fun mostrarPausa(ms: Int) {
            pausaTexto.text = "Pausa para cerrar una frase: %.1f s".format(ms / 1000f)
        }
        pausa.progress = (ajustes.pausaMs - 500) / 100
        mostrarPausa(ajustes.pausaMs)
        pausa.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, valor: Int, usuario: Boolean) {
                val ms = 500 + valor * 100
                ajustes.pausaMs = ms
                mostrarPausa(ms)
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })

        fun interruptor(id: Int, valor: Boolean, guardar: (Boolean) -> Unit) {
            findViewById<MaterialSwitch>(id).apply {
                isChecked = valor
                setOnCheckedChangeListener { _, v -> guardar(v) }
            }
        }
        interruptor(R.id.muletillas, ajustes.quitarMuletillas) { ajustes.quitarMuletillas = it }
        interruptor(R.id.puntuacionHablada, ajustes.puntuacionHablada) { ajustes.puntuacionHablada = it }
        interruptor(R.id.escucharAlAbrir, ajustes.escucharAlAbrir) { ajustes.escucharAlAbrir = it }
        interruptor(R.id.sonidos, ajustes.sonidos) { ajustes.sonidos = it }
        interruptor(R.id.bluetooth, ajustes.bluetooth) { ajustes.bluetooth = it }
    }

    companion object {
        /** Idiomas de Whisper que se ofrecen; el motor admite unos 99 más con "Detectar". */
        val IDIOMAS = listOf(
            "es" to "Español", "en" to "English", "pt" to "Português", "fr" to "Français", "it" to "Italiano",
            "de" to "Deutsch", "ca" to "Català", "gl" to "Galego", "eu" to "Euskara", "nl" to "Nederlands",
            "pl" to "Polski", "ru" to "Русский", "uk" to "Українська", "tr" to "Türkçe", "ar" to "العربية",
            "hi" to "हिन्दी", "zh" to "中文", "ja" to "日本語", "ko" to "한국어", "auto" to "Detectar automáticamente",
        )

        fun tecladoActivado(c: Context): Boolean =
            c.getSystemService(InputMethodManager::class.java).enabledInputMethodList.any { it.packageName == c.packageName }
    }
}
