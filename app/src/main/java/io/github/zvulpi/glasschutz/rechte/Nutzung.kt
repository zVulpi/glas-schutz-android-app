package io.github.zvulpi.glasschutz.rechte

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.Process
import io.github.zvulpi.glasschutz.BuildConfig
import io.github.zvulpi.glasschutz.GlasSchutzApp
import io.github.zvulpi.glasschutz.dienst.Hinweise
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Letzter Zugriff einer App. [hintergrund]: letzter Zugriff, während sie nicht sichtbar war. */
class Zugriff(val letzter: Long, val hintergrund: Long)

/** Liest die Ausgabe von „dumpsys appops --op …“. */
object NutzungsLeser {
    private val paket = Regex("""^\s*Package (\S+):""")
    private val zugriff = Regex("""Access: \[([a-z]+)-([a-z]+)\] (\d{4}-\d\d-\d\d \d\d:\d\d:\d\d\.\d{3})""")
    private val zeit = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")

    /** Zustände, in denen eine App sicher nicht auf dem Bildschirm ist. „fg“ ist nicht eindeutig und zählt nicht. */
    private val unsichtbar = setOf("fgsvc", "bg", "cch")

    fun kuerze(text: String) = text.lineSequence().filter { "Package " in it || "Access: [" in it || "Exception" in it }.joinToString("\n")

    fun lies(text: String, zone: ZoneId = ZoneId.systemDefault()): Map<String, Zugriff> {
        val aus = HashMap<String, Zugriff>(); var p: String? = null
        for (z in text.lineSequence()) {
            paket.find(z)?.let { p = it.groupValues[1] }
            val m = zugriff.find(z) ?: continue
            val app = p ?: continue
            val t = LocalDateTime.parse(m.groupValues[3], zeit).atZone(zone).toInstant().toEpochMilli()
            val alt = aus[app] ?: Zugriff(0, 0)
            aus[app] = Zugriff(maxOf(alt.letzter, t), if (m.groupValues[1] in unsichtbar) maxOf(alt.hintergrund, t) else alt.hintergrund)
        }
        return aus
    }
}

/** Alles, was Shizuku braucht. Ohne Shizuku liefert es einfach nichts. */
object Nutzung {
    enum class Stand { FEHLT, GESTOPPT, FRAGEN, BEREIT }

    private var shell: IShell? = null
    private val schloss = Mutex()

    fun stand(c: Context): Stand = when {
        runCatching { Shizuku.pingBinder() }.getOrDefault(false) ->
            if (runCatching { !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)) Stand.BEREIT else Stand.FRAGEN
        runCatching { c.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0) }.isSuccess -> Stand.GESTOPPT
        else -> Stand.FEHLT
    }

    fun frage() = runCatching { Shizuku.requestPermission(1) }

    private suspend fun verbinde(c: Context): IShell? = schloss.withLock {
        shell?.takeIf { it.asBinder().pingBinder() }?.let { return it }
        if (stand(c) != Stand.BEREIT) return null
        val da = CompletableDeferred<IShell?>()
        val args = Shizuku.UserServiceArgs(ComponentName(c.packageName, ShellDienst::class.java.name))
            .daemon(false).processNameSuffix("shell").version(BuildConfig.VERSION_CODE).debuggable(BuildConfig.DEBUG)
        runCatching {
            Shizuku.bindUserService(args, object : ServiceConnection {
                override fun onServiceConnected(n: ComponentName, b: IBinder?) { da.complete(IShell.Stub.asInterface(b)) }
                override fun onServiceDisconnected(n: ComponentName) { shell = null }
            })
        }.onFailure { da.complete(null) }
        withTimeoutOrNull(10_000) { da.await() }.also { shell = it }
    }

    suspend fun lies(c: Context, r: Recht): Map<String, Zugriff>? = withContext(Dispatchers.IO) {
        val s = verbinde(c) ?: return@withContext null
        runCatching {
            r.ops.map { NutzungsLeser.lies(s.nutzung(it)) }.reduce { a, b ->
                (a.keys + b.keys).associateWith { k -> Zugriff(maxOf(a[k]?.letzter ?: 0, b[k]?.letzter ?: 0), maxOf(a[k]?.hintergrund ?: 0, b[k]?.hintergrund ?: 0)) }
            }
        }.getOrNull()
    }

    /** null bei Erfolg, sonst ein verständlicher Grund. Geprüft wird das Ergebnis, nicht die Meldung. */
    suspend fun entziehe(c: Context, paket: String, r: Recht): String? = withContext(Dispatchers.IO) {
        val s = verbinde(c) ?: return@withContext "Shizuku antwortet nicht."
        fun hat() = runCatching { Apps.erteilt(c.packageManager.getPackageInfo(paket, PackageManager.GET_PERMISSIONS)).filter { it in r.rechte } }.getOrDefault(emptyList())
        val meldungen = hat().reversed().mapNotNull { recht -> // Hintergrund-Standort zuerst
            runCatching { s.entziehe(paket, recht, Process.myUid() / 100_000) }.getOrElse { it.message }?.ifEmpty { null }
        }
        when {
            hat().isEmpty() -> null
            meldungen.any { "SecurityException" in it || "GRANT_RUNTIME" in it || "REVOKE_RUNTIME" in it } ->
                "HyperOS lässt das nicht zu. In den Entwickleroptionen „USB-Debugging (Sicherheitseinstellungen)“ einschalten und Shizuku neu starten."
            else -> "Android hat das Recht nicht entzogen. Bitte in den Einstellungen ändern."
        }
    }

    /** Meldet neue Mikrofon-Zugriffe installierter Apps, die dabei nicht sichtbar waren. */
    fun pruefeMikrofon(app: GlasSchutzApp) {
        val e = app.einstellungen
        if (!e.micHinweis) return
        // Startet der Prozess gerade erst, meldet sich Shizuku mit etwas Verzögerung.
        for (i in 1..10) if (stand(app) == Stand.GESTOPPT) Thread.sleep(300)
        if (stand(app) != Stand.BEREIT) return
        val seit = e.micGesehen
        val alle = runBlocking { lies(app, Recht.MIKROFON) } ?: return
        e.micGesehen = System.currentTimeMillis()
        if (seit == 0L) return
        val neu = alle.filter { (p, z) ->
            z.hintergrund > seit && p != app.packageName &&
                runCatching { !Apps.istSystem(app.packageManager.getApplicationInfo(p, 0)) }.getOrDefault(false)
        }.keys.map { Apps.name(app, it) }.sorted()
        if (neu.isNotEmpty()) Hinweise.mikrofon(app, neu)
    }
}
