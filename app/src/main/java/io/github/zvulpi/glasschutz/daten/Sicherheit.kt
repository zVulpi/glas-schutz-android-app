package io.github.zvulpi.glasschutz.daten

import android.Manifest.permission.READ_SMS
import android.Manifest.permission.RECEIVE_SMS
import android.Manifest.permission.SEND_SMS
import android.Manifest.permission.SYSTEM_ALERT_WINDOW
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.AppOpsManager
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityManager
import io.github.zvulpi.glasschutz.GlasSchutzApp
import io.github.zvulpi.glasschutz.dienst.Hinweise
import io.github.zvulpi.glasschutz.dienst.StatusProvider
import io.github.zvulpi.glasschutz.kern.*
import io.github.zvulpi.glasschutz.rechte.AppRecht
import io.github.zvulpi.glasschutz.rechte.Apps
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

/** Prüft die installierten Apps. Alles bleibt auf dem Handy, übertragen wird nur der Abruf der Liste. */
class Sicherheit(private val c: Context, private val e: Einstellungen) {
    class Ergebnis(val befunde: List<Befund>, val fremde: List<AppRecht>, val geprueft: Int, val zeit: Long)

    val stand = MutableStateFlow<Ergebnis?>(null)
    private val pm = c.packageManager
    private val ordner = File(c.filesDir, "apps").apply { mkdirs() }

    // ---- Liste bekannter Überwachungs-Apps ----

    enum class Quelle(val datei: String, val mindestens: Int) { HEIMLICH("ioc", 80), OFFEN("watchware", 8);
        val adresse get() = "https://raw.githubusercontent.com/AssoEchap/stalkerware-indicators/master/$datei.yaml" }

    /** Die offene Liste kommt zuletzt: Fernwartung, die in beiden steht, gilt nicht als heimlich. */
    fun kennungen(): Kennungen = Quelle.entries.fold(Kennungen.LEER) { k, q ->
        k + (runCatching { File(ordner, "${q.datei}.yaml").inputStream().use { Kennungen.lies(it, q.mindestens) } }.getOrNull()
            ?: GZIPInputStream(c.assets.open("apps/${q.datei}.bin")).use { Kennungen.lies(it, q.mindestens) })
    }

    fun aktualisiere(k: OkHttpClient = Listen.klient, adresse: (Quelle) -> String = { it.adresse }) {
        for (q in Quelle.entries) try {
            val marke = "etag.apps.${q.datei}"; val ziel = File(ordner, "${q.datei}.yaml")
            val r = Request.Builder().url(adresse(q)).header("user-agent", "GlasSchutz")
            if (ziel.exists()) e.p.getString(marke, null)?.let { r.header("if-none-match", it) }
            k.newCall(r.build()).execute().use { a ->
                if (a.code == 304) return@use
                check(a.code == 200) { "HTTP ${a.code}" }
                val quelle = a.body.source(); check(!quelle.request(2_000_001)) { "zu groß" }
                val b = quelle.buffer.readByteArray()
                Kennungen.lies(ByteArrayInputStream(b), q.mindestens) // wirft, wenn es nicht die Liste ist
                val neu = File(ordner, "${q.datei}.neu"); neu.writeBytes(b); check(neu.renameTo(ziel))
                e.p.edit().putString(marke, a.header("etag")).apply()
            }
        } catch (x: Exception) { Log.w("GlasSchutz", "Liste ${q.datei}: ${x.message}") }
    }

    // ---- Prüfen ----

    @Synchronized
    fun pruefe(): Ergebnis {
        val jetzt = System.currentTimeMillis(); val k = kennungen(); val erlaubt = e.appsInOrdnung
        val hilfen = bedienungshilfen(c); val verwalter = verwalter(c); val leser = mitteilungsleser(c)
        val befunde = ArrayList<Befund>(); val fremde = ArrayList<AppRecht>(); var n = 0
        for (i in pm.getInstalledPackages(PackageManager.GET_PERMISSIONS or PackageManager.GET_SIGNING_CERTIFICATES)) {
            val a = i.applicationInfo ?: continue
            if (i.packageName == c.packageName) continue
            n++
            if (istFamilie(i)) continue
            val m = merkmale(i, a, hilfen, verwalter, leser)
            val b = AppPruefung.beurteile(m, k)
            if (b != null) { if (b.schluessel !in erlaubt) befunde += b }
            else if (!m.system && !m.ausStore) fremde += AppRecht(m.paket, m.name, false, null)
        }
        val erg = Ergebnis(befunde.sortedWith(compareBy({ it.stufe }, { it.name.lowercase() })), fremde.sortedBy { it.name.lowercase() }, n, jetzt)
        stand.value = erg
        e.letztePruefung = jetzt
        if (e.auffaellig != befunde.size) { e.auffaellig = befunde.size; StatusProvider.melde(c) }
        val dringend = erg.befunde.filter { it.stufe == Dringlichkeit.DRINGEND }
        val neu = dringend.filter { it.schluessel !in e.gemeldet }
        if (neu.isNotEmpty()) Hinweise.auffaellig(c, dringend.map { it.name }) else if (dringend.isEmpty()) Hinweise.weg(c, 5)
        e.gemeldet = dringend.map { it.schluessel }.toSet()
        return erg
    }

    /** „Ist in Ordnung“ gilt für diese App mit dieser Unterschrift. */
    fun inOrdnung(b: Befund) { e.appsInOrdnung += b.schluessel; pruefe() }
    fun wiederPruefen() { e.appsInOrdnung = emptySet(); pruefe() }

    /** Für die regelmäßige Kontrolle: nur wenn seit der letzten Prüfung etwas dazukam oder ein Tag vorbei ist. */
    fun pruefeFallsNoetig() {
        val z = e.letztePruefung
        if (System.currentTimeMillis() - z > TimeUnit.HOURS.toMillis(24) || pm.getInstalledPackages(0).any { it.lastUpdateTime > z }) pruefe()
    }

    private val arbeiter by lazy { Executors.newSingleThreadScheduledExecutor { Thread(it, "appPruefung").apply { isDaemon = true } } }
    private var geplant: ScheduledFuture<*>? = null

    /** Mehrere Ereignisse kurz nacheinander, etwa viele Updates, ergeben eine Prüfung. Läuft nur im Hauptfaden, wartet dort also nie auf [pruefe]. */
    private fun bald() { geplant?.cancel(false); geplant = arbeiter.schedule({ runCatching { pruefe() } }, 4, TimeUnit.SECONDS) }

    /** Gilt, solange die App läuft, also praktisch immer, wenn der Filter an ist. */
    fun beobachte() {
        c.registerReceiver(object : BroadcastReceiver() { override fun onReceive(x: Context, i: Intent) = bald() },
            IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply { addAction(Intent.ACTION_PACKAGE_FULLY_REMOVED); addDataScheme("package") }, Context.RECEIVER_NOT_EXPORTED)
        // Trojaner lassen sich die Bedienungshilfe erst nach der Installation geben
        c.getSystemService(AccessibilityManager::class.java)?.addAccessibilityServicesStateChangeListener { bald() }
    }

    private fun merkmale(i: PackageInfo, a: ApplicationInfo, hilfen: Set<String>, verwalter: Set<String>, leser: Set<String>): Merkmale {
        val p = i.packageName; val system = Apps.istSystem(a); val store = !system && ausStore(p); val fremd = !system && !store
        val hat = Apps.erteilt(i); val z = unterschriften(i)
        return Merkmale(p, a.loadLabel(pm).toString(), system, store, z.map { hash("SHA-1", it) }.toSet(),
            p in hilfen, p in verwalter, p in leser, hat.any { it == READ_SMS || it == RECEIVE_SMS || it == SEND_SMS },
            fremd && darfUeberlagern(i, a), fremd && pm.getLaunchIntentForPackage(p) == null, fremd && z.any(::testschluessel), a.targetSdkVersion)
    }

    private fun ausStore(p: String): Boolean = runCatching {
        val s = pm.getInstallSourceInfo(p)
        // Über USB lässt sich als Herkunft jeder Store eintragen, deshalb zählt auch, wer es wirklich angestoßen hat.
        s.installingPackageName in STORES && s.initiatingPackageName != "com.android.shell"
    }.getOrDefault(false)

    private fun darfUeberlagern(i: PackageInfo, a: ApplicationInfo): Boolean {
        if (i.requestedPermissions?.contains(SYSTEM_ALERT_WINDOW) != true) return false
        return runCatching { c.getSystemService(AppOpsManager::class.java).unsafeCheckOpNoThrow(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, a.uid, i.packageName) == AppOpsManager.MODE_ALLOWED }.getOrDefault(true)
    }

    companion object {
        private val STORES = setOf("com.android.vending", "com.xiaomi.mipicks", "com.xiaomi.market", "com.amazon.venezia", "com.huawei.appmarket",
            "com.sec.android.app.samsungapps", "org.fdroid.fdroid", "org.fdroid.basic", "com.looker.droidify", "com.aurora.store", "app.accrescent.client")

        /** SHA-256 über "paket:zertifikat" der Apps aus derselben Reihe. Nur Paket und Unterschrift zusammen passen. */
        private val FAMILIE = setOf(
            "3dcd6caac312bca12eb9402e1d2a315a993718194f3bf89d5dfbe72363b728e2",
            "452db246623f7a8c866abd80db18707c83d839f786181852cfe809cb10cc5e62",
            "609bac5f8229852633a8be384e2e91ba1056a3fc083ef8f95fab4a278f30964f",
            "773a254bcf0582ccbad249beff18462356c22be886c814c582465c2f09e768d4",
            "82d6b6949e564b31b7bfd09c7b55e68d28c58aedede0b981ceb18549ad3142d4",
            "e264650c6dc64576d0fa173cd2fac06b0c0ec58b63f7cb5601c8d87d72843095",
            "e67d87cad873f4bca18fa1c32ea740a0d9f42dd644aa233a01471058c410a19d",
            "f401b2a2de13b06aa0f7778232703f689a083d547984b72cc5788b95b9698c6f",
        )

        private fun hash(art: String, b: ByteArray) = MessageDigest.getInstance(art).digest(b).joinToString("") { "%02X".format(it) }

        fun unterschriften(i: PackageInfo): List<ByteArray> {
            val s = i.signingInfo ?: return emptyList()
            return (if (s.hasMultipleSigners()) s.apkContentsSigners else s.signingCertificateHistory).orEmpty().map { it.toByteArray() }
        }

        fun istFamilie(i: PackageInfo): Boolean {
            val z = i.signingInfo?.apkContentsSigners?.singleOrNull()?.toByteArray() ?: return false
            return inFamilie(i.packageName, hash("SHA-256", z))
        }
        fun inFamilie(paket: String, sha256: String) = hash("SHA-256", "$paket:${sha256.lowercase()}".toByteArray()).lowercase() in FAMILIE

        private fun testschluessel(z: ByteArray) = runCatching {
            val n = (CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(z)) as X509Certificate).subjectX500Principal.name
            "CN=Android Debug" in n || "android@android.com" in n || "CN=Android,OU=Android,O=Android" in n
        }.getOrDefault(false)

        fun bedienungshilfen(c: Context): Set<String> = runCatching {
            c.getSystemService(AccessibilityManager::class.java).getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .mapNotNull { it.resolveInfo?.serviceInfo?.packageName }.toSet()
        }.getOrDefault(emptySet())

        fun verwalter(c: Context): Set<String> = runCatching { c.getSystemService(DevicePolicyManager::class.java).activeAdmins.orEmpty().map { it.packageName }.toSet() }.getOrDefault(emptySet())

        fun mitteilungsleser(c: Context): Set<String> = runCatching {
            Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners").orEmpty().split(':').map { it.substringBefore('/') }.filter { it.isNotEmpty() }.toSet()
        }.getOrDefault(emptySet())
    }
}
