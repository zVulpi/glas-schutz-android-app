package io.github.zvulpi.glasschutz.dienst

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.Log
import io.github.zvulpi.glasschutz.GlasSchutzApp
import io.github.zvulpi.glasschutz.Zustand
import io.github.zvulpi.glasschutz.kern.Dns
import io.github.zvulpi.glasschutz.kern.Entscheider
import io.github.zvulpi.glasschutz.kern.Ip
import io.github.zvulpi.glasschutz.kern.Leitung
import io.github.zvulpi.glasschutz.kern.UdpPaket
import io.github.zvulpi.glasschutz.kern.Weiterleitung
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Leitet nur DNS-Anfragen durch die App: Der Tunnel hat eine einzige Route, nämlich zu einem erfundenen
 * DNS-Server. Aller übrige Verkehr läuft direkt. Endet der Prozess, verschwindet der Tunnel und Android
 * nutzt wieder das normale DNS.
 */
class SchutzDienst : VpnService() {
    private val app get() = application as GlasSchutzApp
    private val haupt = Handler(Looper.getMainLooper())
    private val arbeit = Executors.newSingleThreadExecutor()
    private lateinit var verbindung: ConnectivityManager
    @Volatile private var tunnel: Tunnel? = null
    private var weiter: Weiterleitung? = null
    @Volatile private var suchDomains: List<String> = emptyList()
    private var netz: Netz? = null
    private var neustarts = ArrayDeque<Long>()
    private var beendet = false
    private var beobachtet = false

    private data class Netz(val n: Network, val lp: LinkProperties?, val nc: NetworkCapabilities?)

    override fun onCreate() {
        super.onCreate()
        verbindung = getSystemService(ConnectivityManager::class.java)
        dienst = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(Hinweise.ID_DIENST, Hinweise.laufend(this, app.lage.value), ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
        when (intent?.action) {
            STOP -> { app.einstellungen.gewollt = false; app.einstellungen.pauseBis = 0; beende(Zustand.AUS); return START_NOT_STICKY }
            PAUSE -> { app.einstellungen.pauseBis = System.currentTimeMillis() + PAUSE_MS; app.einstellungen.gewollt = true; pausiere() }
            NEU -> if (tunnel != null) baueAuf()
            WEITER -> { app.einstellungen.pauseBis = 0; baueAuf() }
            // Start aus der App, nach Neustart, durch „Durchgehend aktives VPN“ oder nach einem Absturz
            else -> {
                app.einstellungen.gewollt = true
                if (app.einstellungen.pauseBis > System.currentTimeMillis()) pausiere()
                else { app.einstellungen.pauseBis = 0; if (tunnel == null) baueAuf() }
            }
        }
        return START_STICKY
    }

    private fun baueAuf() {
        haupt.removeCallbacks(weckruf); wecker(false)
        arbeit.execute {
            if (beendet) return@execute
            try {
                if (app.listen.filter.groesse == 0) app.listen.lade()
                val e = app.einstellungen
                val w = weiter ?: Weiterleitung(
                    beiRueckfall = { an -> app.setzeLage { it.copy(rueckfall = an) }; zeige() },
                    beiAusfall = { haupt.post { ausfall() } },
                ).also { weiter = it }
                w.setze(leitung(), e.anbieter)
                val b = Builder().setSession("Glas Schutz")
                    .addAddress(EIGENE, 32).addDnsServer(DNS_SERVER).addRoute(DNS_SERVER, 32)
                    .allowFamily(OsConstants.AF_INET).allowFamily(OsConstants.AF_INET6)
                    .allowBypass().setBlocking(false).setMtu(MTU).setMetered(false)
                    .setConfigureIntent(Hinweise.oeffnen(this))
                for (p in e.ohneFilter) try { b.addDisallowedApplication(p) } catch (_: PackageManager.NameNotFoundException) { }
                // prepare() meldet uns bei Android als aktives VPN an, falls die Erlaubnis schon da ist.
                val fd = if (prepare(this) == null) b.establish() else null
                if (fd == null) { haupt.post { beende(Zustand.ANDERES_VPN) }; return@execute }
                val alt = tunnel
                tunnel = Tunnel(fd, w).also { it.start() }
                alt?.schliesse()
                haupt.post { beobachte() }
                app.setzeLage { it.copy(zustand = Zustand.AN, pauseBis = 0, sperre = isLockdownEnabled) }
                zeige()
            } catch (x: Exception) {
                Log.e(TAG, "Aufbau", x)
                haupt.post { beende(Zustand.FEHLER) }
            }
        }
    }

    private fun pausiere() {
        val bis = app.einstellungen.pauseBis
        arbeit.execute { // nach einem noch laufenden Aufbau, sonst überschriebe der den Status
            tunnel?.schliesse(); tunnel = null
            app.setzeLage { it.copy(zustand = Zustand.PAUSE, pauseBis = bis, rueckfall = false, sperre = isLockdownEnabled) }
            zeige()
        }
        haupt.removeCallbacks(weckruf)
        haupt.postDelayed(weckruf, (bis - System.currentTimeMillis()).coerceAtLeast(0))
        wecker(true) // falls das Handy schläft und der Handler stehen bleibt
    }

    private val weckruf = Runnable {
        if (app.lage.value.zustand == Zustand.PAUSE) { app.einstellungen.pauseBis = 0; baueAuf() }
    }

    private fun wecker(an: Boolean) {
        val pi = PendingIntent.getForegroundService(this, 3, Intent(this, SchutzDienst::class.java).setAction(WEITER), PendingIntent.FLAG_IMMUTABLE)
        val am = getSystemService(AlarmManager::class.java)
        if (an) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, app.einstellungen.pauseBis + 1000, pi) else am.cancel(pi)
    }

    /** Das Netz geht, aber es kommt gar keine DNS-Antwort mehr: kurz aus dem Weg gehen statt das Internet zu sperren. */
    private fun ausfall() {
        if (app.lage.value.zustand != Zustand.AN) return
        Log.w(TAG, "Keine DNS-Antworten, zwei Minuten Pause")
        app.einstellungen.pauseBis = System.currentTimeMillis() + 120_000
        pausiere()
    }

    private fun tunnelKaputt(t: Tunnel) = haupt.post {
        if (tunnel !== t || beendet) return@post
        val jetzt = System.currentTimeMillis()
        neustarts.addLast(jetzt)
        while (neustarts.first() < jetzt - 60_000) neustarts.removeFirst()
        if (neustarts.size <= 3) baueAuf() else beende(Zustand.FEHLER)
    }

    // ---- Netz darunter ----

    private val netzRuf = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(n: Network, nc: NetworkCapabilities) =
            setzeNetz(Netz(n, netz?.takeIf { it.n == n }?.lp ?: verbindung.getLinkProperties(n), nc))
        override fun onLinkPropertiesChanged(n: Network, lp: LinkProperties) =
            setzeNetz(Netz(n, lp, netz?.takeIf { it.n == n }?.nc ?: verbindung.getNetworkCapabilities(n)))
        override fun onLost(n: Network) { if (netz?.n == n) setzeNetz(null) }
    }

    private val eigenerRuf = object : ConnectivityManager.NetworkCallback() {
        // Unser Netz bzw. das aktive: Hier zeigt sich ein fest eingestelltes „Privates DNS“.
        override fun onLinkPropertiesChanged(n: Network, lp: LinkProperties) =
            app.setzeLage { it.copy(privatesDns = lp.privateDnsServerName) }
    }

    private fun beobachte() {
        if (beobachtet || beendet) return
        beobachtet = true
        val anfrage = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build() // ohne VPN
        verbindung.registerBestMatchingNetworkCallback(anfrage, netzRuf, haupt)
        verbindung.registerDefaultNetworkCallback(eigenerRuf, haupt)
    }

    private fun setzeNetz(neu: Netz?) {
        val alt = netz; netz = neu
        val anmelden = neu?.nc?.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) == true
        val wesentlich = alt?.n != neu?.n || alt?.lp?.dnsServers != neu?.lp?.dnsServers || alt?.lp?.linkAddresses != neu?.lp?.linkAddresses
        if (wesentlich) weiter?.setze(leitung(), app.einstellungen.anbieter)
        if (app.lage.value.anmeldeseite != anmelden) { app.setzeLage { it.copy(anmeldeseite = anmelden) }; zeige() }
    }

    private fun leitung(): Leitung? {
        val n = netz?.n ?: aktivesNetz() ?: return null
        val lp = netz?.lp ?: verbindung.getLinkProperties(n)
        suchDomains = lp?.domains?.split(' ', ',')?.map { it.trim().trim('.').lowercase() }?.filter { it.isNotEmpty() } ?: emptyList()
        val adressen = lp?.linkAddresses?.map { it.address }.orEmpty()
        return object : Leitung {
            override val fabrik = n.socketFactory
            override val dnsServer = lp?.dnsServers.orEmpty()
            override val hatIpv6 = adressen.any { it is Inet6Address && !it.isLinkLocalAddress && it.address[0].toInt() and 0xfe != 0xfc }
            override val hatIpv4 = adressen.any { it is Inet4Address } || lp?.nat64Prefix != null
            override val anmeldeseite get() = netz?.nc?.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) == true
            override val geprueft get() = netz?.nc?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
            override fun binde(s: DatagramSocket) { protect(s); n.bindSocket(s) }
        }
    }

    @Suppress("DEPRECATION") // Nur für die ersten Millisekunden, bis der Rückruf kommt
    private fun aktivesNetz() = verbindung.allNetworks.firstOrNull {
        val c = verbindung.getNetworkCapabilities(it)
        c != null && !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    // ---- Tunnel ----

    private inner class Tunnel(private val fd: ParcelFileDescriptor, w: Weiterleitung) : Thread("tunnel") {
        @Volatile private var zu = false
        private val roh = fd.fileDescriptor
        // Ein wartendes read() würde den Tunnel auch nach close() offen halten. Darum poll() mit Weckleitung.
        private val wecken = Os.pipe()
        private val entscheider = Entscheider(
            filter = { app.listen.filter },
            weiter = w::frage,
            suchDomains = { suchDomains },
            beiBlock = { wer, name, t -> app.protokoll.blockiert(wer?.paket, name, t.liste.titel) },
        )

        override fun run() {
            val puffer = ByteArray(MTU)
            val warte = arrayOf(roh, wecken[0]).map { StructPollfd().apply { fd = it; events = OsConstants.POLLIN.toShort() } }.toTypedArray()
            var fehler = false
            try {
                while (!zu) {
                    try { Os.poll(warte, -1) } catch (x: ErrnoException) { if (x.errno == OsConstants.EINTR) continue else throw x }
                    if (zu) break
                    val ereignis = warte[0].revents.toInt()
                    if (ereignis and OsConstants.POLLIN == 0) { if (ereignis != 0) { fehler = true; break }; continue }
                    while (!zu) {
                        val n = try { Os.read(roh, puffer, 0, MTU) } catch (x: ErrnoException) { if (x.errno == OsConstants.EAGAIN) 0 else throw x }
                        if (n <= 0) break
                        try { paket(puffer, n) } catch (x: Exception) { Log.w(TAG, "Paket", x) }
                    }
                }
            } catch (x: Exception) { Log.w(TAG, "Tunnel", x); fehler = true }
            val gewollt = zu
            zu = true
            synchronized(wecken) { runCatching { fd.close() }; wecken.forEach { runCatching { Os.close(it) } } }
            if (fehler && !gewollt) tunnelKaputt(this)
        }

        private fun paket(p: ByteArray, n: Int) {
            if (Ip.protokoll(p, n) == Ip.TCP) { Ip.baueTcpAbsage(p, n)?.let(::schreibe); return }
            val u = Ip.leseUdp(p, n) ?: return
            if (u.zielPort != 53) return
            entscheider.bearbeite(u.inhalt, { wer(u) }) { schreibe(Ip.baueUdpAntwort(u, it)) }
        }

        private fun schreibe(p: ByteArray) {
            if (p.size <= MTU) synchronized(wecken) { if (!zu) try { Os.write(roh, p, 0, p.size) } catch (_: Exception) { } }
        }

        /** Wartet, bis der Tunnel wirklich weg ist. */
        fun schliesse() {
            synchronized(wecken) { if (!zu) { zu = true; runCatching { Os.write(wecken[1], byteArrayOf(1), 0, 1) } } }
            join(2000)
        }
    }

    private val namen = ConcurrentHashMap<Int, Entscheider.App>()

    private fun wer(u: UdpPaket): Entscheider.App? {
        val uid = runCatching {
            verbindung.getConnectionOwnerUid(OsConstants.IPPROTO_UDP, InetSocketAddress(u.quelle, u.quellPort), InetSocketAddress(u.ziel, u.zielPort))
        }.getOrDefault(-1)
        if (uid < 0) return null
        return namen.getOrPut(uid) {
            if (namen.size > 500) namen.clear()
            val pakete = if (uid % 100_000 < 10_000) listOf("android") else packageManager.getPackagesForUid(uid)?.sorted().orEmpty()
            Entscheider.App(uid, pakete)
        }
    }

    // ---- Ende ----

    /** Ein anderes VPN hat übernommen oder die Erlaubnis wurde entzogen. */
    override fun onRevoke() {
        Aufgaben.warteAufEnde(this)
        beende(Zustand.ANDERES_VPN)
    }

    private fun beende(z: Zustand) {
        if (beendet) return
        beendet = true
        haupt.removeCallbacks(weckruf); wecker(false)
        if (beobachtet) { runCatching { verbindung.unregisterNetworkCallback(netzRuf) }; runCatching { verbindung.unregisterNetworkCallback(eigenerRuf) } }
        arbeit.execute { tunnel?.schliesse(); tunnel = null; weiter?.beende(); runCatching { app.protokoll.schreibe() } }
        arbeit.shutdown()
        app.setzeLage { it.copy(zustand = z, pauseBis = 0, rueckfall = false, anmeldeseite = false) }
        if (z == Zustand.FEHLER) Hinweise.ausgefallen(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        beende(Zustand.AUS)
        dienst = null
        super.onDestroy()
    }

    private fun zeige() { if (!beendet) Hinweise.aktualisiere(this, app.lage.value) }

    companion object {
        private const val TAG = "GlasSchutz"
        private const val EIGENE = "10.111.222.1"
        private const val DNS_SERVER = "10.111.222.2"
        private const val MTU = 8192
        const val PAUSE_MS = 5 * 60_000L
        const val START = "start"; const val STOP = "stop"; const val PAUSE = "pause"; const val WEITER = "weiter"
        /** Tunnel neu aufbauen, z. B. nach geänderten App-Ausnahmen oder neuem DNS-Anbieter. */
        const val NEU = "neu"
        private var dienst: SchutzDienst? = null
        val laeuft get() = dienst?.beendet == false

        fun befehl(c: Context, was: String) {
            c.startForegroundService(Intent(c, SchutzDienst::class.java).setAction(was))
        }
    }
}
