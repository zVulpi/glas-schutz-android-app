# Glas Schutz

Lokaler Tracker-Filter für Android 14+ (gebaut für POCO F8 Ultra, HyperOS 3). Kein Konto, kein Server, keine Statistik.

## So funktioniert es

- `SchutzDienst` öffnet einen VPN-Tunnel mit **einer** Route: zu einem erfundenen DNS-Server (`10.111.222.2`). Aller übrige Verkehr läuft direkt.
- `Entscheider` prüft jede Adresse gegen die Filterlisten, auch CNAME-Ziele der Antwort (getarnte Tracker).
- `Weiterleitung` schickt Erlaubtes per DNS über HTTPS an den gewählten Anbieter. Ist er nicht erreichbar, übernimmt für 30 Sekunden das DNS des Netzes, mit Hinweis.
  Namen aus dem eigenen Netz (`fritz.box`, `.local` …) und Anmeldeseiten gehen immer an das DNS des Netzes.
- Kommt trotz geprüftem Netz gar keine Antwort mehr, gibt der Dienst das Netz für zwei Minuten frei. Endet der Prozess, verschwindet der Tunnel von selbst.
- `Protokoll`: zusammengefasst pro Tag, App und Adresse in einer lokalen Datenbank.

## Stufen

| Stufe | Listen (HaGeZi DNS Blocklists, GPL-3.0) |
|---|---|
| Ausgewogen | Multi Light, TikTok |
| Streng | Multi Pro, TikTok, DoH |

`app/src/main/assets/listen/frei.txt` enthält Adressen für Anmeldung, Bezahlen, Push und Videos, die nie blockiert werden.

## Aussehen

Regler → Aussehen: „Wie Launcher“ (Standard), „Glas“ oder „Matt“. „Wie Launcher“ liest `content://io.github.zvulpi.glas.aussehen`
(Launcher „Glas“ ab 6.16, `call("aussehen")`: `ok`, `matt`, `hell`, `mattfarbe`), solange die App sichtbar ist. Fehlt der Launcher oder ist er älter, bleibt es beim Glas. Antwortet er nur kurz nicht, gilt der letzte Stand.
Alle übrigen Farben leitet `Farben` aus `mattfarbe` ab, mit einem Kontrast von mindestens 4,5:1.

## Bauen

Android SDK 36, JDK 17 oder neuer, Gradle 8.14.

```
gradle :app:testDebugUnitTest      # Tests und Bildschirmfotos (app/build/bilder)
gradle :app:assembleRelease        # signierte APK
```

Für ein Update: `versionCode` erhöhen und `keystore.properties` anlegen (wird nie eingecheckt):

```
storeFile=/pfad/zu/glasschutz.p12
storePassword=…
keyAlias=glasschutz
keyPassword=…            # dasselbe Passwort
```

Der Signaturschlüssel liegt nicht in diesem Repo. Ohne `keystore.properties` entsteht eine unsignierte APK.

Zertifikat SHA-256: `17737994dffb8d5552b8b86465a1fd8e3d8ccc9bab85563626ade09a0338b52d`

Prüfstand: `pruefapp` spielt im Emulator den Launcher und eine fremde App. Mit `-PpruefZertifikat=<sha256>` akzeptiert nur der Debug-Build deren Zertifikat.

Schnittstelle für den Launcher: [SCHNITTSTELLE.md](SCHNITTSTELLE.md)

## Geprüft und nicht geprüft

Geprüft im Android-16-Emulator (AOSP) gegen eigene Testserver: Filter, getarnte Tracker, Zuordnung zur App, Ausnahme für eine App,
überall und ganz, WLAN → Mobilfunk, Anmeldeseite, Ausfall und Rückkehr des DNS-Anbieters, Pause samt automatischem Ende bei dunklem Display,
Kachel, Absturz, App-Update, Neustart, fremdes VPN, „Privates DNS“, Launcher-Schnittstelle mit richtigem und falschem Zertifikat,
Entziehen und Mikrofon-Auswertung mit Shell-Rechten.

Nicht geprüft: echtes HyperOS (Autostart, Akku-Regeln, Xiaomi-Einstellungsseiten), echter Akkuverbrauch, Verbindung über die Shizuku-App selbst,
echte Apps wie TikTok und Banking, reine IPv6-Netze, die echten DNS-Anbieter aus der App heraus, der echte Launcher „Glas“.

Version 1.1, mattes Aussehen: Update über 1.0, Wechsel im laufenden Betrieb, Absturz und Fehlen des Launchers im Emulator mit einem nachgestellten Launcher geprüft, nicht mit dem echten.
