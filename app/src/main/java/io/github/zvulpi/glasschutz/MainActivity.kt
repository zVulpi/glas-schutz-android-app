package io.github.zvulpi.glasschutz

import android.Manifest
import android.app.StatusBarManager
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.VpnService
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.zvulpi.glasschutz.dienst.Hinweise
import io.github.zvulpi.glasschutz.dienst.Kachel
import io.github.zvulpi.glasschutz.dienst.SchutzDienst
import io.github.zvulpi.glasschutz.ui.AppThema
import io.github.zvulpi.glasschutz.ui.Oberflaeche
import io.github.zvulpi.glasschutz.ui.Ort
import kotlinx.coroutines.launch
import kotlin.concurrent.thread

class MainActivity : ComponentActivity() {
    private val app get() = application as GlasSchutzApp
    private val ziel = mutableStateOf<String?>(null)

    private val vpnFrage = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) starte()
    }
    private val hinweisFrage = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(b: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(b)
        window.isNavigationBarContrastEnforced = false
        thread { if (app.listen.filter.groesse == 0) runCatching { app.listen.lade() }; if (app.sicherheit.stand.value == null) runCatching { app.sicherheit.pruefe() } }
        if (b == null) uebernimm(intent)
        if (b == null && app.einstellungen.gewollt && !SchutzDienst.laeuft && VpnService.prepare(this) == null) starte()
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { app.aussehen.folge() } }
        setContent { AppThema(app) { Oberflaeche(app, ziel, ::schalte, ::kachelAnbieten) } }
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); uebernimm(i) }

    private fun uebernimm(i: Intent) {
        when (val z = i.getStringExtra("ziel")) { null -> Unit; "sicherheit" -> ziel.value = Ort.CHECK; "start" -> schalte(true); else -> ziel.value = z }
    }

    fun schalte(an: Boolean) {
        if (!an) return SchutzDienst.befehl(this, SchutzDienst.STOP)
        val frage = VpnService.prepare(this) ?: return starte()
        runCatching { vpnFrage.launch(frage) }.onFailure { Toast.makeText(this, "Android zeigt die VPN-Abfrage nicht an.", Toast.LENGTH_LONG).show() }
    }

    private fun starte() {
        Hinweise.weg(this, 2); Hinweise.weg(this, 3)
        app.einstellungen.pauseBis = 0
        SchutzDienst.befehl(this, SchutzDienst.START)
        if (!app.einstellungen.begruesst) { app.einstellungen.begruesst = true; hinweisFrage.launch(Manifest.permission.POST_NOTIFICATIONS) }
    }

    private fun kachelAnbieten() = getSystemService(StatusBarManager::class.java).requestAddTileService(
        Kachel.name(this), "Glas Schutz", Icon.createWithResource(this, R.drawable.zeichen), mainExecutor) {
        if (it == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) Toast.makeText(this, "Die Kachel ist schon da.", Toast.LENGTH_SHORT).show()
    }
}
