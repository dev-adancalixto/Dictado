package app.dictado.datos

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Base de datos local (ver replica/schema.sql). Todo queda en el almacenamiento privado de la app. */
class BaseDatos private constructor(c: Context) : SQLiteOpenHelper(c.applicationContext, "dictado.db", null, 1) {

    companion object {
        @Volatile private var instancia: BaseDatos? = null
        fun de(c: Context): BaseDatos =
            instancia ?: synchronized(this) { instancia ?: BaseDatos(c).also { instancia = it } }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """create table modos (
                id integer primary key,
                clave text not null unique,
                nombre text not null,
                instrucciones text not null default '',
                usa_ia integer not null default 1 check (usa_ia in (0, 1)),
                predeterminado integer not null default 0 check (predeterminado in (0, 1)),
                orden integer not null default 0,
                creado_en integer not null,
                actualizado_en integer not null)""",
        )
        db.execSQL(
            """create table dictados (
                id integer primary key,
                creado_en integer not null,
                texto_crudo text not null,
                texto_final text not null,
                modo_clave text not null,
                idioma text not null,
                app_origen text,
                duracion_ms integer not null default 0)""",
        )
        db.execSQL("create index dictados_fecha on dictados (creado_en desc)")
        db.execSQL(
            """create table modo_por_app (
                paquete text primary key,
                modo_clave text not null,
                actualizado_en integer not null)""",
        )
        db.execSQL(
            """create table terminos (
                id integer primary key,
                escrito text not null,
                dicho text,
                creado_en integer not null)""",
        )
        db.execSQL("create unique index terminos_escrito on terminos (escrito collate nocase)")

        val ahora = System.currentTimeMillis()
        ModosPredeterminados.lista.forEachIndexed { i, m ->
            db.insert("modos", null, ContentValues().apply {
                put("clave", m.clave)
                put("nombre", m.nombre)
                put("instrucciones", m.instrucciones)
                put("usa_ia", if (m.usaIa) 1 else 0)
                put("predeterminado", 1)
                put("orden", i)
                put("creado_en", ahora)
                put("actualizado_en", ahora)
            })
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, anterior: Int, nueva: Int) {}
}
