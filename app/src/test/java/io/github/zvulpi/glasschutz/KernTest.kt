package io.github.zvulpi.glasschutz

import io.github.zvulpi.glasschutz.kern.*
import io.github.zvulpi.glasschutz.kern.Dns
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPInputStream
import javax.net.SocketFactory
import kotlin.concurrent.thread
import kotlin.random.Random

private val ordner = File("src/main/assets/listen")
private fun menge(l: Liste) = AdressMenge.ausText(GZIPInputStream(File(ordner, "${l.datei}.bin").inputStream()))
private val echte by lazy { Liste.entries.associateWith(::menge) }
fun echterFilter(s: Stufe, a: Ausnahmen = Ausnahmen()) = Filter(s.listen.map { it to echte.getValue(it) }, Filter.leseFrei(File(ordner, "frei.txt").readText(), s), a)

/** Antwort mit beliebigen Einträgen: Typ und Daten. */
fun antwort(frage: ByteArray, ttl: Int, vararg e: Pair<Int, ByteArray>): ByteArray {
    val f = Dns.leseFrage(frage)!!
    val o = ByteArrayOutputStream(); val d = DataOutputStream(o)
    d.writeShort(f.id); d.writeShort(0x8180); d.writeShort(1); d.writeShort(e.size); d.writeInt(0)
    d.write(frage, 12, f.ende - 12)
    e.forEach { (t, b) -> d.writeShort(0xc00c); d.writeShort(t); d.writeShort(1); d.writeInt(ttl); d.writeShort(b.size); d.write(b) }
    return o.toByteArray()
}
fun name(n: String) = Dns.baueFrage(n, 1).let { it.copyOfRange(12, it.size - 4) }
val IP = byteArrayOf(1, 2, 3, 4)
private fun ttl(m: ByteArray) = Dns.leseFrage(byteArrayOf(m[0], m[1], 0) + m.drop(3))!!.ende.let { (Ip.u16(m, it + 6) shl 16) or Ip.u16(m, it + 8) }

class DnsTest {
    private fun paket(proto: Int, inhalt: ByteArray): ByteArray {
        val p = ByteArray(20 + inhalt.size); p[0] = 0x45; Ip.put16(p, 2, p.size); p[8] = 64; p[9] = proto.toByte()
        byteArrayOf(10, 111, -34, 1).copyInto(p, 12); byteArrayOf(10, 111, -34, 2).copyInto(p, 16); inhalt.copyInto(p, 20); return p
    }
    private fun summe(b: ByteArray, von: Int, start: Long = 0): Int {
        var s = start; var i = von
        while (i < b.size) { s += ((b[i].toInt() and 255) shl 8) + (if (i + 1 < b.size) b[i + 1].toInt() and 255 else 0); i += 2 }
        while (s shr 16 != 0L) s = (s and 0xffff) + (s shr 16)
        return s.toInt()
    }

    @Test fun udpHinUndZurueck() {
        val q = Dns.baueFrage("WWW.Example.com", Dns.AAAA, 77)
        val udp = ByteArray(8 + q.size); Ip.put16(udp, 0, 40000); Ip.put16(udp, 2, 53); Ip.put16(udp, 4, udp.size); q.copyInto(udp, 8)
        val u = Ip.leseUdp(paket(Ip.UDP, udp), 20 + udp.size)!!
        val f = Dns.leseFrage(u.inhalt)!!
        assertEquals("www.example.com", f.name); assertEquals(77, f.id); assertEquals(Dns.AAAA, f.typ)
        for (extra in 0..1) { // gerade und ungerade Länge
            val r = Ip.baueUdpAntwort(u, Dns.blockiert(u.inhalt, f, 20) + ByteArray(extra))
            assertEquals(0xffff, summe(r.copyOf(20), 0))
            assertEquals(0xffff, summe(r, 20, summe(r.copyOfRange(12, 20), 0).toLong() + 17 + r.size - 20))
            val z = Ip.leseUdp(r, r.size)!!
            assertEquals(40000, z.zielPort); assertEquals(53, z.quellPort); assertEquals(u.quelle, z.ziel)
        }
    }

    @Test fun tcpWirdSofortAbgelehnt() {
        val syn = ByteArray(20); Ip.put16(syn, 0, 5555); Ip.put16(syn, 2, 853); syn[7] = 9; syn[12] = 0x50; syn[13] = 2
        val p = paket(Ip.TCP, syn); val r = Ip.baueTcpAbsage(p, p.size)!!
        assertEquals(0x14, r[33].toInt()); assertEquals(10, r[31].toInt()); assertEquals(853, Ip.u16(r, 20))
        assertEquals(0xffff, summe(r, 20, summe(r.copyOfRange(12, 20), 0).toLong() + 6 + 20))
        assertNull("Auf eine Absage folgt keine Absage", Ip.baueTcpAbsage(r, r.size))
    }

    @Test fun blockierteAntworten() {
        fun b(t: Int) = Dns.baueFrage("t.example", t, 5).let { Dns.blockiert(it, Dns.leseFrage(it)!!, 20) }
        assertTrue(b(Dns.A).takeLast(4).all { it == 0.toByte() }); assertEquals(1, Ip.u16(b(Dns.A), 6)); assertEquals(20, ttl(b(Dns.A)))
        assertEquals(16, Ip.u16(b(Dns.AAAA), b(Dns.AAAA).size - 18))
        assertEquals("HTTPS-Einträge: leer", 0, Ip.u16(b(65), 6)); assertEquals(1, Ip.u16(b(65), 8))
    }

    @Test fun cnameUndTtl() {
        val q = Dns.baueFrage("a.shop.de", 1, 3)
        val r = antwort(q, 3600, Dns.CNAME to name("Track.Evil.com"), Dns.A to IP)
        assertEquals(listOf("track.evil.com"), Dns.cnameZiele(r))
        assertEquals(0, ttl(Dns.begrenzeTtl(r, 0)))
    }

    @Test fun kaputtePaketeSchadenNicht() {
        val z = Random(1); val gut = antwort(Dns.baueFrage("a.shop.de", 1, 3), 60, Dns.CNAME to name("x.y.z"), Dns.A to IP)
        repeat(200_000) {
            val b = if (it % 2 == 0) z.nextBytes(z.nextInt(80)) else gut.copyOf(z.nextInt(1, gut.size + 1)).also { b -> repeat(3) { b[z.nextInt(b.size)] = z.nextInt().toByte() } }
            Dns.leseFrage(b); Dns.cnameZiele(b); Dns.begrenzeTtl(b, 1); Ip.leseUdp(b, b.size); Ip.baueTcpAbsage(b, b.size)
        }
        val schleife = ByteArray(12) + byteArrayOf(0xc0.toByte(), 12, 0, 1, 0, 1); schleife[5] = 1
        assertNull(Dns.leseFrage(schleife))
    }
}

class FilterTest {
    @Test fun wichtigesBleibtFrei() {
        val f = echterFilter(Stufe.AUSGEWOGEN)
        val wichtig = """accounts.google.com oauth2.googleapis.com www.googleapis.com fcm.googleapis.com mtalk.google.com firebaseinstallations.googleapis.com
            connectivitycheck.gstatic.com connect.rom.miui.com pay.google.com www.paypal.com c.paypal.com t.paypal.com js.stripe.com m.stripe.com r.stripe.com
            checkout.klarna.com live.adyen.com centinelapi.cardinalcommerce.com appleid.apple.com login.microsoftonline.com login.live.com graph.facebook.com
            graph.instagram.com i.instagram.com www.recaptcha.net hcaptcha.com challenges.cloudflare.com client-api.arkoselabs.com youtubei.googleapis.com
            i.ytimg.com rr1---sn-4g5e6nzs.googlevideo.com s.youtube.com jnn-pa.googleapis.com www.tiktok.com api16-normal-no1a.tiktokv.eu v16m.tiktokcdn-eu.com
            p16-sign-va.tiktokcdn.com webcast.tiktok.com mssdk.tiktokv.com frontier16-normal-no1a.tiktokv.eu verification-va.tiktokv.com account.xiaomi.com
            api.xmpush.xiaomi.com resolver.msg.xiaomi.net push.services.mozilla.com onesignal.com nflxvideo.net spclient.wg.spotify.com app.link onelink.me
            firebaseremoteconfig.googleapis.com cdn.cookielaw.org consent.cookiebot.com app.usercentrics.eu play.googleapis.com android.clients.google.com
            graph.whatsapp.com g.whatsapp.net web.telegram.org www.sparkasse.de www.dkb.de www.amazon.de www.ebay.de""".split(Regex("\\s+"))
        assertEquals(emptyList<String>(), wichtig.filter { f.pruefe(it) != null })
        val streng = echterFilter(Stufe.STRENG)
        val immer = Regex("[a-z0-9.-]+").let { r -> File(ordner, "frei.txt").readText().substringAfter("[immer]").substringBefore("[ausgewogen]").lines().filter(r::matches) }
        assertTrue(immer.size > 40); assertEquals(emptyList<String>(), immer.filter { streng.pruefe(it) != null })
    }

    @Test fun trackerSindBlockiert() {
        val tracker = """analytics.tiktok.com business-api.tiktok.com log.tiktokv.com mon.tiktokv.com ads.tiktok.com analytics-i18n.tiktok.com data.mistat.xiaomi.com sdkconfig.ad.xiaomi.com
            tracking.intl.miui.com app-measurement.com www.google-analytics.com googleads.g.doubleclick.net pagead2.googlesyndication.com""".split(Regex("\\s+"))
        for (s in Stufe.entries) assertEquals(emptyList<String>(), tracker.filter { echterFilter(s).pruefe(it) == null })
        assertNull(echterFilter(Stufe.AUSGEWOGEN).pruefe("sentry.io")); assertNotNull(echterFilter(Stufe.STRENG).pruefe("sentry.io"))
        assertNotNull(echterFilter(Stufe.STRENG).pruefe("mozilla.cloudflare-dns.com"))
    }

    @Test fun unteradressenAberKeineAehnlichen() {
        val m = AdressMenge.aus(sequenceOf("bad.com", "x.good.org"))
        for ((n, e) in mapOf("bad.com" to true, "a.b.bad.com" to true, "notbad.com" to false, "com" to false, "good.org" to false, "a.x.good.org" to true, "" to false)) assertEquals(n, e, m.enthaelt(n))
        assertEquals("bad.com", "a.b.bad.com".substring(m.treffer("a.b.bad.com")))
    }

    @Test fun pruefwerteStimmenMitEinfacherSucheUeberein() {
        val namen = GZIPInputStream(File(ordner, "light.bin").inputStream()).bufferedReader().readLines().filter { it[0] != '#' }
        val s = namen.toHashSet(); val m = echte.getValue(Liste.LIGHT); val z = Random(2)
        fun einfach(n: String): Boolean { var x = n; while (true) { if (x in s) return true; val p = x.indexOf('.'); if (p < 0) return false; x = x.substring(p + 1) } }
        repeat(200_000) {
            val n = namen[z.nextInt(namen.size)].let { n -> when (it % 4) { 0 -> n; 1 -> "a$it.$n"; 2 -> "q$n"; else -> n.substringAfter('.') } }
            assertEquals(n, einfach(n), m.enthaelt(n))
        }
    }

    @Test fun speichernUndKaputteListen() {
        val d = File.createTempFile("liste", null)
        echte.getValue(Liste.TIKTOK).speichere(d)
        assertTrue(AdressMenge.lade(d)!!.enthaelt("log.tiktokv.com"))
        d.writeText("kaputt"); assertNull(AdressMenge.lade(d))
        assertThrows(IllegalArgumentException::class.java) { AdressMenge.ausText("<html>\n<body>".byteInputStream()) }
    }

    @Test fun lokaleNamen() {
        for (n in listOf("drucker", "fritz.box", "nas.fritz.box", "x.local", "5.1.168.192.in-addr.arpa", "wiki.firma.de")) assertTrue(n, Lokal.istLokal(n, listOf("firma.de")))
        for (n in listOf("example.com", "box.com", "firma.de.com")) assertFalse(n, Lokal.istLokal(n, listOf("firma.de")))
    }

    @Test fun tempo() {
        val f = echterFilter(Stufe.STRENG); val q = List(1000) { Dns.baueFrage("host$it.sub.example.com", 1) }
        repeat(50) { q.forEach { f.pruefe(Dns.leseFrage(it)!!.name) } }
        val t = System.nanoTime(); repeat(100) { q.forEach { f.pruefe(Dns.leseFrage(it)!!.name) } }
        val ns = (System.nanoTime() - t) / 100_000
        println("MESSUNG Prüfung einer Anfrage: $ns ns"); assertTrue(ns < 50_000)
    }
}

class EntscheiderTest {
    private val gesehen = mutableListOf<String>(); private var weitergeleitet = 0
    private fun lauf(n: String, paket: String?, regeln: Map<String, Set<String>> = emptyMap(), stufe: Stufe = Stufe.AUSGEWOGEN, r: (ByteArray) -> ByteArray? = { antwort(it, 300, Dns.A to IP) }): ByteArray {
        val antworten = mutableListOf<ByteArray>(); val f = echterFilter(stufe, Ausnahmen(regeln))
        Entscheider({ f }, { q, _, _, z -> weitergeleitet++; z(r(q)) }, { emptyList() }, { a, x, _ -> gesehen += "${a?.paket}:$x" })
            .bearbeite(Dns.baueFrage(n, 1, 9), { paket?.let { Entscheider.App(1, listOf(it)) } }) { antworten += it }
        assertEquals("genau eine Antwort", 1, antworten.size); assertEquals(9, Ip.u16(antworten[0], 0)); return antworten[0]
    }
    private fun blockiert(m: ByteArray) = m.takeLast(4).all { it == 0.toByte() }

    @Test fun blockiertUndMerkt() { assertTrue(blockiert(lauf("log.tiktokv.com", "app.a"))); assertEquals(listOf("app.a:log.tiktokv.com"), gesehen); assertEquals(0, weitergeleitet) }
    @Test fun erlaubtLaeuftDurch() { val m = lauf("example.com", "app.a"); assertFalse(blockiert(m)); assertEquals(300, ttl(m)); assertTrue(gesehen.isEmpty()) }

    @Test fun ausnahmeFuerEineApp() {
        val r = mapOf("log.tiktokv.com" to setOf("app.a"))
        val a = lauf("log.tiktokv.com", "app.a", r); assertFalse(blockiert(a)); assertEquals("darf nicht in Androids Zwischenspeicher", 0, ttl(a))
        val b = lauf("log.tiktokv.com", "app.b", r); assertTrue(blockiert(b)); assertEquals(0, ttl(b))
        assertTrue(blockiert(lauf("log.tiktokv.com", null, r)))
    }
    @Test fun ausnahmeUeberall() { val r = mapOf("tiktokv.com" to setOf("*")); assertFalse(blockiert(lauf("log.tiktokv.com", null, r))); assertTrue(blockiert(lauf("analytics.tiktok.com", null, r))) }

    @Test fun getarnterTracker() {
        val r: (ByteArray) -> ByteArray? = { antwort(it, 300, Dns.CNAME to name("x.google-analytics.com"), Dns.A to IP) }
        assertTrue(blockiert(lauf("metrik.shop.de", "app.a", r = r))); assertEquals(listOf("app.a:metrik.shop.de"), gesehen)
        assertFalse("freie Adresse bleibt frei", blockiert(lauf("accounts.google.com", "app.a", r = r)))
        assertFalse(blockiert(lauf("metrik.shop.de", "app.a", mapOf("metrik.shop.de" to setOf("*")), r = r)))
        assertFalse(blockiert(lauf("metrik.shop.de", "app.a", mapOf("google-analytics.com" to setOf("app.a")), r = r)))
    }
    @Test fun keineAntwortIstServfail() = assertEquals(Dns.SERVFAIL, Dns.antwortCode(lauf("example.com", null) { null }))
    @Test fun firefoxZeichenUndProbe() { assertEquals(Dns.NXDOMAIN, Dns.antwortCode(lauf("use-application-dns.net", null))); assertTrue(blockiert(lauf(Entscheider.PROBE, null))); assertEquals(0, weitergeleitet) }
}

class WeiterleitungTest {
    /** Kleiner DNS-Server, der das Netz-DNS spielt. */
    private class NetzDns : AutoCloseable {
        val s = DatagramSocket(0, InetAddress.getLoopbackAddress()); val zahl = AtomicInteger(); @Volatile var stumm = false
        init { thread(isDaemon = true) { runCatching { while (true) { val p = DatagramPacket(ByteArray(1500), 1500); s.receive(p); zahl.incrementAndGet(); if (!stumm) { val r = antwort(p.data.copyOf(p.length), 900, Dns.A to IP); s.send(DatagramPacket(r, r.size, p.socketAddress)) } } } } }
        override fun close() = s.close()
    }
    private class L(override val anmeldeseite: Boolean = false, override val geprueft: Boolean = true) : Leitung {
        override val fabrik: SocketFactory = SocketFactory.getDefault(); override val dnsServer = listOf(InetAddress.getLoopbackAddress()); override val hatIpv6 = false; override val hatIpv4 = true
        override fun binde(s: DatagramSocket) = Unit
    }
    private val zeit = java.util.concurrent.atomic.AtomicLong(1000)
    private val rueck = java.util.Collections.synchronizedList(mutableListOf<Boolean>()); private val ausfaelle = AtomicInteger(); private val dohZahl = AtomicInteger()
    @Volatile private var doh: (Int) -> Unit = {}
    private val klient = OkHttpClient.Builder().addInterceptor { c ->
        doh(dohZahl.incrementAndGet())
        val b = okio.Buffer().also { c.request().body!!.writeTo(it) }.readByteArray()
        assertEquals("ID 0 nach außen", 0, Ip.u16(b, 0)); assertEquals("", c.request().header("user-agent"))
        Response.Builder().request(c.request()).protocol(Protocol.HTTP_2).code(200).message("").body(antwort(b, 300, Dns.A to byteArrayOf(9, 9, 9, 9)).toResponseBody("application/dns-message".toMediaType())).build()
    }.build()
    private fun mit(l: Leitung = L(), t: (Weiterleitung, NetzDns) -> Unit) = NetzDns().use { d ->
        val w = Weiterleitung({ rueck += it }, { ausfaelle.incrementAndGet() }, { zeit.get() }, klient, d.s.localPort); w.setze(l, Anbieter.QUAD9); try { t(w, d) } finally { w.beende() }
    }
    private fun Weiterleitung.f(n: String = "example.com", lokal: Boolean = false): ByteArray? {
        val z = CompletableFuture<ByteArray?>(); val q = Dns.baueFrage(n, 1, 4711); frage(q, Dns.leseFrage(q)!!, lokal) { assertTrue("nur einmal", z.complete(it)) }; return z.get(12, TimeUnit.SECONDS)
    }
    private fun ByteArray?.quelle() = this!!.last().toInt()

    @Test fun normalNurVerschluesselt() = mit { w, d -> val r = w.f()!!; assertEquals(9, r.quelle()); assertEquals(4711, Ip.u16(r, 0)); assertEquals(0, d.zahl.get()) }
    @Test fun lokalesAnsNetz() = mit { w, d -> assertEquals(4, w.f("nas.fritz.box", true).quelle()); assertEquals(0, dohZahl.get()); assertEquals(1, d.zahl.get()) }
    @Test fun anmeldeseiteOhneMerken() = mit(L(anmeldeseite = true)) { w, _ -> val r = w.f()!!; assertEquals(4, r.quelle()); assertEquals(0, ttl(r)); assertEquals(0, dohZahl.get()) }

    @Test fun einAussetzerBleibtVerschluesselt() = mit { w, d -> doh = { if (it == 1) throw IOException() }; assertEquals(9, w.f().quelle()); assertEquals(0, d.zahl.get()); assertTrue(rueck.isEmpty()) }
    @Test fun haengendeVerbindung() = mit { w, d ->
        doh = { if (it == 1) Thread.sleep(3500) }
        val t = System.nanoTime(); assertEquals(9, w.f().quelle()); val ms = (System.nanoTime() - t) / 1_000_000
        assertTrue("$ms ms", ms in 1000..2500); assertEquals(0, d.zahl.get())
    }

    @Test fun rueckfallUndZurueck() = mit { w, d ->
        doh = { throw IOException() }
        assertEquals(4, w.f().quelle()); assertEquals(listOf(true), rueck.toList()); assertTrue(w.rueckfall)
        val vorher = dohZahl.get(); assertEquals(4, w.f().quelle()); assertEquals("keine Dauerversuche", vorher, dohZahl.get())
        zeit.addAndGet(31_000); assertEquals(4, w.f().quelle()); Thread.sleep(200); assertTrue(w.rueckfall)
        doh = {}; zeit.addAndGet(31_000); w.f(); Thread.sleep(300); assertFalse(w.rueckfall); assertEquals(listOf(true, false), rueck.toList())
        val n = d.zahl.get(); assertEquals(9, w.f().quelle()); assertEquals(n, d.zahl.get())
    }

    @Test fun netzwechselSetztZurueck() = mit { w, d -> doh = { throw IOException() }; w.f(); assertTrue(w.rueckfall); doh = {}; w.setze(L(), Anbieter.CLOUDFLARE); assertFalse(w.rueckfall); assertEquals(9, w.f().quelle())
        w.setze(null, Anbieter.QUAD9); assertNull("ohne Netz sofort Bescheid", w.f()) }

    @Test fun wechselMittenInDerAnfrage() = mit { w, d ->
        doh = { if (it == 1) { w.setze(L(), Anbieter.QUAD9); throw IOException() } }
        assertEquals("wird verschlüsselt wiederholt", 9, w.f().quelle()); assertEquals(0, d.zahl.get())
    }

    @Test fun ausfallImRueckfallGibtFrei() = mit { w, d ->
        doh = { throw IOException() }; w.f(); assertTrue(w.rueckfall); d.stumm = true
        repeat(4) { assertNull(w.f()) }; assertEquals(0, ausfaelle.get())
        zeit.addAndGet(21_000); repeat(5) { assertNull(w.f()) }; assertEquals(1, ausfaelle.get())
    }

    @Test fun totalausfallGibtFrei() = mit { w, d ->
        doh = { throw IOException() }; d.stumm = true
        repeat(4) { assertNull(w.f()) }; assertEquals(0, ausfaelle.get()); assertFalse(w.rueckfall)
        zeit.addAndGet(21_000); repeat(5) { assertNull(w.f()) }; assertEquals(1, ausfaelle.get())
    }
}
