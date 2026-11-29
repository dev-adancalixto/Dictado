package app.dictado.motor

/** Opciones de limpieza que se aplican a lo que devuelve Whisper. */
data class OpcionesLimpieza(
    val quitarMuletillas: Boolean = true,
    val puntuacionHablada: Boolean = false,
    val espanol: Boolean = true,
)

/**
 * Limpia el texto de Whisper: quita alucinaciones típicas y muletillas, interpreta comandos
 * hablados ("punto y aparte", "coma"...), coloca los signos ¿ ¡ que falten y normaliza espacios y mayúsculas.
 * No depende de Android, así que se prueba con pruebas unitarias normales.
 */
object Limpiador {

    // Frases que Whisper inventa en silencios o ruido (aprendidas de subtítulos de vídeos).
    private val alucinaciones = Regex(
        "(?i)^[\\s\\p{P}]*(" +
            "subt[ií]tulos?.*|.*amara\\.org.*|gracias por ver(lo|nos)?( el (v[ií]deo|video))?|" +
            "suscr[ií]bete.*|no olvides suscribirte.*|thanks? for watching.*|thank you\\.?|" +
            "gracias\\.?|\\.+|m[uú]sica|music|silencio|aplausos|risas" +
            ")[\\s\\p{P}]*$",
    )

    private val anotaciones = Regex(
        "(?i)[\\[(*♪]+\\s*(m[uú]sica|music|risas|aplausos|silencio|inaudible|ruido|tos|suspiro)[^\\])*]*[\\])*♪]+",
    )

    private const val PARRAFO = "\u0001P\u0001"
    private const val LINEA = "\u0001L\u0001"
    private const val ABRE_COMILLAS = "\u0001AC\u0001"
    private const val CIERRA_COMILLAS = "\u0001CC\u0001"
    private const val ABRE_PAREN = "\u0001AP\u0001"
    private const val CIERRA_PAREN = "\u0001CP\u0001"

    /**
     * Patrón de un comando hablado. Por defecto también se come la puntuación que Whisper puso
     * alrededor ("idea. Nuevo párrafo."), salvo en los signos de apertura, que no deben borrar
     * el signo anterior ("dos puntos abre comillas").
     */
    private fun comando(
        frase: String,
        despuesNo: String? = null,
        comerAntes: Boolean = true,
        antesNo: String? = null,
    ): Regex {
        val negativo = if (despuesNo != null) "(?![\\s,.]+($despuesNo)(?![\\p{L}\\p{N}]))" else ""
        val previo = if (antesNo != null) "(?<!(?:$antesNo)[\\s,]{0,3})" else ""
        val antes = if (comerAntes) "[\\s,.;:]*" else "\\s*"
        return Regex("(?i)$previo$antes(?<![\\p{L}\\p{N}])($frase)(?![\\p{L}\\p{N}])$negativo[.,;:]*")
    }

    private val comandosParrafo = listOf(
        comando("punto y aparte|punto aparte|nuevo p[aá]rrafo|siguiente p[aá]rrafo") to PARRAFO,
        comando("nueva l[ií]nea|salto de l[ií]nea|otra l[ií]nea") to LINEA,
    )

    private val comandosPuntuacion = listOf(
        comando("punto y coma") to ";",
        comando("dos puntos") to ":",
        comando("puntos suspensivos") to "…",
        comando("punto y seguido|punto final") to ".",
        comando("abr(e|ir|o) comillas", comerAntes = false) to ABRE_COMILLAS,
        comando("(cierr(a|e|o)|cerrar) comillas") to CIERRA_COMILLAS,
        comando("abr(e|ir|o) par[eé]ntesis", comerAntes = false) to ABRE_PAREN,
        comando("(cierr(a|e|o)|cerrar) par[eé]ntesis") to CIERRA_PAREN,
        comando("signo de interrogaci[oó]n|interrogaci[oó]n") to "?",
        comando("signo de exclamaci[oó]n|exclamaci[oó]n") to "!",
        comando("coma", "de|del|diab[eé]tico|inducido|et[ií]lico|profundo", antesNo = "en|un|el|la|su|del") to ",",
        comando(
            "punto",
            "de|del|com|y|en|es|org|net|cardinal|medio|muerto|fijo|clave|final de",
            antesNo = "en|un|el|al|del|su|mi|tu|este|ese|cada|buen|mismo|primer|segundo|tercer|otro|ning[uú]n|cualquier",
        ) to ".",
    )

    // Muletillas sueltas con su coma ("proyecto, mmm, va" -> "proyecto va"); "¿vienes, eh?" se respeta.
    private val muletillas = Regex(
        "(?i)(,\\s*)?(?<!\\p{L})(e+h+m*|e+m+|m{2,}h*|a+h{2,}|u+h+m*|u+m+)(?!\\p{L})(?!\\s*[?!])[,…]*",
    )
    private val muletillasConPausa = Regex("(?i)(?<![\\p{L}\\p{N}])(este|esto|o sea|pues|bueno|digamos)\\s*(\\.\\.\\.|…)\\s*")
    private val repetidas = Regex("(?i)(?<![\\p{L}\\p{N}])(\\p{L}+)(\\s+\\1(?![\\p{L}\\p{N}]))+")

    fun esAlucinacion(texto: String): Boolean = alucinaciones.matches(texto.trim())

    fun limpiar(bruto: String, o: OpcionesLimpieza = OpcionesLimpieza()): String {
        var t = bruto.replace(Regex("\\s+"), " ").trim()
        if (t.isEmpty() || esAlucinacion(t)) return ""
        t = anotaciones.replace(t, " ")

        for ((re, marca) in comandosParrafo) t = re.replace(t, marca)
        if (o.puntuacionHablada) {
            for ((re, signo) in comandosPuntuacion) {
                t = re.replace(t) { m ->
                    // Si el comando quedó pegado a otro signo, ese signo sobra.
                    if (signo.startsWith("\u0001")) signo else signo + " "
                }
            }
        }
        if (o.quitarMuletillas) {
            t = muletillasConPausa.replace(t, " ")
            t = muletillas.replace(t, "")
            t = repetidas.replace(t, "$1")
        }

        t = t.replace(ABRE_COMILLAS, " “").replace(CIERRA_COMILLAS, "” ")
            .replace(ABRE_PAREN, " (").replace(CIERRA_PAREN, ") ")
            .replace(PARRAFO, "\n\n").replace(LINEA, "\n")

        t = normalizar(t)
        if (o.espanol) t = signosDeApertura(t)
        t = mayusculasDeOracion(t)
        return if (esAlucinacion(t)) "" else t
    }

    /** Arregla espacios y signos duplicados. */
    fun normalizar(entrada: String): String {
        var t = entrada
        t = t.replace(Regex("[ \\t]+"), " ")
        t = t.replace(Regex("(?<!\\.)\\.\\.(?!\\.)"), ".")
        t = t.replace("...", "…")
        t = t.replace(Regex(" +([,.;:?!…)\\]»”])"), "$1")
        t = t.replace(Regex("([¿¡(\\[«“]) +"), "$1")
        t = t.replace(Regex(",+"), ",")
        t = t.replace(Regex("[,;:]+([.?!…])"), "$1")
        t = t.replace(Regex("([.?!…])[,;]+"), "$1")
        t = t.replace(Regex("\\.([?!])"), "$1")
        t = t.replace(Regex("([,;?!…])(?=[\\p{L}¿¡“(])"), "$1 ")
        t = t.replace(Regex("\\.(?=[\\p{Lu}¿¡“(])"), ". ")
        t = t.replace(Regex(":(?=\\p{L})"), ": ")
        // Un párrafo nuevo cierra la oración anterior.
        t = t.replace(Regex("([\\p{L}\\p{N}”)])[ \\t]*\\n\\n"), "$1.\n\n")
        t = t.replace(Regex("[ \\t]+\\n"), "\n")
        t = t.replace(Regex("\\n[ \\t,.;:]+"), "\n")
        t = t.replace(Regex("\\n{3,}"), "\n\n")
        t = t.replace(Regex("^[ \\t,.;:]+"), "")
        return t.trimEnd(' ', '\t')
    }

    /** Añade ¿ y ¡ cuando Whisper puso el signo de cierre pero no el de apertura. */
    fun signosDeApertura(texto: String): String {
        val oracion = Regex("([^.?!…\\n]*?)([?!]+)")
        return oracion.replace(texto) { m ->
            val cuerpo = m.groupValues[1]
            val cierre = m.groupValues[2]
            val apertura = buildString {
                if ('?' in cierre && '¿' !in cuerpo) append('¿')
                if ('!' in cierre && '¡' !in cuerpo) append('¡')
            }
            if (apertura.isEmpty() || cuerpo.isBlank()) return@replace m.value
            val inicio = cuerpo.indexOfFirst { !it.isWhitespace() }
            cuerpo.substring(0, inicio) + apertura + cuerpo.substring(inicio) + cierre
        }
    }

    fun mayusculasDeOracion(texto: String): String {
        val inicio = Regex("(^|[.?!…]\\s+|\\n\\s*)([¿¡“(«]*)(\\p{Ll})")
        return inicio.replace(texto) { m -> m.groupValues[1] + m.groupValues[2] + m.groupValues[3].uppercase() }
    }

    /**
     * Devuelve el texto a insertar después de [antes] (lo que ya hay escrito antes del cursor):
     * decide el espacio inicial y si la primera letra va en mayúscula o continúa la oración.
     */
    fun unir(antes: String, nuevo: String): String {
        if (nuevo.isBlank()) return ""
        var n = nuevo
        if (antes.isBlank()) n = n.trimStart('\n', ' ')
        if (n.startsWith("\n")) {
            return mayusculaInicial(n)
        }
        val previo = antes.trimEnd(' ', '\t')
        val ultimo = previo.lastOrNull()
        val penultimo = previo.dropLast(1).lastOrNull()
        val nuevaOracion = ultimo == null || ultimo == '\n' || ultimo in ".?!…" ||
            (ultimo in "”\")»" && penultimo != null && penultimo in ".?!…")
        n = if (nuevaOracion) mayusculaInicial(n) else minusculaInicial(n)
        val primero = n.first()
        val sinEspacio = antes.isEmpty() || antes.last().isWhitespace() ||
            primero in ",.;:?!…)]»”" || antes.last() in "¿¡([«“"
        return if (sinEspacio) n else " $n"
    }

    private fun indiceLetra(t: String): Int = t.indexOfFirst { it.isLetter() }

    private fun mayusculaInicial(t: String): String {
        val i = indiceLetra(t)
        if (i < 0) return t
        return t.substring(0, i) + t[i].uppercaseChar() + t.substring(i + 1)
    }

    private fun minusculaInicial(t: String): String {
        val i = indiceLetra(t)
        if (i < 0 || !t[i].isUpperCase()) return t
        val siguiente = t.getOrNull(i + 1)
        // Siglas ("ONU") y la palabra "I" del inglés se dejan igual; "Y", "A", "O" sí pasan a minúscula.
        if (siguiente != null && siguiente.isUpperCase()) return t
        if (t[i] == 'I' && (siguiente == null || !siguiente.isLetter())) return t
        return t.substring(0, i) + t[i].lowercaseChar() + t.substring(i + 1)
    }
}
