package io.github.zvulpi.glasschutz.ui

import android.content.Intent
import android.os.PowerManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.zvulpi.glasschutz.GlasSchutzApp
import io.github.zvulpi.glasschutz.Lage
import io.github.zvulpi.glasschutz.Zustand
import io.github.zvulpi.glasschutz.daten.AppZahl
import io.github.zvulpi.glasschutz.daten.Eintrag
import io.github.zvulpi.glasschutz.daten.UNBEKANNT
import io.github.zvulpi.glasschutz.dienst.Aufgaben
import io.github.zvulpi.glasschutz.dienst.Hinweise
import io.github.zvulpi.glasschutz.dienst.SchutzDienst
import io.github.zvulpi.glasschutz.kern.Dringlichkeit
import io.github.zvulpi.glasschutz.kern.Entscheider
import io.github.zvulpi.glasschutz.kern.Liste
import io.github.zvulpi.glasschutz.rechte.AppRecht
import io.github.zvulpi.glasschutz.rechte.Apps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.InetAddress

/** Zählt bei jedem Zurückkehren in die App hoch. */
@Composable
fun rueckkehr(): Int {
    var n by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { n++; onPauseOrDispose { } }
    return n
}

/** Lädt Daten im Hintergrund neu, wenn sich etwas ändert, aber höchstens etwa einmal pro Sekunde. */
@Composable
fun <E> laufend(app: GlasSchutzApp, start: E, vararg schluessel: Any?, lies: () -> E): State<E> {
    val puls by app.puls.collectAsStateWithLifecycle()
    val aktuell by rememberUpdatedState(puls)
    val leben = LocalLifecycleOwner.current.lifecycle
    return produceState(start, *schluessel) {
        leben.repeatOnLifecycle(Lifecycle.State.RESUMED) { // im Hintergrund steht alles still
            var letzter = -1
            while (true) {
                if (letzter != aktuell) { letzter = aktuell; withContext(Dispatchers.IO) { runCatching(lies).getOrNull() }?.let { value = it } }
                delay(1000)
            }
        }
    }
}

private class Heute(val zahl: Int, val top: List<AppZahl>)
class Hinweis(val titel: String, val text: String, val knopf: String? = null, val tu: () -> Unit = {})

@Composable
fun StartSeite(app: GlasSchutzApp, navi: Navi, schalte: (Boolean) -> Unit) {
    val l by app.lage.collectAsStateWithLifecycle()
    val heute by laufend(app, Heute(0, emptyList()), app.einstellungen.protokollAn) { Heute(app.protokoll.heute(), app.protokoll.topApps(5)) }
    val hinweis = hinweis(app, navi, l, schalte)
    Seite("Glas Schutz") {
        item(key = "held") { Held(app, l, schalte) }
        if (hinweis != null) item(key = "hinweis") {
            Karte(Modifier.animateItem()) {
                T(hinweis.titel, dicke = 600)
                T(hinweis.text, Modifier.padding(top = 4.dp), groesse = 15.sp, farbe = farben.leise)
                if (hinweis.knopf != null) Knopf(hinweis.knopf, Modifier.padding(top = 14.dp), tu = hinweis.tu)
            }
        }
        item(key = "heute") {
            Karte {
                T("Heute blockiert", groesse = 15.sp, dicke = 500, farbe = farben.leise)
                AnimatedContent(heute.zahl, transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(150)) }, label = "zahl") {
                    T("%,d".format(java.util.Locale.GERMANY, it), groesse = 46.sp, dicke = 600)
                }
                if (heute.top.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    val max = heute.top.maxOf { it.anzahl }
                    heute.top.forEach { a -> AppZeile(app, a, max) { navi.geh("app:${a.paket}") } }
                }
            }
        }
        item(key = "hilfe") {
            Karte(innen = 14.dp) { Zeile("Etwas geht nicht?", hinten = { Bildchen(Zeichen.PFEIL) }) { navi.geh(Ort.HILFE) } }
        }
    }
}

@Composable
private fun AppZeile(app: GlasSchutzApp, a: AppZahl, max: Int, tu: () -> Unit) {
    val breite by animateFloatAsState(a.anzahl / max.toFloat(), spring(1f, 120f), label = "balken")
    val f = farben
    Row(Modifier.fillMaxWidth().tippbar(tu = tu).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        AppBild(a.paket)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row {
                T(Apps.name(app, a.paket), Modifier.weight(1f), dicke = 500, zeilen = 1)
                T("%,d".format(java.util.Locale.GERMANY, a.anzahl), Modifier.padding(start = 8.dp), groesse = 15.sp, farbe = f.leise)
            }
            Spacer(Modifier.height(6.dp))
            Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(f.linie)) {
                Box(Modifier.fillMaxWidth(breite.coerceIn(0.02f, 1f)).fillMaxHeight().clip(CircleShape).background(f.akzent.copy(alpha = 0.7f)))
            }
        }
    }
}

@Composable
private fun Held(app: GlasSchutzApp, l: Lage, schalte: (Boolean) -> Unit) {
    val f = farben; val c = LocalContext.current
    val an = l.zustand == Zustand.AN; val pause = l.zustand == Zustand.PAUSE
    val kraft by animateFloatAsState(if (an) 1f else 0f, spring(0.7f, 90f), label = "kraft")
    val strich by animateColorAsState(if (an) f.text else f.leise, tween(500), label = "strich")
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.tippbar(Role.Switch, nachgeben = 0.94f) { if (pause) SchutzDienst.befehl(c, SchutzDienst.WEITER) else schalte(!an) }
            .semantics { contentDescription = "Schutz"; toggleableState = ToggleableState(an) }
            .graphicsLayer { val s = 0.95f + 0.05f * kraft; scaleX = s; scaleY = s }
            .size(188.dp)
            .then(if (f.matt != null) Modifier else Modifier.dropShadow(CircleShape, Shadow(36.dp, f.schatten, offset = DpOffset(0.dp, 14.dp))))
            .glas(f, CircleShape)
            .drawBehind {
                // Lichtkante oben links, die mit dem Einschalten heller wird
                if (f.matt == null) drawCircle(Brush.radialGradient(listOf(lerp(f.glasUnten, f.kanteOben, 0.75f * kraft), f.glasUnten.copy(alpha = 0f)),
                    center.copy(x = size.width * 0.32f, y = size.height * 0.24f), size.width * 0.62f))
            }, Alignment.Center) {
            Spacer(Modifier.size(84.dp).drawBehind {
                zeichne(Zeichen.SCHILD, strich, 1.3f)
                if (pause) zeichne(Zeichen.PAUSE, strich.copy(alpha = 1f - kraft.coerceIn(0f, 1f)), 1.3f)
                if (kraft > 0.02f) zeichne(Zeichen.HAKEN, strich, 1.3f, kraft.coerceIn(0f, 1f))
            })
        }
        Spacer(Modifier.height(22.dp))
        T(when (l.zustand) {
            Zustand.AN -> "Schutz ist an"
            Zustand.PAUSE -> "Pause bis ${Hinweise.uhrzeit(l.pauseBis)}"
            else -> "Schutz ist aus"
        }, groesse = 22.sp, dicke = 600)
        T(if (an) "${app.einstellungen.stufe.titel} · ${if (l.rueckfall) "DNS des Netzes" else app.einstellungen.anbieter.titel}" else if (pause) "Nichts wird gefiltert" else "Zum Einschalten tippen",
            groesse = 15.sp, farbe = f.leise)
        Spacer(Modifier.height(16.dp))
        if (an) Knopf("5 Min. Pause") { SchutzDienst.befehl(c, SchutzDienst.PAUSE) }
        else if (pause) Knopf("Weiter schützen", voll = true) { SchutzDienst.befehl(c, SchutzDienst.WEITER) }
    }
}

/** Höchstens ein Hinweis auf einmal, der wichtigste zuerst. */
@Composable
private fun hinweis(app: GlasSchutzApp, navi: Navi, l: Lage, schalte: (Boolean) -> Unit): Hinweis? {
    val c = LocalContext.current; val n = rueckkehr()
    val an = l.zustand == Zustand.AN
    val leben = LocalLifecycleOwner.current.lifecycle
    val kommtAn by produceState(true, an, l.anmeldeseite) {
        value = true
        leben.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (an) {
                delay(2500)
                value = withContext(Dispatchers.IO) { runCatching { InetAddress.getByName(Entscheider.PROBE).isAnyLocalAddress }.getOrDefault(false) }
                delay(if (value) 60_000 else 5_000)
            }
        }
    }
    val fremd by produceState(false, l.zustand, n) { value = withContext(Dispatchers.IO) { Aufgaben.fremdesVpn(c) } }
    val akkuFrei = remember(n) { c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName) }
    val pruefung by app.sicherheit.stand.collectAsStateWithLifecycle()
    val dringend = pruefung?.befunde?.filter { it.stufe == Dringlichkeit.DRINGEND }.orEmpty()
    return when {
        dringend.isNotEmpty() -> Hinweis(if (dringend.size == 1) "„${dringend[0].name}“ bald ansehen" else "${dringend.size} Apps bald ansehen", "Die App-Prüfung hat etwas Auffälliges gefunden.", "Ansehen") { navi.geh(Ort.CHECK) }
        l.sperre && l.zustand != Zustand.AUS -> Hinweis("Pause sperrt gerade das Internet", "In Android ist „Verbindungen ohne VPN blockieren“ an. Ausschalten, damit Pausen und Ausnahmen funktionieren.", "VPN-Einstellungen") { Wege.vpn(c) }
        l.zustand == Zustand.FEHLER -> Hinweis("Der Filter hat angehalten", "Dein Internet läuft normal weiter, nur ungefiltert.", "Neu starten") { schalte(true) }
        (l.zustand == Zustand.ANDERES_VPN || l.zustand == Zustand.AUS) && fremd ->
            Hinweis("Nur ein VPN gleichzeitig", "Android erlaubt nicht mehr. Solange das andere läuft, filtert Glas Schutz nicht. Wenn du es beendest, bekommst du eine Erinnerung.")
        l.zustand == Zustand.ANDERES_VPN -> Hinweis("Wieder einschalten?", "Android hat den Filter getrennt, zum Beispiel für ein anderes VPN.", "Einschalten") { schalte(true) }
        an && l.privatesDns != null -> Hinweis("„Privates DNS“ umgeht den Filter", "Android schickt alles direkt an ${l.privatesDns}. Stell „Privates DNS“ auf „Automatisch“ oder „Aus“. Verschlüsselt bleibt es trotzdem, das macht Glas Schutz.", "Öffnen") { Wege.netz(c) }
        an && l.anmeldeseite -> Hinweis("Dieses Netz wartet auf dich", "Öffne die Anmeldeseite über die Benachrichtigung von Android. Danach geht es verschlüsselt weiter.")
        an && l.rueckfall -> Hinweis("DNS gerade unverschlüsselt", "Dieses Netz lässt ${app.einstellungen.anbieter.titel} nicht durch. Tracker bleiben blockiert, aber der Netzbetreiber sieht die erlaubten Adressen. Das endet von selbst.")
        an && !kommtAn -> Hinweis("Anfragen kommen nicht an", "Etwas umgeht den Filter. Meist hilft es, ihn aus- und wieder einzuschalten.")
        an && !akkuFrei -> Hinweis("Damit es zuverlässig läuft", "Erlaube Glas Schutz, im Hintergrund zu bleiben. Sonst beendet HyperOS den Filter manchmal.", "Erlauben") { Wege.akku(c) }
        else -> null
    }
}

// ---- Etwas geht nicht? ----

private fun vorhin(t: Long): String {
    val m = (System.currentTimeMillis() - t) / 60_000
    return when { m < 1 -> "gerade eben"; m < 60 -> "vor $m Min."; m < 1440 -> "vor ${m / 60} Std."; m < 2880 -> "gestern"; else -> "vor ${m / 1440} Tagen" }
}
fun zeitText(t: Long) = vorhin(t)

fun erlaube(app: GlasSchutzApp, adresse: String, paket: String?) {
    val e = app.einstellungen
    e.regeln = (if (paket == null) e.regeln.filterNot { it.startsWith("$adresse|") }.toSet() else e.regeln) + "$adresse|${paket ?: "*"}"
    app.listen.ladeRegeln()
}

fun ausnehmen(app: GlasSchutzApp, paket: String, ja: Boolean) {
    val e = app.einstellungen
    e.ohneFilter = if (ja) e.ohneFilter + paket else e.ohneFilter - paket
    if (SchutzDienst.laeuft) SchutzDienst.befehl(app, SchutzDienst.NEU)
}

@Composable
fun HilfeSeite(app: GlasSchutzApp, navi: Navi) {
    val liste by laufend(app, emptyList<Eintrag>()) { app.protokoll.letzte(null) }
    Seite("Etwas geht nicht?", navi) {
        item(key = "wege") {
            Karte {
                T("Probiere zuerst 5 Minuten Pause. Geht es dann, tippe unten auf die Adresse, die zeitlich passt.", groesse = 15.sp, farbe = farben.leise)
                Spacer(Modifier.height(14.dp))
                Knopf("Eine App ganz ausnehmen") { navi.geh(Ort.APPS) }
            }
        }
        eintraege(app, liste, true)
    }
}

@Composable
fun AppSeite(app: GlasSchutzApp, navi: Navi, paket: String) {
    val liste by laufend(app, emptyList<Eintrag>(), paket) { app.protokoll.letzte(paket) }
    var aus by remember { mutableStateOf(paket in app.einstellungen.ohneFilter) }
    Seite(Apps.name(app, paket), navi) {
        if (paket == UNBEKANNT) item { Karte { T("Android nennt bei diesen Anfragen keine App.", groesse = 15.sp, farbe = farben.leise) } }
        else if (paket != "android") item(key = "aus") {
            Karte { Zeile("Ganz ausnehmen", "Die App läuft am Filter vorbei, ihre Tracker auch.", hinten = { Schalter(aus, "Ganz ausnehmen") { aus = it; ausnehmen(app, paket, it) } }) }
        }
        eintraege(app, liste, false)
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.eintraege(app: GlasSchutzApp, liste: List<Eintrag>, mitApp: Boolean) {
    if (liste.isEmpty()) item(key = "leer") {
        T(if (app.einstellungen.protokollAn) "Noch nichts blockiert." else "Das Protokoll ist ausgeschaltet.", Modifier.fillMaxWidth().padding(24.dp), farbe = farben.leise, mitte = true)
    }
    items(liste, { it.paket + "|" + it.adresse }) { e -> EintragKarte(app, e, mitApp) }
}

@Composable
private fun EintragKarte(app: GlasSchutzApp, e: Eintrag, mitApp: Boolean) {
    var offen by remember { mutableStateOf(false) }
    var stand by remember { mutableIntStateOf(0) }
    val frei = remember(stand) { app.einstellungen.ausnahmen().fuer(e.adresse)?.let { "*" in it || e.paket in it } == true }
    val name = Apps.name(app, e.paket)
    Karte(innen = 14.dp) {
        Zeile(e.adresse, (if (mitApp) "$name · " else "") + "${e.anzahl}× · ${vorhin(e.letzte)}", if (mitApp) ({ AppBild(e.paket) }) else null,
            { T(if (frei) "Erlaubt" else "Erlauben", groesse = 15.sp, dicke = 600, farbe = if (frei) farben.leise else farben.text) }) { if (!frei) offen = true }
    }
    Blatt(offen, { offen = false }) {
        T(e.adresse, groesse = 19.sp, dicke = 600)
        T((if (e.quelle == Liste.GEFAHR.titel) "Achtung: Diese Adresse steht auf einer Liste für Betrug und Schadsoftware. Erlaube sie nur, wenn du sie gut kennst. " else "Blockiert durch ${e.quelle}. ") + "Eine Freigabe wirkt nach spätestens 20 Sekunden, manche Apps brauchen einen Neustart.", Modifier.padding(top = 6.dp, bottom = 18.dp), groesse = 15.sp, farbe = farben.leise)
        if (e.paket != UNBEKANNT && e.paket != "android") {
            Knopf("Nur für $name", Modifier.fillMaxWidth(), voll = true) { erlaube(app, e.adresse, e.paket); offen = false; stand++ }
            Spacer(Modifier.height(10.dp))
        }
        Knopf("Überall erlauben", Modifier.fillMaxWidth()) { erlaube(app, e.adresse, null); offen = false; stand++ }
    }
}

@Composable
fun AppAuswahlSeite(app: GlasSchutzApp, navi: Navi) {
    var mitSystem by remember { mutableStateOf(false) }
    var aus by remember { mutableStateOf(app.einstellungen.ohneFilter) }
    val oben = remember { app.einstellungen.ohneFilter }
    val alle by produceState<List<AppRecht>?>(null) { value = withContext(Dispatchers.IO) { Apps.mitInternet(app).sortedByDescending { it.paket in oben } } }
    Seite("App ausnehmen", navi) {
        item(key = "text") { Karte {
            T("Ausgenommene Apps laufen am VPN vorbei. Ihre Anfragen laufen ungefiltert über das DNS des Netzes.", groesse = 15.sp, farbe = farben.leise)
            Zeile("System-Apps zeigen", hinten = { Schalter(mitSystem, "System-Apps zeigen") { mitSystem = it } })
        } }
        items(alle.orEmpty().filter { mitSystem || !it.system || it.paket in aus }, { it.paket }) { a ->
            Karte(innen = 12.dp) { Zeile(a.name, vorn = { AppBild(a.paket) }, hinten = {
                Schalter(a.paket in aus, a.name) { aus = if (it) aus + a.paket else aus - a.paket; ausnehmen(app, a.paket, it) }
            }) }
        }
    }
}

@Composable
fun AusnahmenSeite(app: GlasSchutzApp, navi: Navi) {
    var regeln by remember { mutableStateOf(app.einstellungen.regeln.sorted()) }
    var apps by remember { mutableStateOf(app.einstellungen.ohneFilter.sorted()) }
    Seite("Ausnahmen", navi) {
        item { Knopf("App hinzufügen") { navi.geh(Ort.APPS) } }
        if (regeln.isEmpty() && apps.isEmpty()) item { T("Keine Ausnahmen.", Modifier.fillMaxWidth().padding(24.dp), farbe = farben.leise, mitte = true) }
        items(apps, { "a$it" }) { p ->
            Karte(Modifier.animateItem(), 14.dp) { Zeile(Apps.name(app, p), "Ganz ausgenommen", { AppBild(p) }, { Weg { ausnehmen(app, p, false); apps = apps - p } }) }
        }
        items(regeln, { it }) { r ->
            val p = r.substringAfter('|')
            Karte(Modifier.animateItem(), 14.dp) { Zeile(r.substringBefore('|'), if (p == "*") "Überall erlaubt" else "Erlaubt für ${Apps.name(app, p)}", hinten = {
                Weg { app.einstellungen.regeln -= r; app.listen.ladeRegeln(); regeln = regeln - r }
            }) }
        }
    }
}

@Composable
private fun Weg(tu: () -> Unit) = Box(Modifier.tippbar(tu = tu).heightIn(min = 48.dp).padding(start = 8.dp), Alignment.Center) { T("Entfernen", groesse = 15.sp, dicke = 600) }
