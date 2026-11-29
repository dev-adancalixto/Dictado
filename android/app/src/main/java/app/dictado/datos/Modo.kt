package app.dictado.datos

/** Cómo se transforma un dictado: sólo reglas (Limpio, Traducir) o con IA local siguiendo unas instrucciones. */
data class Modo(
    val clave: String,
    val nombre: String,
    val instrucciones: String,
    val usaIa: Boolean,
    val predeterminado: Boolean = false,
    val id: Long = 0,
) {
    /** Traduce al inglés con Whisper directamente desde la voz, sin IA de texto. */
    val traduce: Boolean get() = clave == ModosPredeterminados.TRADUCIR
}

object ModosPredeterminados {
    const val LIMPIO = "limpio"
    const val TRADUCIR = "traducir"

    val lista = listOf(
        Modo(LIMPIO, "Limpio", "", usaIa = false),
        Modo(
            "mensaje", "Mensaje",
            "Conviértelo en un mensaje de chat breve y natural, en tono cercano. Frases cortas. " +
                "Sin saludo formal ni firma. Conserva todo lo que la persona quiso decir.",
            usaIa = true,
        ),
        Modo(
            "correo", "Correo",
            "Redáctalo como un correo electrónico claro: un saludo, párrafos cortos con las ideas en orden " +
                "y una despedida breve. Conserva todos los datos (nombres, fechas, cifras). No inventes destinatario ni firma.",
            usaIa = true,
        ),
        Modo(
            "notas", "Notas",
            "Conviértelo en notas en Markdown: un título corto con '# ', las ideas agrupadas en viñetas con '- ' " +
                "y, si hay tareas pendientes, una lista con '- [ ] '. Sin introducción ni conclusión.",
            usaIa = true,
        ),
        Modo(
            "formal", "Formal",
            "Reescríbelo en un registro formal y profesional, con gramática cuidada y sin coloquialismos. " +
                "Mismo contenido, misma longitud aproximada.",
            usaIa = true,
        ),
        Modo(TRADUCIR, "Inglés", "", usaIa = false),
    )
}
