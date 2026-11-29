package app.dictado.motor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

class SegmentadorTest {
    private val f = Segmentador.FRECUENCIA

    private fun voz(ms: Int, amplitud: Double = 0.3) =
        ShortArray(f * ms / 1000) { i -> (sin(2 * PI * 220 * i / f) * amplitud * 32767).toInt().toShort() }

    /** Voz con sílabas: tono de 200 ms y 80 ms casi en silencio, como el habla real. */
    private fun habla(ms: Int, amplitud: Double = 0.3) = ShortArray(f * ms / 1000) { i ->
        val enSilaba = (i * 1000 / f) % 280 < 200
        (sin(2 * PI * 220 * i / f) * (if (enSilaba) amplitud else 0.002) * 32767).toInt().toShort()
    }

    private fun ruido(ms: Int, amplitud: Double = 0.002, semilla: Int = 1): ShortArray {
        val r = Random(semilla)
        return ShortArray(f * ms / 1000) { ((r.nextDouble() * 2 - 1) * amplitud * 32767).toInt().toShort() }
    }

    @Test fun cortaEnCadaPausa() {
        val tramos = mutableListOf<FloatArray>()
        val s = Segmentador(pausaMs = 800) { tramos += it }
        s.alimentar(ruido(1000))
        s.alimentar(voz(1500))
        s.alimentar(ruido(1200))
        s.alimentar(voz(2000))
        s.alimentar(ruido(1200))
        assertEquals(2, tramos.size)
        // Cada tramo incluye la voz más un margen corto antes y después.
        val segundos = tramos.map { it.size.toDouble() / f }
        assertTrue("$segundos", segundos[0] in 1.5..2.3)
        assertTrue("$segundos", segundos[1] in 2.0..2.8)
    }

    @Test fun pausaCortaNoCorta() {
        val tramos = mutableListOf<FloatArray>()
        val s = Segmentador(pausaMs = 900) { tramos += it }
        s.alimentar(ruido(500))
        s.alimentar(voz(1000))
        s.alimentar(ruido(400))
        s.alimentar(voz(1000))
        s.alimentar(ruido(1500))
        assertEquals(1, tramos.size)
    }

    @Test fun ignoraChasquidosYSilencio() {
        val tramos = mutableListOf<FloatArray>()
        val s = Segmentador { tramos += it }
        s.alimentar(ruido(3000))
        s.alimentar(voz(120))
        s.alimentar(ruido(2000))
        assertEquals(0, tramos.size)
    }

    @Test fun seAdaptaARuidoDeCoche() {
        val tramos = mutableListOf<FloatArray>()
        val s = Segmentador(pausaMs = 800) { tramos += it }
        s.alimentar(ruido(4000, amplitud = 0.03, semilla = 2))
        s.alimentar(voz(1500, amplitud = 0.25))
        s.alimentar(ruido(1500, amplitud = 0.03, semilla = 3))
        assertEquals(1, tramos.size)
    }

    @Test fun vaciarEntregaLoUltimo() {
        val tramos = mutableListOf<FloatArray>()
        val s = Segmentador { tramos += it }
        s.alimentar(ruido(500))
        s.alimentar(voz(1000))
        s.vaciar()
        assertEquals(1, tramos.size)
    }

    @Test fun cortaTramosMuyLargos() {
        val tramos = mutableListOf<FloatArray>()
        val s = Segmentador(maxSegundos = 5) { tramos += it }
        s.alimentar(ruido(1000))
        s.alimentar(habla(12_000))
        s.vaciar()
        assertEquals(3, tramos.size)
        assertEquals(12.0, tramos.sumOf { it.size }.toDouble() / f, 0.5)
    }

    @Test fun detectaVozAunqueEmpieceHablando() {
        val tramos = mutableListOf<FloatArray>()
        val s = Segmentador(pausaMs = 800) { tramos += it }
        s.alimentar(habla(3000))
        s.alimentar(ruido(1200))
        assertEquals(1, tramos.size)
        assertTrue(tramos[0].size.toDouble() / f > 2.0)
    }

    @Test fun detectaVozMuyBaja() {
        // Micrófonos de reconocimiento sin ganancia: la voz llega con amplitud de 0,008 (antes no se detectaba).
        val tramos = mutableListOf<FloatArray>()
        val s = Segmentador(pausaMs = 800) { tramos += it }
        s.alimentar(ruido(1000, amplitud = 0.0005))
        s.alimentar(habla(2000, amplitud = 0.008))
        s.alimentar(ruido(1200, amplitud = 0.0005, semilla = 4))
        assertEquals(1, tramos.size)
    }
}
