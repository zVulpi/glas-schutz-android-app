package io.github.zvulpi.glasschutz.rechte

import android.Manifest.permission.REQUEST_INSTALL_PACKAGES
import android.app.AppOpsManager
import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import io.github.zvulpi.glasschutz.daten.Sicherheit
import io.github.zvulpi.glasschutz.ui.Wege
import java.security.KeyStore
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit

/** [SELBST]: Das verrät Android keiner App. */
enum class Ampel { GUT, HINWEIS, ANSEHEN, SELBST }

class HandyPunkt(val titel: String, val text: String, val ampel: Ampel, val oeffne: (Context) -> Unit)

/** Grundlagen des Handys. Liest nur, ändert nichts. */
object HandyCheck {
    fun lies(c: Context): List<HandyPunkt> = listOfNotNull(
        updates(Build.VERSION.SECURITY_PATCH, LocalDate.now()), sperre(c),
        HandyPunkt("Play Protect", "Googles Virenprüfung. Ob sie an ist, siehst du nur dort. Bitte anlassen.", Ampel.SELBST, Wege::playProtect),
        usb(c), zertifikate(),
        apps(c, "Bedienungshilfen", "Sie können alles lesen und tippen.", Sicherheit.bedienungshilfen(c), Wege::bedienungshilfen),
        apps(c, "Mitteilungszugriff", "Sie lesen alle Mitteilungen, auch Codes.", Sicherheit.mitteilungsleser(c), Wege::mitteilungen),
        apps(c, "Geräteverwaltung", "Sie lassen sich erst nach dem Ausschalten entfernen.", Sicherheit.verwalter(c), Wege::verwaltung),
        apps(c, "Dürfen Apps installieren", "Erlaube das nur, solange du es brauchst.", installateure(c), Wege::quellen),
        tastatur(c),
    ).sortedBy { when (it.ampel) { Ampel.ANSEHEN -> 0; Ampel.HINWEIS -> 1; Ampel.SELBST -> 2; Ampel.GUT -> 3 } }

    fun updates(stand: String, heute: LocalDate): HandyPunkt? {
        val d = runCatching { LocalDate.parse(stand) }.getOrNull() ?: return null
        val tage = ChronoUnit.DAYS.between(d, heute); val text = "Stand ${d.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))}"
        return when {
            tage <= 100 -> HandyPunkt("Sicherheitsupdate", text, Ampel.GUT, Wege::systemupdate)
            tage <= 200 -> HandyPunkt("Sicherheitsupdate", "$text. Schau nach, ob es ein neueres gibt.", Ampel.HINWEIS, Wege::systemupdate)
            else -> HandyPunkt("Sicherheitsupdate ist alt", "$text. Bekannte Lücken bleiben sonst offen.", Ampel.ANSEHEN, Wege::systemupdate)
        }
    }

    private fun sperre(c: Context) = if (c.getSystemService(KeyguardManager::class.java).isDeviceSecure) HandyPunkt("Bildschirmsperre", "Eingerichtet", Ampel.GUT, Wege::sperre)
        else HandyPunkt("Keine Bildschirmsperre", "Ohne PIN oder Muster kommt jeder an deine Daten.", Ampel.ANSEHEN, Wege::sperre)

    private fun usb(c: Context): HandyPunkt {
        fun an(k: String) = runCatching { Settings.Global.getInt(c.contentResolver, k, 0) == 1 }.getOrDefault(false)
        return if (an(Settings.Global.ADB_ENABLED) || an("adb_wifi_enabled")) HandyPunkt("USB-Debugging ist an", "Shizuku braucht es zum Starten. Sonst ausschalten und keinem fremden Rechner zustimmen.", Ampel.HINWEIS, Wege::entwickler)
            else HandyPunkt("USB-Debugging", "Aus", Ampel.GUT, Wege::entwickler)
    }

    private fun zertifikate(): HandyPunkt? {
        val n = runCatching { KeyStore.getInstance("AndroidCAStore").run { load(null); aliases().asSequence().count { it.startsWith("user:") } } }.getOrNull() ?: return null
        return if (n == 0) HandyPunkt("Eigene Zertifikate", "Keine", Ampel.GUT, Wege::zertifikate)
            else HandyPunkt(if (n == 1) "Ein zusätzliches Zertifikat" else "$n zusätzliche Zertifikate", "Damit lässt sich verschlüsselter Verkehr mancher Apps mitlesen. Nur in Ordnung, wenn du oder deine Firma es eingerichtet hat.", Ampel.ANSEHEN, Wege::zertifikate)
    }

    /** Fremde Apps mit einem mächtigen Zugriff. Apps des Systems und aus derselben Reihe zählen nicht. */
    private fun apps(c: Context, titel: String, text: String, pakete: Set<String>, weg: (Context) -> Unit): HandyPunkt {
        val fremd = pakete.filter { p -> p != c.packageName && runCatching { c.packageManager.getPackageInfo(p, PackageManager.GET_SIGNING_CERTIFICATES) }.getOrNull()
            ?.let { it.applicationInfo?.let(Apps::istSystem) != true && !Sicherheit.istFamilie(it) } == true }.map { Apps.name(c, it) }.sorted()
        return if (fremd.isEmpty()) HandyPunkt(titel, "Keine fremde App", Ampel.GUT, weg)
            else HandyPunkt(titel, (if (fremd.size > 4) fremd.take(3).joinToString() + " und ${fremd.size - 3} weitere" else fremd.joinToString()) + ". $text", Ampel.HINWEIS, weg)
    }

    private fun installateure(c: Context): Set<String> {
        val ops = c.getSystemService(AppOpsManager::class.java)
        return c.packageManager.getInstalledPackages(PackageManager.GET_PERMISSIONS).filter { i ->
            i.requestedPermissions?.contains(REQUEST_INSTALL_PACKAGES) == true && runCatching {
                ops.unsafeCheckOpNoThrow("android:request_install_packages", i.applicationInfo!!.uid, i.packageName) == AppOpsManager.MODE_ALLOWED }.getOrDefault(false)
        }.map { it.packageName }.toSet()
    }

    private fun tastatur(c: Context): HandyPunkt? {
        val p = runCatching { Settings.Secure.getString(c.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) }.getOrNull()?.substringBefore('/')?.ifEmpty { null } ?: return null
        val a = runCatching { c.packageManager.getApplicationInfo(p, 0) }.getOrNull() ?: return null
        return if (Apps.istSystem(a)) HandyPunkt("Tastatur", Apps.name(c, p), Ampel.GUT, Wege::tastatur)
            else HandyPunkt("Tastatur", "${Apps.name(c, p)}. Eine Tastatur sieht alles, was du tippst.", Ampel.HINWEIS, Wege::tastatur)
    }
}
