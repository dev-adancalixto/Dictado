package app.dictado.motor

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Reúne las expresiones regulares del motor y las escribe en build/patrones-regex.txt.
 * Después, herramientas/regex_icu.py las compila con ICU, el motor de Android: algunas opciones
 * que funcionan en Java de escritorio, como (?U), hacen fallar la app en el teléfono.
 */
class PatronesRegexTest {
    private fun patrones(objeto: Any): List<String> = objeto.javaClass.declaredFields.flatMap { campo ->
        campo.isAccessible = true
        when (val valor = campo.get(objeto)) {
            is Regex -> listOf(valor.pattern)
            is List<*> -> valor.mapNotNull { ((it as? Pair<*, *>)?.first as? Regex)?.pattern }
            else -> emptyList()
        }
    }

    @Test fun exportaPatrones() {
        val todos = patrones(Limpiador) + patrones(Redaccion) + Redaccion.patronTermino("Adán").pattern
        assertTrue("se esperaban varias expresiones", todos.size > 15)
        val destino = File("build/patrones-regex.txt")
        destino.parentFile?.mkdirs()
        destino.writeText(todos.joinToString("\n") { it.replace("\n", "\\n") })
    }
}
