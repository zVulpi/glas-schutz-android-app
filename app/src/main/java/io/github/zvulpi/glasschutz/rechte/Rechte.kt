package io.github.zvulpi.glasschutz.rechte

import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.CAMERA
import android.Manifest.permission.RECORD_AUDIO
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import io.github.zvulpi.glasschutz.daten.UNBEKANNT
import java.util.concurrent.ConcurrentHashMap

enum class Recht(val titel: String, val rechte: List<String>, val ops: List<String>) {
    MIKROFON("Mikrofon", listOf(RECORD_AUDIO), listOf("RECORD_AUDIO")),
    KAMERA("Kamera", listOf(CAMERA), listOf("CAMERA")),
    STANDORT("Standort", listOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION, ACCESS_BACKGROUND_LOCATION), listOf("FINE_LOCATION", "COARSE_LOCATION")),
}

class AppRecht(val paket: String, val name: String, val system: Boolean, val zusatz: String?)

object Apps {
    private val namen = ConcurrentHashMap<String, String>()

    fun name(c: Context, paket: String): String = when (paket) {
        UNBEKANNT -> "Nicht zuzuordnen"
        "android" -> "Android-System"
        else -> namen.getOrPut(paket) { runCatching { c.packageManager.getApplicationInfo(paket, 0).loadLabel(c.packageManager).toString() }.getOrDefault(paket) }
    }

    fun bild(c: Context, paket: String): Drawable? = runCatching { c.packageManager.getApplicationIcon(paket) }.getOrNull()

    fun istSystem(a: ApplicationInfo) = a.flags and ApplicationInfo.FLAG_SYSTEM != 0

    /** Apps mit Internetzugriff, für die Auswahl der Ausnahmen. */
    fun mitInternet(c: Context): List<AppRecht> = c.packageManager.getInstalledPackages(PackageManager.GET_PERMISSIONS)
        .filter { it.packageName != c.packageName && it.requestedPermissions?.contains("android.permission.INTERNET") == true }
        .mapNotNull { i -> i.applicationInfo?.let { AppRecht(i.packageName, name(c, i.packageName), istSystem(it), null) } }
        .sortedBy { it.name.lowercase() }

    fun mitRecht(c: Context, r: Recht): List<AppRecht> = c.packageManager.getInstalledPackages(PackageManager.GET_PERMISSIONS)
        .filter { it.packageName != c.packageName }
        .mapNotNull { i -> zusatz(i, r)?.let { z -> AppRecht(i.packageName, name(c, i.packageName), i.applicationInfo?.let(::istSystem) == true, z.ifEmpty { null }) } }
        .sortedBy { it.name.lowercase() }

    /** null: Recht nicht erteilt. */
    fun zusatz(i: PackageInfo, r: Recht): String? {
        val hat = erteilt(i)
        if (r.rechte.none { it in hat }) return null
        if (r != Recht.STANDORT) return ""
        if (ACCESS_FINE_LOCATION !in hat && ACCESS_COARSE_LOCATION !in hat) return null
        return (if (ACCESS_BACKGROUND_LOCATION in hat) "Immer" else "Nur bei Nutzung") + if (ACCESS_FINE_LOCATION in hat) "" else ", ungefähr"
    }

    fun erteilt(i: PackageInfo): Set<String> {
        val f = i.requestedPermissionsFlags ?: return emptySet()
        return i.requestedPermissions.orEmpty().filterIndexed { n, _ -> f[n] and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0 }.toSet()
    }
}
