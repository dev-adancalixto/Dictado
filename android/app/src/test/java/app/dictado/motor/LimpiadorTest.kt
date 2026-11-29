package app.dictado.motor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LimpiadorTest {
    private val normal = OpcionesLimpieza()
    private val conComandos = OpcionesLimpieza(puntuacionHablada = true)

    @Test fun descartaAlucinacionesDeSilencio() {
        assertEquals("", Limpiador.limpiar(" Subtítulos realizados por la comunidad de Amara.org", normal))
        assertEquals("", Limpiador.limpiar("¡Gracias por ver el video!", normal))
        assertEquals("", Limpiador.limpiar("[Música]", normal))
        assertEquals("", Limpiador.limpiar("  ", normal))
    }

    @Test fun conservaTextoNormal() {
        assertEquals("Hola, ¿cómo estás?", Limpiador.limpiar(" Hola, ¿cómo estás?", normal))
        assertEquals("Gracias por venir a la reunión.", Limpiador.limpiar("Gracias por venir a la reunión.", normal))
    }

    @Test fun quitaMuletillasYRepeticiones() {
        assertEquals("Quiero decir que el proyecto va bien.", Limpiador.limpiar("Eh, quiero decir que el el proyecto, mmm, va bien.", normal))
        assertEquals("Bueno, entonces vamos.", Limpiador.limpiar("Este... bueno, entonces vamos.", normal))
        assertEquals("¿Vienes, eh?", Limpiador.limpiar("¿Vienes, eh?", normal))
    }

    @Test fun agregaSignosDeApertura() {
        assertEquals("¿Cómo estás? ¡Qué bien!", Limpiador.limpiar("Cómo estás? Qué bien!", normal))
        assertEquals("Hola. ¿Qué hora es?", Limpiador.limpiar("Hola. Qué hora es?", normal))
    }

    @Test fun puntoYAparteCreaParrafo() {
        assertEquals("Primera idea.\n\nSegunda idea.", Limpiador.limpiar("Primera idea punto y aparte segunda idea.", normal))
        assertEquals("Primera idea.\n\nSegunda idea.", Limpiador.limpiar("Primera idea. Nuevo párrafo. Segunda idea.", normal))
    }

    @Test fun comandosDePuntuacionHablados() {
        assertEquals("Compré pan, leche y huevos.", Limpiador.limpiar("Compré pan coma leche y huevos punto", conComandos))
        assertEquals("Dijo: “ya voy”.", Limpiador.limpiar("Dijo dos puntos abre comillas ya voy cierra comillas punto", conComandos))
        assertEquals("Desde mi punto de vista, está bien.", Limpiador.limpiar("Desde mi punto de vista, está bien.", conComandos))
        assertEquals("Llegó a las tres en punto.", Limpiador.limpiar("Llegó a las tres en punto.", conComandos))
    }

    @Test fun sinComandosHabladosNoTocaPalabras() {
        assertEquals("El paciente entró en coma.", Limpiador.limpiar("El paciente entró en coma.", normal))
    }

    @Test fun unirContinuaOEmpiezaOracion() {
        assertEquals("Hola.", Limpiador.unir("", "Hola."))
        assertEquals(" Luego seguimos.", Limpiador.unir("Hola.", "Luego seguimos."))
        assertEquals(" y luego seguimos.", Limpiador.unir("Fuimos al parque", "Y luego seguimos."))
        assertEquals(" ONU aprobó.", Limpiador.unir("La", "ONU aprobó."))
        assertEquals(", pero no.", Limpiador.unir("Sí", ", pero no."))
        assertEquals("Nuevo.", Limpiador.unir("Algo. ", "nuevo."))
        assertEquals("\n\nOtra idea.", Limpiador.unir("Una idea.", "\n\notra idea."))
        assertEquals("Hola.", Limpiador.unir("Texto\n", "hola."))
    }

    @Test fun normalizaEspacios() {
        assertEquals("Hola, mundo. Adiós.", Limpiador.normalizar("Hola ,mundo .Adiós."))
        assertTrue(Limpiador.normalizar("Son las 3.5 horas").contains("3.5"))
        assertTrue(Limpiador.normalizar("Visita google.com hoy").contains("google.com"))
    }
}
