package io.github.zvulpi.glasschutz.dienst

import android.content.ComponentName
import android.content.Context
import android.net.VpnService
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import io.github.zvulpi.glasschutz.GlasSchutzApp
import io.github.zvulpi.glasschutz.Zustand
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** An: Tippen pausiert 5 Minuten. Pause: Tippen schützt wieder. Aus: Tippen schaltet ein. */
class Kachel : TileService() {
    private var job: Job? = null
    private val app get() = application as GlasSchutzApp

    override fun onStartListening() {
        job = CoroutineScope(Dispatchers.Main).launch {
            app.lage.collect { l ->
                qsTile?.apply {
                    state = if (l.zustand == Zustand.AN) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
                    label = "Glas Schutz"
                    subtitle = when (l.zustand) {
                        Zustand.AN -> "An"
                        Zustand.PAUSE -> "Pause bis ${Hinweise.uhrzeit(l.pauseBis)}"
                        else -> "Aus"
                    }
                    updateTile()
                }
            }
        }
    }

    override fun onStopListening() { job?.cancel() }

    override fun onClick() {
        when (app.lage.value.zustand) {
            Zustand.AN -> SchutzDienst.befehl(this, SchutzDienst.PAUSE)
            Zustand.PAUSE -> SchutzDienst.befehl(this, SchutzDienst.WEITER)
            else -> if (VpnService.prepare(this) == null) SchutzDienst.befehl(this, SchutzDienst.START)
                else startActivityAndCollapse(Hinweise.oeffnen(this, "start"))
        }
    }

    companion object { fun name(c: Context) = ComponentName(c, Kachel::class.java) }
}
