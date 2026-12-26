package io.github.zvulpi.glasschutz.ui

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast

/** Sprünge in Einstellungen und Apps. Klappt der direkte Weg nicht, folgt der nächstbeste. */
object Wege {
    private fun Context.starte(vararg wege: Intent) {
        for (i in wege) try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return }
            catch (_: ActivityNotFoundException) { } catch (_: SecurityException) { }
        Toast.makeText(this, "Diese Seite gibt es hier nicht.", Toast.LENGTH_SHORT).show()
    }
    private fun paket(p: String) = Uri.fromParts("package", p, null)
    private fun ziel(p: String, k: String) = Intent().setComponent(ComponentName(p, k))
    private fun web(u: String) = Intent(Intent.ACTION_VIEW, Uri.parse(u))
    private val datenschutz get() = Intent(Settings.ACTION_PRIVACY_SETTINGS)

    /** Unter HyperOS direkt die Rechte der App, sonst ihre Info-Seite (dort „Berechtigungen“). */
    fun appRechte(c: Context, p: String) = c.starte(
        Intent("miui.intent.action.APP_PERM_EDITOR").setPackage("com.miui.securitycenter").putExtra("extra_pkgname", p),
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, paket(p)))

    fun vpn(c: Context) = c.starte(Intent(Settings.ACTION_VPN_SETTINGS), Intent(Settings.ACTION_WIRELESS_SETTINGS))
    fun netz(c: Context) = c.starte(Intent("android.settings.PRIVATE_DNS_SETTINGS"), Intent(Settings.ACTION_WIRELESS_SETTINGS))
    fun autostart(c: Context) = c.starte(
        ziel("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, paket(c.packageName)))
    @Suppress("BatteryLife")
    fun akku(c: Context) = c.starte(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, paket(c.packageName)),
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    fun shizuku(c: Context) = c.starte(
        c.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api") ?: web("https://shizuku.rikka.app/"))
    fun datenschutz(c: Context) = c.starte(datenschutz)

    fun werbeId(c: Context) = c.starte(Intent("com.google.android.gms.settings.ADS_PRIVACY"), datenschutz)
    fun google(c: Context) = c.starte(web("https://myadcenter.google.com/controls"))
    fun googleAktivitaet(c: Context) = c.starte(web("https://myactivity.google.com/activitycontrols"))
    fun tiktok(c: Context) = c.starte(*listOfNotNull(
        listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill").firstNotNullOfOrNull { c.packageManager.getLaunchIntentForPackage(it) },
        web("https://www.tiktok.com/setting")).toTypedArray())
    fun instagram(c: Context) = c.starte(web("https://accountscenter.instagram.com/ad_preferences"))
    fun xiaomi(c: Context) = c.starte(ziel("com.android.settings", "com.android.settings.ad.AdServiceSettings"), datenschutz)
    fun browser(c: Context) = c.starte(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=org.mozilla.firefox")), web("https://www.mozilla.org/firefox/android/"))
    fun quelle(c: Context, u: String) = c.starte(web(u))
}
