package io.github.zvulpi.glasschutz.daten

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

enum class Flaeche(val titel: String) { LAUNCHER("Wie Launcher"), GLAS("Glas"), MATT("Matt") }

/** Was der Launcher „Glas“ gerade zeigt. [farbe] ist seine deckende Farbe für matte Flächen. */
data class Vorgabe(val matt: Boolean, val hell: Boolean, val farbe: Int?)

/** Liest das Aussehen des Launchers. Fehlt er oder ist er zu alt, bleibt die App bei ihrem eigenen. */
class Aussehen(private val c: Context, private val e: Einstellungen) {
    val flaeche = MutableStateFlow(e.flaeche)
    /** Startet mit dem zuletzt gelesenen Stand, damit beim Öffnen nichts umspringt. */
    val vorgabe = MutableStateFlow(e.vorgabe)

    fun waehle(f: Flaeche) { e.flaeche = f; flaeche.value = f }

    /** Läuft, solange die App sichtbar ist: einmal lesen, danach bei jeder Meldung des Launchers. */
    suspend fun folge() {
        val anstoss = Channel<Unit>(Channel.CONFLATED).apply { trySend(Unit) }
        val beobachter = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selbst: Boolean) { anstoss.trySend(Unit) }
        }
        withContext(Dispatchers.IO) { runCatching { if (vomLauncher()) c.contentResolver.registerContentObserver(ADRESSE, true, beobachter) } }
        try { for (x in anstoss) withContext(Dispatchers.IO) { aktualisiere() } }
        finally { runCatching { c.contentResolver.unregisterContentObserver(beobachter) } }
    }

    fun aktualisiere() {
        // Stürzt der Launcher gerade ab, bleibt der letzte Stand, statt kurz umzuspringen
        val neu = runCatching { lies() }.getOrElse { Log.i("GlasSchutz", "Aussehen: ${it.javaClass.simpleName}"); return }
        if (neu != vorgabe.value) { e.vorgabe = neu; vorgabe.value = neu }
    }

    /** Nur der Launcher selbst zählt, nicht eine App, die sich dieselbe Adresse nimmt. */
    private fun vomLauncher() = c.packageManager.resolveContentProvider(ADRESSE.authority!!, 0)?.packageName == LAUNCHER

    private fun lies(): Vorgabe? {
        if (!vomLauncher()) return null
        // „unstable“: Stürzt der Launcher dabei ab, beendet Android nicht auch noch diese App und damit den Filter.
        return c.contentResolver.acquireUnstableContentProviderClient(ADRESSE)?.use { deute(it.call("aussehen", null, null)) }
    }

    companion object {
        const val LAUNCHER = "io.github.zvulpi.glas"
        val ADRESSE: Uri = Uri.parse("content://io.github.zvulpi.glas.aussehen")

        fun deute(b: Bundle?): Vorgabe? {
            if (b == null || !b.getBoolean("ok") || !b.containsKey("matt") || !b.containsKey("hell")) return null
            return Vorgabe(b.getBoolean("matt"), b.getBoolean("hell"), if (b.containsKey("mattfarbe")) b.getInt("mattfarbe") or (0xFF shl 24) else null)
        }
    }
}
