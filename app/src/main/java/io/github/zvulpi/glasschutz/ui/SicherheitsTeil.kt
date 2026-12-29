package io.github.zvulpi.glasschutz.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.zvulpi.glasschutz.GlasSchutzApp
import io.github.zvulpi.glasschutz.daten.Sicherheit
import io.github.zvulpi.glasschutz.kern.Befund
import io.github.zvulpi.glasschutz.kern.Dringlichkeit
import io.github.zvulpi.glasschutz.rechte.Ampel
import io.github.zvulpi.glasschutz.rechte.HandyCheck
import io.github.zvulpi.glasschutz.rechte.HandyPunkt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val ROT = Color(0xFFC2473D)
private val GELB = Color(0xFFC08A1E)

/** Ruhiges Zeichen statt greller Ampel. Die Form sagt dasselbe wie die Farbe. */
@Composable
private fun AmpelZeichen(a: Ampel, dringend: Boolean = false) {
    val f = farben
    val name = when (a) { Ampel.GUT -> "In Ordnung"; Ampel.HINWEIS -> "Hinweis"; Ampel.ANSEHEN -> if (dringend) "Bald ansehen" else "Ansehen"; Ampel.SELBST -> "Selbst nachsehen" }
    Spacer(Modifier.size(28.dp).semantics { contentDescription = name }.drawBehind {
        val r = size.minDimension / 2; val d = 2.dp.toPx()
        fun ausruf(c: Color) { drawLine(c, center.copy(y = r * 0.55f), center.copy(y = r * 1.12f), d, StrokeCap.Round); drawCircle(c, d * 0.65f, Offset(center.x, r * 1.45f)) }
        when (a) {
            Ampel.GUT -> { drawCircle(f.leise.copy(alpha = 0.45f), r - d / 2, style = Stroke(1.5.dp.toPx())); zeichne(Zeichen.HAKEN, f.text, 2f) }
            Ampel.HINWEIS -> { drawCircle(f.leise.copy(alpha = 0.45f), r - d / 2, style = Stroke(1.5.dp.toPx())); ausruf(f.text) }
            Ampel.ANSEHEN -> { drawCircle(if (dringend) ROT else GELB); ausruf(Color.White) }
            Ampel.SELBST -> { drawCircle(f.leise.copy(alpha = 0.45f), r - d / 2, style = Stroke(1.5.dp.toPx())); listOf(-0.4f, 0f, 0.4f).forEach { drawCircle(f.leise, d * 0.7f, center.copy(x = center.x + r * it)) } }
        }
    })
}

class SicherheitsBild(val ergebnis: Sicherheit.Ergebnis?, val handy: List<HandyPunkt>?, val laeuft: Boolean, val frei: Int, val pruefe: () -> Unit, val zurueck: () -> Unit, val waehle: (Befund) -> Unit)

@Composable
fun sicherheitsBild(app: GlasSchutzApp): SicherheitsBild {
    val c = LocalContext.current; val n = rueckkehr(); val bereich = rememberCoroutineScope()
    val erg by app.sicherheit.stand.collectAsStateWithLifecycle()
    var laeuft by remember { mutableStateOf(false) }
    var gewaehlt by remember { mutableStateOf<Befund?>(null) }
    fun los(tu: () -> Unit) { if (!laeuft) { laeuft = true; bereich.launch { withContext(Dispatchers.IO) { runCatching(tu) }; laeuft = false } } }
    // Beim Zurückkommen, etwa aus den Einstellungen oder nach dem Deinstallieren, neu nachsehen
    LaunchedEffect(n) { los { app.sicherheit.pruefe() } }
    val handy by produceState<List<HandyPunkt>?>(null, n) { value = withContext(Dispatchers.IO) { runCatching { HandyCheck.lies(c) }.getOrDefault(emptyList()) } }

    Blatt(gewaehlt != null, { gewaehlt = null }) {
        val b = gewaehlt ?: return@Blatt
        Row(verticalAlignment = Alignment.CenterVertically) { AppBild(b.paket, 46.dp); Spacer(Modifier.width(14.dp)); Column { T(b.name, groesse = 20.sp, dicke = 600, zeilen = 2); T(b.paket, groesse = 13.sp, farbe = farben.leise, zeilen = 1) } }
        T(b.grund + if (b.ueberwachung && b.stufe == Dringlichkeit.DRINGEND) "\n\nWer sie eingerichtet hat, kann merken, dass sie weg ist. Fühlst du dich bedroht, hol dir zuerst Hilfe, zum Beispiel bei einer Beratungsstelle oder der Polizei."
            else if (b.stufe == Dringlichkeit.DRINGEND) "\n\nWenn du sie nicht kennst, entferne sie. Sicher beweisen lässt sich das von außen nicht." else "",
            Modifier.padding(vertical = 16.dp), groesse = 15.sp, farbe = farben.leise)
        if (!b.system) {
            Knopf(if (b.verwaltet) "Zuerst Geräteverwaltung ausschalten" else "Deinstallieren", Modifier.fillMaxWidth(), voll = b.stufe == Dringlichkeit.DRINGEND) {
                gewaehlt = null; if (b.verwaltet) Wege.verwaltung(c) else Wege.deinstalliere(c, b.paket)
            }
            Spacer(Modifier.height(10.dp))
        }
        Knopf("Rechte öffnen", Modifier.fillMaxWidth()) { gewaehlt = null; Wege.appRechte(c, b.paket) }
        Spacer(Modifier.height(10.dp))
        Knopf("Ist in Ordnung", Modifier.fillMaxWidth()) { gewaehlt = null; los { app.sicherheit.inOrdnung(b) } }
    }
    return SicherheitsBild(erg, handy, laeuft, remember(erg) { app.einstellungen.appsInOrdnung.size }, { los { app.sicherheit.pruefe() } }, { los { app.sicherheit.wiederPruefen() } }) { gewaehlt = it }
}

fun LazyListScope.sicherheit(b: SicherheitsBild) {
    val e = b.ergebnis
    item(key = "apps") { Karte {
        T(when { e == null -> "Apps werden geprüft …"; e.befunde.isEmpty() -> "Nichts Auffälliges gefunden"; e.befunde.size == 1 -> "Eine App ansehen"; else -> "${e.befunde.size} Apps ansehen" }, groesse = 20.sp, dicke = 600)
        T(if (e == null) "Alles bleibt auf dem Handy." else "${e.geprueft} Apps geprüft, ${zeitText(e.zeit)}. Neue Apps prüft Glas Schutz von selbst.", Modifier.padding(top = 4.dp, bottom = 14.dp), groesse = 15.sp, farbe = farben.leise)
        Knopf(if (b.laeuft) "Prüft …" else "Jetzt prüfen", tu = b.pruefe)
    } }
    items(e?.befunde.orEmpty(), { "b" + it.paket }) { f ->
        Karte(Modifier.animateItem(), 14.dp) { Zeile(f.name, f.grund, { AppBild(f.paket) }, { AmpelZeichen(Ampel.ANSEHEN, f.stufe == Dringlichkeit.DRINGEND) }, zeilenUnter = 8) { b.waehle(f) } }
    }
    if (!b.handy.isNullOrEmpty()) item(key = "handy") { Karte {
        val c = LocalContext.current
        T("Dein Handy", dicke = 600); Spacer(Modifier.height(6.dp))
        b.handy.forEachIndexed { i, p -> if (i > 0) Strich(); Zeile(p.titel, p.text, hinten = { AmpelZeichen(p.ampel) }, zeilenUnter = 5) { p.oeffne(c) } }
    } }
    if (e != null && e.fremde.isNotEmpty()) item(key = "fremde") { Karte {
        var offen by remember { mutableStateOf(false) }; val c = LocalContext.current
        Zeile("Nicht aus einem bekannten Store", "${e.fremde.size} ${if (e.fremde.size == 1) "App" else "Apps"}, sonst unauffällig", hinten = { T(if (offen) "Weniger" else "Zeigen", groesse = 15.sp, dicke = 600) }) { offen = !offen }
        if (offen) e.fremde.forEach { a -> Strich(); Zeile(a.name, a.paket, { AppBild(a.paket) }, { Bildchen(Zeichen.PFEIL) }) { Wege.appRechte(c, a.paket) } }
    } }
    if (b.frei > 0) item(key = "frei") { Karte(innen = 14.dp) { Zeile("Von dir freigegeben", if (b.frei == 1) "Eine App" else "${b.frei} Apps", hinten = { T("Wieder prüfen", groesse = 15.sp, dicke = 600) }, tu = b.zurueck) } }
    item(key = "grenze") {
        T("Glas Schutz sieht Apps nur von außen, nie hinein. Es ergänzt Play Protect und ersetzt es nicht.", Modifier.padding(6.dp), groesse = 14.sp, farbe = farben.leise)
    }
}
