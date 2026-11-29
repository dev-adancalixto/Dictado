package app.dictado.motor

import android.os.Build
import java.io.File

/** Comprueba que el procesador tenga las instrucciones con las que se compiló el motor. */
object Cpu {
    val compatible: Boolean by lazy {
        if ("arm64-v8a" !in Build.SUPPORTED_ABIS) return@lazy false
        val rasgos = runCatching {
            File("/proc/cpuinfo").readLines()
                .filter { it.startsWith("Features", ignoreCase = true) }
                .flatMap { it.substringAfter(":").trim().split(Regex("\\s+")) }
                .toSet()
        }.getOrDefault(emptySet())
        // Si no se puede leer, se asume compatible (casi todos los teléfonos desde 2018 lo son).
        rasgos.isEmpty() || ("asimddp" in rasgos && ("fphp" in rasgos || "asimdhp" in rasgos))
    }

    /** Hilos para Whisper: los núcleos rápidos, sin pasarse para no calentar el teléfono. */
    val hilos: Int by lazy {
        val n = Runtime.getRuntime().availableProcessors()
        (n / 2).coerceIn(2, 4)
    }
}
