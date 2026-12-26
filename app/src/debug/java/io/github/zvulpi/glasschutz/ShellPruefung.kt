package io.github.zvulpi.glasschutz

import io.github.zvulpi.glasschutz.rechte.NutzungsLeser
import io.github.zvulpi.glasschutz.rechte.ShellDienst

/** Ruft den Shizuku-Dienst direkt in einer ADB-Shell auf (gleiche Rechte wie Shizuku ohne Root). */
object ShellPruefung {
    @JvmStatic fun main(a: Array<String>) {
        val s = ShellDienst()
        if (a[0] == "nutzung") { val t = s.nutzung(a[1]); println(t); NutzungsLeser.lies(t).forEach { (p, z) -> println("GELESEN $p letzter=${z.letzter} hintergrund=${z.hintergrund}") } }
        else println("ENTZOGEN '${s.entziehe(a[1], a[2], 0)}'")
    }
}
