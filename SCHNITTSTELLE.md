# Schnittstelle „Glas Schutz“ → Launcher „Glas“

| | |
|---|---|
| Paket der App | `io.github.zvulpi.glasschutz` |
| Adresse | `content://io.github.zvulpi.glasschutz.status` |
| Zugriff nur für | `io.github.zvulpi.glas`, Zertifikat SHA-256 `9c5b5234267c3561a74059ad7984ad98570081033ca74481fddd0bfe81e3ebbd` |
| Aufruf | `call("status")`, ohne arg und extras. query, insert, update, delete liefern nichts. |

## Antwort (Bundle)

| Schlüssel | Typ | Bedeutung |
|---|---|---|
| `ok` | boolean | `false`: abgelehnt oder Fehler. Dann ist nur noch `grund` enthalten. |
| `grund` | String | leer bei `ok`, sonst `falsches_paket`, `falsches_zertifikat`, `unbekannte_methode`, `fehler` |
| `an` | boolean | Der Filter arbeitet gerade. In der Pause `false`. |
| `pauseBis` | long | Ende der Pause, Millisekunden seit 1970. `0`: keine Pause. |
| `blockiertHeute` | int | seit Mitternacht, Ortszeit |
| `auffaellig` | int | ab 1.2: Zahl der Apps, die sich die Person ansehen sollte. `-1`: noch nie geprüft. Fehlt in älteren Versionen. |
| `topApps` | ArrayList&lt;Bundle&gt; | höchstens 5, absteigend. Je `name` (String), `anzahl` (int), `paket` (String). Leer, wenn das Protokoll aus ist. |

Zustände: `an` = an · `!an && pauseBis > 0` = Pause · `!an && pauseBis == 0` = aus.

## Änderungen

`notifyChange` auf die Adresse oben, höchstens einmal pro Minute; die letzte Änderung kommt immer an. Eine Pause kann dadurch
bis zu einer Minute verspätet gemeldet werden. Deshalb zusätzlich beim Sichtbarwerden des Launchers abfragen und das Ende der Pause
selbst aus `pauseBis` ableiten.

## Im Launcher

Manifest (ohne diesen Eintrag sieht Android 11+ die App nicht):

```xml
<queries><package android:name="io.github.zvulpi.glasschutz" /></queries>
```

```kotlin
val adresse = Uri.parse("content://io.github.zvulpi.glasschutz.status")

// Nicht im Haupt-Thread: Der erste Aufruf kann die App erst starten.
fun status(c: Context): Bundle? = try {
    c.contentResolver.call(adresse, "status", null, null)?.takeIf { it.getBoolean("ok") }
} catch (_: IllegalArgumentException) { null }   // Glas Schutz ist nicht installiert
  catch (_: SecurityException) { null }

val apps = status?.getParcelableArrayList("topApps", Bundle::class.java).orEmpty()
    .map { it.getString("name") to it.getInt("anzahl") }

// Nur solange sichtbar
c.contentResolver.registerContentObserver(adresse, false, beobachter)
c.contentResolver.unregisterContentObserver(beobachter)
```

`registerContentObserver` wirft eine `SecurityException`, wenn Glas Schutz nicht installiert ist. Unbekannte Schlüssel ignorieren, es können neue dazukommen.
Öffnen: `packageManager.getLaunchIntentForPackage("io.github.zvulpi.glasschutz")`.
