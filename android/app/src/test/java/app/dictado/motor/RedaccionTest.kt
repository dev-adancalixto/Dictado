package app.dictado.motor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RedaccionTest {

    @Test fun quitaIntroduccionesYComillas() {
        assertEquals("Hola Ana, llego a las 5.", Redaccion.limpiarSalida("Aquí tienes el mensaje:\n\n\"Hola Ana, llego a las 5.\""))
        assertEquals("Hola Ana.", Redaccion.limpiarSalida("Claro, aquí está el texto reescrito:\nHola Ana."))
        assertEquals("# Compras\n- pan", Redaccion.limpiarSalida("```markdown\n# Compras\n- pan\n```"))
        assertEquals("Texto.", Redaccion.limpiarSalida("Texto.\n\nEspero que te sirva."))
    }

    @Test fun conservaComillasInternas() {
        val t = "Me dijo \"ya voy\" y se fue."
        assertEquals(t, Redaccion.limpiarSalida(t))
        assertEquals("\"Uno\" y \"dos\"", Redaccion.limpiarSalida("\"Uno\" y \"dos\""))
    }

    @Test fun validaLongitudYEco() {
        assertTrue(Redaccion.esValida("hola que tal", "Hola, ¿qué tal?"))
        assertFalse(Redaccion.esValida("hola", ""))
        assertFalse(Redaccion.esValida("hola", "x".repeat(400)))
        assertFalse(Redaccion.esValida("hola", "Instrucción del modo: Correo"))
    }

    @Test fun promptIncluyeContextoSoloSiHay() {
        val sin = Redaccion.usuarioModo("Hazlo formal", "oye ven", "")
        assertFalse(sin.contains("antes del cursor"))
        val con = Redaccion.usuarioModo("Hazlo formal", "oye ven", "Estimado Juan:")
        assertTrue(con.contains("Estimado Juan:"))
        assertTrue(con.endsWith("Dictado:\noye ven"))
    }

    @Test fun maxFichasAcotado() {
        assertEquals(96, Redaccion.maxFichas(""))
        assertEquals(1200, Redaccion.maxFichas("x".repeat(10_000)))
    }

    @Test fun vocabularioReemplazaLoOido() {
        val terminos = listOf("Kubernetes" to "cuberneti", "Adán" to null, "GitHub" to "git hub")
        assertEquals(
            "Desplegamos en Kubernetes y Adán lo subió a GitHub.",
            Redaccion.aplicarVocabulario("Desplegamos en cuberneti y adán lo subió a git hub.", terminos),
        )
        // No toca palabras que sólo contienen el término.
        assertEquals("Adanes", Redaccion.aplicarVocabulario("Adanes", terminos))
    }

    @Test fun glosario() {
        assertEquals("", Redaccion.glosario(emptyList()))
        assertEquals("Glosario: Kubernetes, Adán.", Redaccion.glosario(listOf("Kubernetes", " Adán ", "Kubernetes")))
    }
}
