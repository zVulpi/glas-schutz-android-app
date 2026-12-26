package io.github.zvulpi.glasschutz.daten

import android.content.Context
import android.util.Log
import io.github.zvulpi.glasschutz.kern.AdressMenge
import io.github.zvulpi.glasschutz.kern.Filter
import io.github.zvulpi.glasschutz.kern.Liste
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

/** Mitgelieferte und aktualisierte Filterlisten. */
class Listen(private val c: Context, private val e: Einstellungen) {
    private val ordner = File(c.filesDir, "listen").apply { mkdirs() }
    private val frei by lazy { c.assets.open("listen/frei.txt").bufferedReader().readText() }
    private val laden = Any()
    @Volatile var filter: Filter = Filter.LEER; private set

    private fun datei(l: Liste) = File(ordner, "${l.datei}.werte")

    private fun menge(l: Liste): AdressMenge = AdressMenge.lade(datei(l))
        ?: AdressMenge.ausText(GZIPInputStream(c.assets.open("listen/${l.datei}.bin"))).also { runCatching { it.speichere(datei(l)) } }

    /** Baut den Filter neu. Beim ersten Mal werden die mitgelieferten Listen umgewandelt. */
    @Synchronized
    fun lade() { filter = Filter(e.stufe.listen.map { it to menge(it) }, Filter.leseFrei(frei, e.stufe), e.ausnahmen()) }

    /** Nur die Ausnahmen neu lesen, ohne die Listen anzufassen. */
    fun ladeRegeln() { filter = filter.mit(e.ausnahmen()) }

    enum class Ergebnis { NEU, UNVERAENDERT, FEHLER }

    /** Holt die Listen der gewählten Stufe. Übertragen wird nichts außer dem Abruf selbst. */
    fun aktualisiere(k: OkHttpClient = klient, adresse: (Liste) -> String = { it.adresse }): Ergebnis = synchronized(laden) {
        e.letzterVersuch = System.currentTimeMillis()
        var ergebnis = Ergebnis.UNVERAENDERT
        for (l in e.stufe.listen) {
            val marke = "etag.${l.datei}"
            try {
                val r = Request.Builder().url(adresse(l)).header("user-agent", "GlasSchutz")
                e.p.getString(marke, null)?.let { r.header("if-none-match", it) }
                k.newCall(r.build()).execute().use { a ->
                    if (a.code == 304) return@use
                    check(a.code == 200) { "HTTP ${a.code}" }
                    val neu = AdressMenge.ausText(Begrenzt(a.body.byteStream(), 25_000_000))
                    val alt = menge(l)
                    // Eine kaputte oder halbe Liste darf die gute nicht ersetzen.
                    check(neu.groesse >= l.mindestens && neu.groesse >= alt.groesse / 2) { "nur ${neu.groesse} Einträge" }
                    neu.speichere(datei(l))
                    e.p.edit().putString(marke, a.header("etag")).apply()
                    if (ergebnis != Ergebnis.FEHLER) ergebnis = Ergebnis.NEU
                }
            } catch (x: Exception) {
                Log.w("GlasSchutz", "Liste ${l.datei}: ${x.message}")
                ergebnis = Ergebnis.FEHLER
            }
        }
        if (ergebnis != Ergebnis.FEHLER) e.letzteListe = System.currentTimeMillis()
        lade()
        ergebnis
    }

    private class Begrenzt(private val i: InputStream, private var rest: Int) : InputStream() {
        override fun read(): Int = i.read().also { if (it >= 0) zaehle(1) }
        override fun read(b: ByteArray, o: Int, l: Int): Int = i.read(b, o, l).also { if (it > 0) zaehle(it) }
        private fun zaehle(n: Int) { rest -= n; check(rest >= 0) { "zu groß" } }
        override fun close() = i.close()
    }

    companion object {
        private val klient by lazy { OkHttpClient.Builder().callTimeout(90, TimeUnit.SECONDS).build() }
    }
}
