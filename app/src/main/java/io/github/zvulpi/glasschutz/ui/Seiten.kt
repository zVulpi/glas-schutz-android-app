package io.github.zvulpi.glasschutz.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zvulpi.glasschutz.BuildConfig
import io.github.zvulpi.glasschutz.GlasSchutzApp
import io.github.zvulpi.glasschutz.daten.Flaeche
import io.github.zvulpi.glasschutz.dienst.Aufgaben
import io.github.zvulpi.glasschutz.dienst.SchutzDienst
import io.github.zvulpi.glasschutz.kern.Anbieter
import io.github.zvulpi.glasschutz.kern.Stufe
import io.github.zvulpi.glasschutz.rechte.AppRecht
import io.github.zvulpi.glasschutz.rechte.Apps
import io.github.zvulpi.glasschutz.rechte.Nutzung
import io.github.zvulpi.glasschutz.rechte.Recht
import io.github.zvulpi.glasschutz.rechte.Zugriff
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.text.DateFormat
import java.util.Date

// ---- Mikrofon, Kamera, Standort ----

@Composable
fun RechteSeite(app: GlasSchutzApp) {
    val c = LocalContext.current; val bereich = rememberCoroutineScope()
    var recht by rememberSaveable { mutableStateOf(Recht.MIKROFON) }
    var mitSystem by rememberSaveable { mutableStateOf(false) }
    var stand by remember { mutableIntStateOf(0) }
    val n = rueckkehr()
    DisposableEffect(Unit) {
        val da = Shizuku.OnBinderReceivedListener { stand++ }; val weg = Shizuku.OnBinderDeadListener { stand++ }
        val antwort = Shizuku.OnRequestPermissionResultListener { _, _ -> stand++ }
        runCatching { Shizuku.addBinderReceivedListener(da); Shizuku.addBinderDeadListener(weg); Shizuku.addRequestPermissionResultListener(antwort) }
        onDispose { runCatching { Shizuku.removeBinderReceivedListener(da); Shizuku.removeBinderDeadListener(weg); Shizuku.removeRequestPermissionResultListener(antwort) } }
    }
    val shizuku = remember(stand, n) { Nutzung.stand(c) }
    val apps by produceState<Pair<Recht, List<AppRecht>>?>(null, recht, stand, n) { val r = recht; value = r to withContext(Dispatchers.IO) { Apps.mitRecht(app, r) } }
    val zugriffe by produceState<Pair<Recht, Map<String, Zugriff>?>?>(null, recht, shizuku, stand, n) {
        val r = recht; value = r to if (shizuku == Nutzung.Stand.BEREIT) Nutzung.lies(app, r) else null
    }
    val z = zugriffe?.takeIf { it.first == recht }?.second
    var gewaehlt by remember { mutableStateOf<AppRecht?>(null) }
    var frage by remember { mutableStateOf(false) }
    var meldung by remember { mutableStateOf<String?>(null) }

    Seite("Rechte") {
        item(key = "wahl") { Auswahl(Recht.entries, recht, { it.titel }) { recht = it } }
        if (shizuku != Nutzung.Stand.BEREIT) item(key = "shizuku") {
            Karte {
                T("Mit Shizuku siehst du mehr", dicke = 600)
                T("Wann eine App zuletzt zugegriffen hat. Und du kannst Rechte direkt hier entziehen.", Modifier.padding(top = 4.dp, bottom = 14.dp), groesse = 15.sp, farbe = farben.leise)
                Knopf(when (shizuku) { Nutzung.Stand.FRAGEN -> "Verbinden"; Nutzung.Stand.GESTOPPT -> "Shizuku starten"; else -> "Shizuku ansehen" }) {
                    if (shizuku == Nutzung.Stand.FRAGEN) Nutzung.frage() else Wege.shizuku(c)
                }
            }
        }
        val liste = apps?.takeIf { it.first == recht }?.second?.filter { mitSystem || !it.system }?.sortedByDescending { z?.get(it.paket)?.letzter ?: 0 }
        if (liste != null) item(key = "zahl") {
            T(if (liste.isEmpty()) "Keine App darf das." else "${liste.size} ${if (liste.size == 1) "App darf" else "Apps dürfen"} das", Modifier.padding(horizontal = 6.dp), groesse = 15.sp, farbe = farben.leise)
        }
        items(liste.orEmpty(), { it.paket }) { a ->
            val zu = z?.get(a.paket)
            val text = listOfNotNull(a.zusatz, when {
                z == null -> null
                zu == null -> "kein Zugriff bekannt"
                recht == Recht.MIKROFON && zu.hintergrund > 0 -> "zuletzt ${zeitText(zu.letzter)}, unsichtbar ${zeitText(zu.hintergrund)}"
                else -> "zuletzt ${zeitText(zu.letzter)}"
            }).joinToString(" · ").ifEmpty { null }
            Karte(Modifier.animateItem(), 12.dp) { Zeile(a.name, text, { AppBild(a.paket) }, { Bildchen(Zeichen.PFEIL) }) { meldung = null; frage = false; gewaehlt = a } }
        }
        item(key = "system") { Karte(innen = 14.dp) {
            Zeile("System-Apps zeigen", hinten = { Schalter(mitSystem, "System-Apps zeigen") { mitSystem = it } })
            if (shizuku == Nutzung.Stand.BEREIT) {
                var an by remember { mutableStateOf(app.einstellungen.micHinweis) }
                Strich()
                Zeile("Mikrofon-Hinweis", "Wenn eine App es benutzt hat, ohne sichtbar zu sein, z. B. bei einem Anruf im Hintergrund. Prüfung alle 6 Stunden.", zeilenUnter = 5,
                    hinten = { Schalter(an, "Mikrofon-Hinweis") { an = it; app.einstellungen.micHinweis = it } })
            }
        } }
    }

    Blatt(gewaehlt != null, { gewaehlt = null }) {
        val a = gewaehlt ?: return@Blatt
        Row(verticalAlignment = Alignment.CenterVertically) { AppBild(a.paket, 46.dp); Spacer(Modifier.width(14.dp)); T(a.name, groesse = 20.sp, dicke = 600) }
        T(meldung ?: if (frage) "${recht.titel} für ${a.name} entziehen? Die App wird dabei beendet und kann später wieder fragen."
            else if (a.system) "Das ist eine System-App. Ohne dieses Recht können Funktionen des Handys ausfallen." else "Ändern kannst du das jederzeit.",
            Modifier.padding(vertical = 16.dp), groesse = 15.sp, farbe = farben.leise)
        if (shizuku == Nutzung.Stand.BEREIT && meldung == null) {
            Knopf(if (frage) "Ja, entziehen" else "${recht.titel} entziehen", Modifier.fillMaxWidth(), voll = frage) {
                if (!frage) frage = true
                else bereich.launch { val m = Nutzung.entziehe(app, a.paket, recht); if (m == null) { gewaehlt = null; stand++ } else meldung = m }
            }
            Spacer(Modifier.height(10.dp))
        }
        Knopf(if (frage && meldung == null) "Abbrechen" else "In Android öffnen", Modifier.fillMaxWidth(), voll = !frage || meldung != null) {
            if (frage && meldung == null) frage = false else { gewaehlt = null; Wege.appRechte(c, a.paket) }
        }
    }
}

// ---- Privatsphäre-Check ----

private class Punkt(val id: String, val titel: String, val text: String, val oeffne: (android.content.Context, Navi) -> Unit)

private val punkte = listOf(
    Punkt("id", "Werbe-ID löschen", "Auf der Seite „Werbe-ID löschen“ wählen.") { c, _ -> Wege.werbeId(c) },
    Punkt("google", "Google: personalisierte Werbung aus", "Im Browser anmelden und oben ausschalten.") { c, _ -> Wege.google(c) },
    Punkt("aktiv", "Google: Aktivitäten pausieren", "Web- & App-Aktivitäten sowie den YouTube-Verlauf.") { c, _ -> Wege.googleAktivitaet(c) },
    Punkt("tiktok", "TikTok: personalisierte Werbung aus", "Profil, Menü, „Einstellungen und Datenschutz“, dann „Anzeigen“. Auch die Daten von außerhalb TikToks abschalten.") { c, _ -> Wege.tiktok(c) },
    Punkt("insta", "Instagram: Werbepräferenzen", "In der Kontenübersicht die Nutzung von Aktivitäten anderer Firmen ablehnen.") { c, _ -> Wege.instagram(c) },
    Punkt("xiaomi", "Xiaomi: Werbedienste aus", "Unter „Datenschutz“ die „Werbedienste“. Und in „Autorisierung & Widerruf“ den Eintrag „msa“ widerrufen.") { c, _ -> Wege.xiaomi(c) },
    Punkt("browser", "Browser mit Tracking-Schutz", "Zum Beispiel Firefox. Sein eigenes DNS dort auslassen, sonst umgeht er den Filter.") { c, _ -> Wege.browser(c) },
    Punkt("rechte", "Unnötige Rechte entziehen", "Mikrofon, Kamera und Standort durchgehen.") { _, n -> n.geh(Ort.RECHTE) },
)

@Composable
fun CheckSeite(app: GlasSchutzApp, navi: Navi) {
    val c = LocalContext.current
    var fertig by remember { mutableStateOf(app.einstellungen.erledigt) }
    var privat by rememberSaveable { mutableStateOf(false) }
    val sicher = sicherheitsBild(app)
    Seite("Check") {
        item(key = "wahl") { Auswahl(listOf(false, true), privat, { if (it) "Privatsphäre" else "Sicherheit" }) { privat = it } }
        if (!privat) { sicherheit(sicher); return@Seite }
        item { T("${punkte.count { it.id in fertig }} von ${punkte.size} erledigt", Modifier.padding(horizontal = 6.dp), groesse = 15.sp, farbe = farben.leise) }
        items(punkte, { it.id }) { p ->
            val an = p.id in fertig
            Karte(innen = 16.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.tippbar(Role.Checkbox, nachgeben = 0.9f) { fertig = if (an) fertig - p.id else fertig + p.id; app.einstellungen.erledigt = fertig }.size(48.dp), Alignment.Center) { Hakenfeld(an) }
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        T(p.titel, dicke = 500, farbe = if (an) farben.leise else farben.text)
                        if (!an) T(p.text, Modifier.padding(top = 2.dp), groesse = 14.sp, farbe = farben.leise)
                    }
                    Box(Modifier.tippbar(nachgeben = 0.9f) { p.oeffne(c, navi) }.size(48.dp), Alignment.Center) { Bildchen(Zeichen.PFEIL, name = "Öffnen") }
                }
            }
        }
        item { T("Die Haken setzt du selbst. Glas Schutz kann diese Einstellungen nicht auslesen.", Modifier.padding(6.dp), groesse = 14.sp, farbe = farben.leise) }
    }
}

// ---- Regler ----

@Composable
fun ReglerSeite(app: GlasSchutzApp, navi: Navi, kachel: () -> Unit) {
    val e = app.einstellungen; val c = LocalContext.current; val bereich = rememberCoroutineScope()
    var stufe by remember { mutableStateOf(e.stufe) }
    var schad by remember { mutableStateOf(e.schadseiten) }
    var anbieter by remember { mutableStateOf(e.anbieter) }
    var protokoll by remember { mutableStateOf(e.protokollAn) }
    var tage by remember { mutableIntStateOf(e.tage) }
    var anbieterOffen by remember { mutableStateOf(false) }
    var loeschen by remember { mutableStateOf(false) }
    var laedt by remember { mutableStateOf(false) }
    var stand by remember { mutableIntStateOf(0) }
    Seite("Regler") {
        item(key = "stufe") { Karte {
            T("Filter", dicke = 600)
            Auswahl(Stufe.entries, stufe, { it.titel }, Modifier.padding(vertical = 12.dp)) { s ->
                stufe = s; e.stufe = s
                bereich.launch(Dispatchers.IO) { app.listen.lade(); stand++ }
            }
            T(if (stufe == Stufe.AUSGEWOGEN) "Blockiert bekannte Tracker und Werbung. Anmeldung, Bezahlen, Push und Videos bleiben frei."
                else "Blockiert deutlich mehr, auch Absturzberichte und eigenes DNS in Browsern. Manches kann haken.", groesse = 15.sp, farbe = farben.leise)
            Spacer(Modifier.height(10.dp)); Strich()
            Zeile("Schadseiten sperren", "Bekannte Adressen für Betrug, Phishing und Schadsoftware.", hinten = { Schalter(schad, "Schadseiten sperren") {
                schad = it; e.schadseiten = it; bereich.launch(Dispatchers.IO) { app.listen.lade(); stand++ }
            } })
        } }
        item(key = "dns") { Karte(innen = 16.dp) { Zeile("DNS-Anbieter", anbieter.titel, hinten = { Bildchen(Zeichen.PFEIL) }) { anbieterOffen = true } } }
        item(key = "listen") { Karte(innen = 16.dp) {
            val faellig = remember(stand, laedt) { Aufgaben.faellig(app, 23) }
            Zeile("Filterlisten", listOfNotNull(
                remember(stand, laedt) { "%,d Adressen".format(java.util.Locale.GERMANY, app.listen.filter.groesse) },
                if (e.letzteListe > 0) "Stand ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(e.letzteListe))}" else "mitgeliefert").joinToString(" · "),
                hinten = { if (faellig || laedt) T(if (laedt) "Lädt …" else "Laden", groesse = 15.sp, dicke = 600) }, tu = if (faellig && !laedt) ({
                    laedt = true; bereich.launch(Dispatchers.IO) { runCatching { Aufgaben.hole(app) }; laedt = false }
                }) else null)
            T(remember(stufe, schad) { e.listen }.joinToString(", ") { it.titel } + ". Höchstens täglich, möglichst im WLAN.", groesse = 14.sp, farbe = farben.leise)
        } }
        item(key = "ausnahmen") { Karte(innen = 16.dp) { Zeile("Ausnahmen", (e.regeln.size + e.ohneFilter.size).let { if (it == 0) "Keine" else "$it" }, hinten = { Bildchen(Zeichen.PFEIL) }) { navi.geh(Ort.AUSNAHMEN) } } }
        item(key = "protokoll") { Karte {
            Zeile("Protokoll", "Bleibt nur auf diesem Handy.", hinten = { Schalter(protokoll, "Protokoll") {
                protokoll = it; e.protokollAn = it; if (!it) bereich.launch(Dispatchers.IO) { app.protokoll.loescheEintraege() }
            } })
            if (protokoll) {
                T("Löschen nach Tagen", Modifier.padding(top = 6.dp, bottom = 8.dp), groesse = 14.sp, farbe = farben.leise)
                Auswahl(listOf(1, 3, 7, 14, 30), tage, { "$it" }) { tage = it; e.tage = it; bereich.launch(Dispatchers.IO) { app.protokoll.raeumeAuf(true) } }
            } else T("Nur die Tageszahl wird gezählt, ohne Apps und Adressen.", groesse = 14.sp, farbe = farben.leise)
            Spacer(Modifier.height(14.dp))
            Knopf("Jetzt löschen") { loeschen = true }
        } }
        item(key = "aussehen") { Karte {
            val flaeche by app.aussehen.flaeche.collectAsState(); val vorgabe by app.aussehen.vorgabe.collectAsState()
            T("Aussehen", dicke = 600)
            Auswahl(Flaeche.entries, flaeche, { it.titel }, Modifier.padding(vertical = 12.dp)) { app.aussehen.waehle(it) }
            T(when {
                flaeche != Flaeche.LAUNCHER -> "Hell oder dunkel wie das Handy."
                vorgabe != null -> "Folgt deinem Launcher „Glas“."
                else -> "Braucht den Launcher „Glas“ ab Version 6.16. Bis dahin bleibt es beim Glas."
            }, groesse = 15.sp, farbe = farben.leise)
        } }
        item(key = "laufen") { Karte {
            T("Damit es zuverlässig läuft", dicke = 600)
            Spacer(Modifier.height(6.dp))
            Zeile("Autostart", "In HyperOS erlauben, für den Neustart", hinten = { Bildchen(Zeichen.PFEIL) }) { Wege.autostart(c) }
            Strich()
            Zeile("Akku", "Keine Einschränkung", hinten = { Bildchen(Zeichen.PFEIL) }) { Wege.akku(c) }
            Strich()
            Zeile("Durchgehend aktives VPN", "Startet nach jedem Neustart. „Verbindungen ohne VPN blockieren“ bitte aus lassen.", hinten = { Bildchen(Zeichen.PFEIL) }) { Wege.vpn(c) }
            Strich()
            Zeile("Kachel hinzufügen", "5 Minuten Pause in den Schnelleinstellungen", hinten = { Bildchen(Zeichen.PFEIL) }) { kachel() }
        } }
        item(key = "ueber") { Karte {
            Zeile("Was Glas Schutz nicht kann", hinten = { Bildchen(Zeichen.PFEIL) }) { navi.geh(Ort.GRENZEN) }
            Strich()
            Zeile("Quellen und Lizenzen", "Version ${BuildConfig.VERSION_NAME}", hinten = { Bildchen(Zeichen.PFEIL) }) { navi.geh(Ort.LIZENZEN) }
        } }
    }
    Blatt(anbieterOffen, { anbieterOffen = false }) {
        T("DNS-Anbieter", groesse = 20.sp, dicke = 600)
        T("Er bekommt die erlaubten Adressen verschlüsselt, sieht sie also und dazu deine IP-Adresse. Blockierte Adressen verlassen das Handy nicht.", Modifier.padding(top = 6.dp, bottom = 10.dp), groesse = 15.sp, farbe = farben.leise)
        Anbieter.entries.forEach { a ->
            Zeile(a.titel, a.info, hinten = { Hakenfeld(a == anbieter) }) {
                anbieter = a; e.anbieter = a; if (SchutzDienst.laeuft) SchutzDienst.befehl(c, SchutzDienst.NEU)
            }
        }
    }
    Blatt(loeschen, { loeschen = false }) {
        T("Protokoll und Zähler löschen?", groesse = 20.sp, dicke = 600)
        Spacer(Modifier.height(18.dp))
        Knopf("Löschen", Modifier.fillMaxWidth(), voll = true) { loeschen = false; bereich.launch(Dispatchers.IO) { app.protokoll.loescheAlles() } }
        Spacer(Modifier.height(10.dp))
        Knopf("Abbrechen", Modifier.fillMaxWidth()) { loeschen = false }
    }
}

// ---- Texte ----

private val grenzen = listOf(
    "Was TikTok in TikTok sieht" to "Was du dort ansiehst, suchst, antippst und wie lange, sieht TikTok immer. Daraus allein lässt sich viel erraten. Das gilt für jede App.",
    "Von Server zu Server" to "Shops und Apps können Daten direkt an Werbenetzwerke schicken, etwa über deine E-Mail-Adresse. Das läuft nie über dein Handy.",
    "Tracker unter derselben Adresse" to "Kommt ein Tracker von derselben Adresse wie der Dienst, würde eine Sperre den Dienst mit sperren.",
    "Feste Adressen und eigenes DNS" to "Apps und Browser mit eigenem DNS umgehen den Filter. „Streng“ sperrt viele bekannte dieser Dienste, aber nicht alle.",
    "Viren und Trojaner" to "Glas Schutz sieht Apps nur von außen: Unterschrift, Herkunft, Rechte. Gut getarnte Schadsoftware erkennt es so nicht. Lass Play Protect an.",
    "Inhalte" to "Glas Schutz sieht nur Adressen, keine Inhalte. Es bricht keine Verschlüsselung auf.",
    "Das Mikrofon" to "Ob eine App zuhört, kann der Filter nicht erkennen. Sicher ist nur, ihr das Recht zu entziehen. Android zeigt laufende Zugriffe mit einem grünen Punkt.",
    "Dein DNS-Anbieter" to "Er sieht die erlaubten Adressen. Wähle einen, dem du vertraust.",
)

@Composable
fun GrenzenSeite(navi: Navi) = Seite("Was es nicht kann", navi) {
    items(grenzen) { (t, x) -> Karte { T(t, dicke = 600); T(x, Modifier.padding(top = 4.dp), groesse = 15.sp, farbe = farben.leise) } }
}

private class Quelle(val titel: String, val lizenz: String, val adresse: String, val datei: String)
private val quellen = listOf(
    Quelle("HaGeZi DNS Blocklists", "GPL-3.0. Unverändert übernommen.", "https://github.com/hagezi/dns-blocklists", "GPL-3.0.txt"),
    Quelle("Stalkerware Indicators, Echap", "CC BY 4.0. Unverändert übernommen.", "https://github.com/AssoEchap/stalkerware-indicators", "CC-BY-4.0.txt"),
    Quelle("SN Pro, Supernotes", "SIL Open Font License 1.1", "https://github.com/supernotes/sn-pro", "OFL.txt"),
    Quelle("OkHttp, Square", "Apache 2.0", "https://square.github.io/okhttp/", "Apache-2.0.txt"),
    Quelle("Jetpack Compose, Google", "Apache 2.0", "https://developer.android.com/compose", "Apache-2.0.txt"),
    Quelle("Shizuku API, Rikka", "MIT", "https://github.com/RikkaApps/Shizuku-API", "MIT-Shizuku.txt"),
)

@Composable
fun LizenzSeite(navi: Navi) {
    val c = LocalContext.current
    var offen by remember { mutableStateOf<Quelle?>(null) }
    Seite("Quellen und Lizenzen", navi) {
        items(quellen) { q -> Karte(innen = 16.dp) {
            Zeile(q.titel, q.lizenz, hinten = { Bildchen(Zeichen.PFEIL) }) { Wege.quelle(c, q.adresse) }
            Zeile("Lizenztext") { offen = if (offen == q) null else q }
            if (offen == q) T(remember(q) { c.assets.open("lizenzen/${q.datei}").bufferedReader().readText() }, groesse = 12.sp, farbe = farben.leise)
        } }
    }
}
