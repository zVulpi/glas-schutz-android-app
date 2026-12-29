package io.github.zvulpi.glasschutz.dienst

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import io.github.zvulpi.glasschutz.GlasSchutzApp
import io.github.zvulpi.glasschutz.rechte.Nutzung
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Seltene Hintergrundarbeit. Android bündelt sie mit anderem, das spart Akku. */
class Aufgaben : JobService() {
    override fun onStartJob(p: JobParameters): Boolean {
        val app = application as GlasSchutzApp
        thread(name = "aufgabe") {
            runCatching {
                when (p.jobId) {
                    WLAN -> if (faellig(app, 23)) hole(app)
                    NOTFALLS -> if (faellig(app, 70)) hole(app)
                    VPN_ENDE -> if (fremdesVpn(app)) app.einstellungen.fremdesVpnGesehen = true else {
                        // Hast du den Filter selbst in Android getrennt, kommt keine Erinnerung.
                        if (!SchutzDienst.laeuft && app.einstellungen.gewollt && app.einstellungen.fremdesVpnGesehen) Hinweise.wiederFrei(app)
                        getSystemService(JobScheduler::class.java).cancel(VPN_ENDE)
                    }
                    KONTROLLE -> { weiterFallsGewollt(app); app.sicherheit.pruefeFallsNoetig() }
                    MIKRO -> Nutzung.pruefeMikrofon(app)
                }
            }
            jobFinished(p, false)
        }
        return true
    }

    override fun onStopJob(p: JobParameters) = false

    companion object {
        private const val WLAN = 1; private const val NOTFALLS = 2; private const val VPN_ENDE = 3; private const val MIKRO = 4; private const val KONTROLLE = 5

        /** Filterlisten und die Liste der Überwachungs-Apps, zusammen höchstens einmal am Tag. */
        fun hole(app: GlasSchutzApp) { app.listen.aktualisiere(); app.sicherheit.aktualisiere() }

        /** Startet den Schutz wieder, falls er an sein sollte, aber nicht läuft. */
        fun weiterFallsGewollt(app: GlasSchutzApp) {
            if (!app.einstellungen.gewollt || SchutzDienst.laeuft || VpnService.prepare(app) != null) return
            // Aus dem Hintergrund erlaubt Android das nur mit freigegebenem Akku. Sonst bleibt der Hinweis.
            runCatching { SchutzDienst.befehl(app, SchutzDienst.START) }.onFailure { Hinweise.ausgefallen(app) }
        }

        fun faellig(app: GlasSchutzApp, stunden: Long): Boolean {
            val jetzt = System.currentTimeMillis()
            return jetzt - app.einstellungen.letzteListe > TimeUnit.HOURS.toMillis(stunden) &&
                jetzt - app.einstellungen.letzterVersuch > TimeUnit.HOURS.toMillis(23)
        }

        private fun periodisch(c: Context, id: Int, stunden: Long, netz: Int? = null, minuten: Long = 0) {
            val js = c.getSystemService(JobScheduler::class.java)
            if (js.getPendingJob(id) != null) return
            js.schedule(JobInfo.Builder(id, ComponentName(c, Aufgaben::class.java)).setPeriodic(TimeUnit.HOURS.toMillis(stunden) + TimeUnit.MINUTES.toMillis(minuten))
                .setPersisted(true).setRequiresBatteryNotLow(id != KONTROLLE).apply { netz?.let { setRequiredNetworkType(it) } }.build())
        }

        fun plane(c: Context) {
            periodisch(c, WLAN, 24, JobInfo.NETWORK_TYPE_UNMETERED)
            periodisch(c, NOTFALLS, 24, JobInfo.NETWORK_TYPE_ANY) // wenn drei Tage kein WLAN da war
            periodisch(c, MIKRO, 6)
            periodisch(c, KONTROLLE, 0, minuten = 30)
        }

        /** Schaut alle 15 Minuten nach, ob das andere VPN beendet ist. */
        fun warteAufEnde(c: Context) {
            val app = c.applicationContext as GlasSchutzApp
            app.einstellungen.fremdesVpnGesehen = false
            thread(name = "fremdesVpn") {
                repeat(10) { Thread.sleep(1000); if (!SchutzDienst.laeuft && fremdesVpn(app)) { app.einstellungen.fremdesVpnGesehen = true; return@thread } }
            }
            c.getSystemService(JobScheduler::class.java).schedule(
                JobInfo.Builder(VPN_ENDE, ComponentName(c, Aufgaben::class.java)).setPeriodic(TimeUnit.MINUTES.toMillis(15)).setPersisted(true).build())
        }

        @Suppress("DEPRECATION")
        fun fremdesVpn(c: Context): Boolean {
            if (SchutzDienst.laeuft) return false
            val cm = c.getSystemService(ConnectivityManager::class.java)
            return cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }
        }
    }
}

/** Nach Neustart oder Update weiterlaufen, falls der Schutz vorher an war. */
class StartEmpfaenger : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != Intent.ACTION_BOOT_COMPLETED && i.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app = c.applicationContext as GlasSchutzApp
        if (!app.einstellungen.gewollt || SchutzDienst.laeuft) return
        if (VpnService.prepare(c) == null) runCatching { SchutzDienst.befehl(c, SchutzDienst.START) }
        else if (!Aufgaben.fremdesVpn(c)) Hinweise.wiederFrei(c)
    }
}
