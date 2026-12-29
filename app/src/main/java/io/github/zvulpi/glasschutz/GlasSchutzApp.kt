package io.github.zvulpi.glasschutz

import android.app.Application
import io.github.zvulpi.glasschutz.daten.Aussehen
import io.github.zvulpi.glasschutz.daten.Einstellungen
import io.github.zvulpi.glasschutz.daten.Listen
import io.github.zvulpi.glasschutz.daten.Protokoll
import io.github.zvulpi.glasschutz.daten.Sicherheit
import io.github.zvulpi.glasschutz.dienst.Aufgaben
import io.github.zvulpi.glasschutz.dienst.Hinweise
import io.github.zvulpi.glasschutz.dienst.StatusProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

enum class Zustand { AUS, AN, PAUSE, ANDERES_VPN, FEHLER }

/** Was die App gerade tut. [privatesDns] ist der Name des eingestellten Anbieters, falls er den Filter umgeht. */
data class Lage(
    val zustand: Zustand = Zustand.AUS,
    val pauseBis: Long = 0,
    val rueckfall: Boolean = false,
    val anmeldeseite: Boolean = false,
    val sperre: Boolean = false,
    val privatesDns: String? = null,
)

class GlasSchutzApp : Application() {
    val einstellungen by lazy { Einstellungen(this) }
    val protokoll by lazy { Protokoll(this, einstellungen) }
    val listen by lazy { Listen(this, einstellungen) }
    val sicherheit by lazy { Sicherheit(this, einstellungen) }
    val aussehen by lazy { Aussehen(this, einstellungen) }
    val lage = MutableStateFlow(Lage())
    /** Zählt hoch, wenn etwas Neues blockiert wurde. Die Oberfläche liest dann nach. */
    val puls = MutableStateFlow(0)

    override fun onCreate() {
        super.onCreate()
        app = this
        protokoll.beiAenderung = { puls.update { it + 1 }; StatusProvider.melde(this) }
        Hinweise.kanaele(this)
        Aufgaben.plane(this)
        sicherheit.beobachte()
    }

    fun setzeLage(f: (Lage) -> Lage) {
        val alt = lage.value
        lage.update(f)
        val neu = lage.value
        if (alt.zustand != neu.zustand || alt.pauseBis != neu.pauseBis) StatusProvider.melde(this)
    }

    companion object { lateinit var app: GlasSchutzApp; private set }
}
