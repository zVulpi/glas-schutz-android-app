package io.github.zvulpi.glasschutz.dienst

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.github.zvulpi.glasschutz.BuildConfig
import io.github.zvulpi.glasschutz.GlasSchutzApp
import io.github.zvulpi.glasschutz.Zustand
import io.github.zvulpi.glasschutz.daten.UNBEKANNT
import io.github.zvulpi.glasschutz.rechte.Apps

/** Status für den Launcher „Glas“. Beschreibung: SCHNITTSTELLE.md */
class StatusProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        ablehnung(context!!, Binder.getCallingUid())?.let { return nein(it) }
        if (method != "status") return nein("unbekannte_methode")
        val id = Binder.clearCallingIdentity()
        try {
            val app = context!!.applicationContext as GlasSchutzApp
            val l = app.lage.value
            return Bundle().apply {
                putBoolean("ok", true)
                putString("grund", "")
                putBoolean("an", l.zustand == Zustand.AN)
                putLong("pauseBis", if (l.zustand == Zustand.PAUSE) l.pauseBis else 0)
                putInt("blockiertHeute", app.protokoll.heute())
                putInt("auffaellig", app.einstellungen.auffaellig)
                putParcelableArrayList("topApps", ArrayList(app.protokoll.topApps(6).filter { it.paket != UNBEKANNT }.take(5).map {
                    Bundle().apply {
                        putString("name", Apps.name(app, it.paket)); putInt("anzahl", it.anzahl); putString("paket", it.paket)
                    }
                }))
            }
        } catch (_: Exception) { return nein("fehler") } finally { Binder.restoreCallingIdentity(id) }
    }

    private fun nein(grund: String) = Bundle().apply { putBoolean("ok", false); putString("grund", grund) }

    // Es gibt nur call("status")
    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
    override fun getType(u: Uri) = null
    override fun insert(u: Uri, v: ContentValues?) = null
    override fun delete(u: Uri, s: String?, a: Array<String>?) = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0

    companion object {
        val ADRESSE: Uri = Uri.parse("content://io.github.zvulpi.glasschutz.status")
        const val LAUNCHER = "io.github.zvulpi.glas"
        private const val ABSTAND = 60_000L

        fun ablehnung(c: Context, uid: Int): String? {
            val pm = c.packageManager
            if (pm.getPackagesForUid(uid)?.contains(LAUNCHER) != true) return "falsches_paket"
            val sha = BuildConfig.LAUNCHER_ZERTIFIKAT.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            return if (pm.hasSigningCertificate(LAUNCHER, sha, PackageManager.CERT_INPUT_SHA256)) null else "falsches_zertifikat"
        }

        private val handler by lazy { Handler(Looper.getMainLooper()) }
        private var zuletzt = -ABSTAND
        private var geplant = false

        /** Meldet eine Änderung, höchstens einmal pro Minute. Die letzte Änderung geht nie verloren. */
        @Synchronized
        fun melde(c: Context) {
            if (geplant) return
            geplant = true
            handler.postDelayed({
                synchronized(this) { geplant = false; zuletzt = SystemClock.elapsedRealtime() }
                c.contentResolver.notifyChange(ADRESSE, null)
                if (BuildConfig.DEBUG) android.util.Log.d("GlasSchutz", "notifyChange")
            }, (zuletzt + ABSTAND - SystemClock.elapsedRealtime()).coerceAtLeast(0))
        }
    }
}
