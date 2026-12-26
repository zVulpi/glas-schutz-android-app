package io.github.zvulpi.glasschutz.kern

import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet6Address
import java.net.InetAddress
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.SocketFactory

enum class Anbieter(val titel: String, val info: String, val host: String, val adressen: List<String>) {
    QUAD9("Quad9", "Stiftung, Schweiz. Sperrt auch Schadseiten.", "dns.quad9.net",
        listOf("9.9.9.9", "149.112.112.112", "2620:fe::fe", "2620:fe::9")),
    MULLVAD("Mullvad", "VPN-Anbieter, Schweden", "dns.mullvad.net", listOf("194.242.2.2", "2a07:e340::2")),
    DNS4EU("DNS4EU", "EU-Projekt, ungefiltert", "unfiltered.joindns4.eu", listOf("86.54.11.100", "86.54.11.200", "2a13:1001::86:54:11:100")),
    DIGIGES("Digitale Gesellschaft", "Verein, Schweiz", "dns.digitale-gesellschaft.ch", listOf("185.95.218.42", "185.95.218.43", "2a05:fc84::42")),
    CLOUDFLARE("Cloudflare", "Konzern, USA. Meist schnell.", "cloudflare-dns.com",
        listOf("1.1.1.1", "1.0.0.1", "2606:4700:4700::1111", "2606:4700:4700::1001"));

    val url get() = "https://$host/dns-query"
}

/** Das Netz unter dem Tunnel (WLAN oder Mobilfunk), ohne Android-Typen, damit es prüfbar bleibt. */
interface Leitung {
    val fabrik: SocketFactory
    val dnsServer: List<InetAddress>
    val hatIpv6: Boolean
    val hatIpv4: Boolean
    val anmeldeseite: Boolean
    val geprueft: Boolean
    fun binde(s: DatagramSocket)
}

/**
 * Schickt erlaubte Anfragen verschlüsselt (DNS über HTTPS) weiter. Nur wenn der Anbieter nicht erreichbar ist,
 * das Netz aber funktioniert, übernimmt für kurze Zeit der DNS-Server des Netzes. Tracker bleiben auch dann blockiert.
 */
class Weiterleitung(
    private val beiRueckfall: (Boolean) -> Unit = {},
    private val beiAusfall: () -> Unit = {},
    private val uhr: () -> Long = { System.nanoTime() / 1_000_000 },
    private val klient: OkHttpClient = OkHttpClient(),
    private val port: Int = 53,
) {
    private class Stand(val leitung: Leitung, val anbieter: Anbieter, val eins: OkHttpClient, val zwei: OkHttpClient)

    private val fabrik = ThreadFactory { r -> Thread(r, "dns").apply { isDaemon = true } }
    private val arbeiter = ThreadPoolExecutor(0, 32, 20, TimeUnit.SECONDS, SynchronousQueue(), fabrik, ThreadPoolExecutor.DiscardPolicy())
    private val aufraeumer = Executors.newSingleThreadExecutor(fabrik)
    private val wecker = ScheduledThreadPoolExecutor(1, fabrik).apply {
        removeOnCancelPolicy = true; setKeepAliveTime(20, TimeUnit.SECONDS); allowCoreThreadTimeOut(true)
    }

    @Volatile private var stand: Stand? = null
    @Volatile private var klartextBis = 0L
    @Volatile var rueckfall = false; private set
    private val fehlschlaege = AtomicInteger()
    @Volatile private var ersterFehler = 0L

    @Synchronized
    fun setze(leitung: Leitung?, anbieter: Anbieter) {
        val alt = stand
        stand = leitung?.let { l ->
            val adressen = anbieter.adressen.map { InetAddress.getByName(it) }
                .filter { if (it is Inet6Address) l.hatIpv6 else (l.hatIpv4 || !l.hatIpv6) }
                .ifEmpty { anbieter.adressen.map { InetAddress.getByName(it) } }
            fun neu() = klient.newBuilder()
                .socketFactory(l.fabrik)
                .dns { if (it == anbieter.host) adressen else throw IOException("fremder Name") }
                .connectionPool(ConnectionPool(1, 90, TimeUnit.SECONDS))
                .dispatcher(Dispatcher().apply { maxRequests = 128; maxRequestsPerHost = 128 })
                .connectTimeout(2500, TimeUnit.MILLISECONDS)
                .callTimeout(4000, TimeUnit.MILLISECONDS)
                .followRedirects(false)
                .cache(null)
                .build()
            Stand(l, anbieter, neu(), neu())
        }
        klartextBis = 0; fehlschlaege.set(0)
        melde(false)
        if (alt != null) aufraeumer.execute { schliesse(alt) }
    }

    private fun schliesse(s: Stand) = listOf(s.eins, s.zwei).forEach {
        runCatching { it.dispatcher.cancelAll(); it.connectionPool.evictAll(); it.dispatcher.executorService.shutdown() }
    }

    /** [fertig] wird genau einmal aufgerufen, mit der Antwort (passende ID) oder null. */
    fun frage(anfrage: ByteArray, f: Frage, lokal: Boolean, fertig: (ByteArray?) -> Unit) = frage(anfrage, f, lokal, 2, fertig)

    private fun frage(anfrage: ByteArray, f: Frage, lokal: Boolean, versuche: Int, fertig: (ByteArray?) -> Unit) {
        val s = stand ?: return fertig(null)
        val einmal = AtomicBoolean()
        fun ende(r: ByteArray?) { if (einmal.compareAndSet(false, true)) fertig(r) }

        if (lokal || s.leitung.anmeldeseite) return klartext(s, anfrage, f) { r ->
            // Namen aus dem eigenen Netz und Antworten von Anmeldeseiten nicht lange merken
            ende(r?.let { Dns.begrenzeTtl(it, if (s.leitung.anmeldeseite) 0 else 60) })
        }
        if (klartextBis != 0L) {
            fun rueck(r: ByteArray?) { if (stand === s) { if (r == null) schlecht(s) else fehlschlaege.set(0) }; ende(r) }
            if (uhr() < klartextBis) return klartext(s, anfrage, f, ::rueck)
            klartextBis = uhr() + SONDE // eine Anfrage prüft, ob der Anbieter wieder da ist
            doh(s.eins, s, anfrage, f) { r -> if (r != null) { klartextBis = 0; gut() } }
            return klartext(s, anfrage, f, ::rueck)
        }

        val offen = AtomicInteger(1)
        val zweiter = AtomicBoolean()
        fun ergebnis(r: ByteArray?) {
            if (r != null) { gut(); ende(r) }
            else if (offen.decrementAndGet() == 0) {
                if (einmal.get()) return
                // Netz oder Anbieter hat gewechselt: verschlüsselt über das neue wiederholen, nicht unverschlüsselt über das alte
                if (stand !== s) return if (versuche > 0) frage(anfrage, f, lokal, versuche - 1, ::ende) else ende(null)
                klartext(s, anfrage, f) { k ->
                    if (k != null && stand === s) { klartextBis = uhr() + SONDE; fehlschlaege.set(0); melde(true) }
                    else if (k == null && stand === s) schlecht(s)
                    ende(k)
                }
            }
        }
        fun nachfassen() {
            if (einmal.get() || !zweiter.compareAndSet(false, true)) return
            offen.incrementAndGet()
            doh(s.zwei, s, anfrage, f, ::ergebnis)
        }
        // Hängt die Verbindung (z. B. nach einem Funkloch), hilft eine frische.
        val timer = runCatching {
            wecker.schedule({ if (!einmal.get()) { nachfassen(); s.eins.connectionPool.evictAll() } }, 1200, TimeUnit.MILLISECONDS)
        }.getOrNull()
        doh(s.eins, s, anfrage, f) { r ->
            timer?.cancel(false)
            if (r == null) nachfassen()
            ergebnis(r)
        }
    }

    private fun gut() { fehlschlaege.set(0); if (klartextBis == 0L) melde(false) }

    private fun schlecht(s: Stand) {
        if (!s.leitung.geprueft) return
        val jetzt = uhr()
        if (fehlschlaege.incrementAndGet() == 1) ersterFehler = jetzt
        else if (fehlschlaege.get() >= 8 && jetzt - ersterFehler > 20_000) { fehlschlaege.set(0); beiAusfall() }
    }

    private fun melde(an: Boolean) { if (rueckfall != an) { rueckfall = an; beiRueckfall(an) } }

    private fun doh(k: OkHttpClient, s: Stand, anfrage: ByteArray, f: Frage, fertig: (ByteArray?) -> Unit) {
        val r = Request.Builder().url(s.anbieter.url)
            .header("accept", TYP.toString()).header("user-agent", "")
            .post(Dns.mitId(anfrage, 0).toRequestBody(TYP)).build()
        k.newCall(r).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = fertig(null)
            override fun onResponse(call: Call, response: Response) {
                val b = runCatching {
                    response.use { if (it.code == 200) it.body.bytes() else null }
                }.getOrNull()
                fertig(if (b != null && Dns.istAntwort(b, 0)) Dns.mitId(b, f.id) else null)
            }
        })
    }

    private fun klartext(s: Stand, anfrage: ByteArray, f: Frage, fertig: (ByteArray?) -> Unit) {
        val einmal = AtomicBoolean()
        fun ende(r: ByteArray?) { if (einmal.compareAndSet(false, true)) fertig(r) }
        arbeiter.execute {
            for (server in s.leitung.dnsServer.take(3)) {
                val r = runCatching {
                    DatagramSocket().use { d ->
                        s.leitung.binde(d)
                        d.soTimeout = 1500
                        d.connect(server, port)
                        d.send(DatagramPacket(anfrage, anfrage.size))
                        val p = DatagramPacket(ByteArray(4096), 4096)
                        var a: ByteArray
                        do { d.receive(p); a = p.data.copyOf(p.length) } while (!Dns.istAntwort(a, f.id))
                        a
                    }
                }.getOrNull()
                if (r != null) return@execute ende(r)
            }
            ende(null)
        }
    }

    fun beende() {
        val alt = synchronized(this) { stand.also { stand = null } }
        if (alt != null) aufraeumer.execute { schliesse(alt) }
        aufraeumer.shutdown(); arbeiter.shutdown(); wecker.shutdownNow()
    }

    companion object {
        private val TYP = "application/dns-message".toMediaType()
        private const val SONDE = 30_000L
    }
}
