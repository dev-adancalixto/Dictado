package app.dictado.datos

import android.content.ContentValues
import android.content.Context
import android.database.Cursor

/** Modos: los predeterminados y los que crea la persona. También recuerda el último modo usado en cada app. */
class RepoModos(c: Context) {
    private val db = BaseDatos.de(c)

    fun listar(): List<Modo> = db.readableDatabase
        .rawQuery("select id, clave, nombre, instrucciones, usa_ia, predeterminado from modos order by orden, id", null)
        .use { cur -> generateSequence { if (cur.moveToNext()) leer(cur) else null }.toList() }

    fun obtener(clave: String): Modo? = db.readableDatabase
        .rawQuery("select id, clave, nombre, instrucciones, usa_ia, predeterminado from modos where clave = ?", arrayOf(clave))
        .use { if (it.moveToFirst()) leer(it) else null }

    fun predeterminado(): Modo = obtener(ModosPredeterminados.LIMPIO) ?: ModosPredeterminados.lista.first()

    /** Crea o actualiza. Un modo nuevo recibe una clave "propio-<marca de tiempo>". */
    fun guardar(nombre: String, instrucciones: String, clave: String? = null): Modo {
        val ahora = System.currentTimeMillis()
        val valores = ContentValues().apply {
            put("nombre", nombre.trim())
            put("instrucciones", instrucciones.trim())
            put("usa_ia", 1)
            put("actualizado_en", ahora)
        }
        val definitiva = clave ?: "propio-$ahora"
        if (clave != null && obtener(clave) != null) {
            db.writableDatabase.update("modos", valores, "clave = ?", arrayOf(clave))
        } else {
            valores.put("clave", definitiva)
            valores.put("predeterminado", 0)
            valores.put("orden", 100)
            valores.put("creado_en", ahora)
            db.writableDatabase.insert("modos", null, valores)
        }
        return obtener(definitiva)!!
    }

    fun borrar(clave: String) {
        db.writableDatabase.delete("modos", "clave = ? and predeterminado = 0", arrayOf(clave))
        db.writableDatabase.delete("modo_por_app", "modo_clave = ?", arrayOf(clave))
    }

    fun paraApp(paquete: String?): Modo? {
        if (paquete.isNullOrEmpty()) return null
        val clave = db.readableDatabase
            .rawQuery("select modo_clave from modo_por_app where paquete = ?", arrayOf(paquete))
            .use { if (it.moveToFirst()) it.getString(0) else null } ?: return null
        return obtener(clave)
    }

    fun recordarParaApp(paquete: String?, clave: String) {
        if (paquete.isNullOrEmpty()) return
        db.writableDatabase.insertWithOnConflict(
            "modo_por_app", null,
            ContentValues().apply {
                put("paquete", paquete)
                put("modo_clave", clave)
                put("actualizado_en", System.currentTimeMillis())
            },
            android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    private fun leer(c: Cursor) = Modo(
        id = c.getLong(0),
        clave = c.getString(1),
        nombre = c.getString(2),
        instrucciones = c.getString(3),
        usaIa = c.getInt(4) == 1,
        predeterminado = c.getInt(5) == 1,
    )
}

data class Dictado(
    val id: Long,
    val creadoEn: Long,
    val crudo: String,
    val final: String,
    val modoClave: String,
    val idioma: String,
    val appOrigen: String?,
    val duracionMs: Long,
)

/** Historial de dictados: el texto tal como se oyó y el resultado final. */
class Historial(c: Context) {
    private val db = BaseDatos.de(c)

    fun guardar(crudo: String, final: String, modoClave: String, idioma: String, appOrigen: String?, duracionMs: Long): Long {
        val id = db.writableDatabase.insert("dictados", null, ContentValues().apply {
            put("creado_en", System.currentTimeMillis())
            put("texto_crudo", crudo)
            put("texto_final", final)
            put("modo_clave", modoClave)
            put("idioma", idioma)
            put("app_origen", appOrigen)
            put("duracion_ms", duracionMs)
        })
        // Se conservan los 1000 más recientes.
        db.writableDatabase.execSQL(
            "delete from dictados where id not in (select id from dictados order by creado_en desc limit 1000)",
        )
        return id
    }

    fun listar(limite: Int = 300): List<Dictado> = db.readableDatabase
        .rawQuery(
            "select id, creado_en, texto_crudo, texto_final, modo_clave, idioma, app_origen, duracion_ms " +
                "from dictados order by creado_en desc limit $limite",
            null,
        )
        .use { cur -> generateSequence { if (cur.moveToNext()) leer(cur) else null }.toList() }

    fun ultimo(): Dictado? = listar(1).firstOrNull()

    fun borrar(id: Long) {
        db.writableDatabase.delete("dictados", "id = ?", arrayOf(id.toString()))
    }

    fun vaciar() {
        db.writableDatabase.delete("dictados", null, null)
    }

    private fun leer(c: Cursor) = Dictado(
        id = c.getLong(0),
        creadoEn = c.getLong(1),
        crudo = c.getString(2),
        final = c.getString(3),
        modoClave = c.getString(4),
        idioma = c.getString(5),
        appOrigen = c.getString(6),
        duracionMs = c.getLong(7),
    )
}

data class Termino(val id: Long, val escrito: String, val dicho: String?)

/** Vocabulario personal: nombres y términos que deben escribirse bien. */
class RepoVocabulario(c: Context) {
    private val db = BaseDatos.de(c)

    fun listar(): List<Termino> = db.readableDatabase
        .rawQuery("select id, escrito, dicho from terminos order by escrito collate nocase", null)
        .use { cur ->
            generateSequence {
                if (cur.moveToNext()) Termino(cur.getLong(0), cur.getString(1), cur.getString(2)) else null
            }.toList()
        }

    fun guardar(escrito: String, dicho: String?) {
        db.writableDatabase.insertWithOnConflict(
            "terminos", null,
            ContentValues().apply {
                put("escrito", escrito.trim())
                put("dicho", dicho?.trim()?.ifEmpty { null })
                put("creado_en", System.currentTimeMillis())
            },
            android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    fun borrar(id: Long) {
        db.writableDatabase.delete("terminos", "id = ?", arrayOf(id.toString()))
    }
}
