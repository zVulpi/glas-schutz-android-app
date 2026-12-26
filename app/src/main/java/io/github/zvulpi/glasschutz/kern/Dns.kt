package io.github.zvulpi.glasschutz.kern

import java.io.ByteArrayOutputStream
import java.net.InetAddress

/** Ein UDP-Paket aus dem Tunnel. */
class UdpPaket(
    val quelle: InetAddress, val quellPort: Int,
    val ziel: InetAddress, val zielPort: Int,
    val inhalt: ByteArray,
)

/** IPv4-Pakete lesen und bauen. Im Tunnel kommt nur an, was an den virtuellen DNS-Server geht. */
object Ip {
    const val UDP = 17
    const val TCP = 6

    fun u16(b: ByteArray, i: Int) = (b[i].toInt() and 0xff shl 8) or (b[i + 1].toInt() and 0xff)
    fun put16(b: ByteArray, i: Int, v: Int) { b[i] = (v ushr 8).toByte(); b[i + 1] = v.toByte() }
    private fun u32(b: ByteArray, i: Int) = (u16(b, i).toLong() shl 16) or u16(b, i + 2).toLong()
    private fun put32(b: ByteArray, i: Int, v: Long) { put16(b, i, (v ushr 16).toInt() and 0xffff); put16(b, i + 2, v.toInt() and 0xffff) }

    fun protokoll(p: ByteArray, laenge: Int): Int =
        if (laenge >= 20 && p[0].toInt() and 0xf0 == 0x40) p[9].toInt() and 0xff else -1

    fun leseUdp(p: ByteArray, laenge: Int): UdpPaket? {
        if (protokoll(p, laenge) != UDP) return null
        val kopf = (p[0].toInt() and 0xf) * 4
        val gesamt = u16(p, 2)
        if (kopf < 20 || gesamt > laenge || gesamt < kopf + 8) return null
        if (u16(p, 6) and 0x3fff != 0) return null // Fragmente
        val udpLaenge = u16(p, kopf + 4)
        if (udpLaenge < 8 || kopf + udpLaenge > gesamt) return null
        return UdpPaket(
            InetAddress.getByAddress(p.copyOfRange(12, 16)), u16(p, kopf),
            InetAddress.getByAddress(p.copyOfRange(16, 20)), u16(p, kopf + 2),
            p.copyOfRange(kopf + 8, kopf + udpLaenge),
        )
    }

    /** Antwort auf [frage]: Absender und Empfänger getauscht. */
    fun baueUdpAntwort(frage: UdpPaket, inhalt: ByteArray): ByteArray {
        val p = ByteArray(28 + inhalt.size)
        ipKopf(p, UDP, frage.ziel.address, frage.quelle.address)
        put16(p, 20, frage.zielPort); put16(p, 22, frage.quellPort)
        put16(p, 24, 8 + inhalt.size)
        inhalt.copyInto(p, 28)
        val s = pruefsumme(p, UDP)
        put16(p, 26, if (s == 0) 0xffff else s)
        return p
    }

    /** Lehnt TCP (z. B. Androids Probe auf DNS-über-TLS) sofort ab, statt auf ein Timeout warten zu lassen. */
    fun baueTcpAbsage(p: ByteArray, laenge: Int): ByteArray? {
        if (protokoll(p, laenge) != TCP) return null
        val kopf = (p[0].toInt() and 0xf) * 4
        val gesamt = u16(p, 2)
        if (gesamt > laenge || gesamt < kopf + 20) return null
        val flags = p[kopf + 13].toInt()
        if (flags and 0x04 != 0) return null
        val daten = gesamt - kopf - ((p[kopf + 12].toInt() ushr 4) and 0xf) * 4
        if (daten < 0) return null
        val r = ByteArray(40)
        ipKopf(r, TCP, p.copyOfRange(16, 20), p.copyOfRange(12, 16))
        put16(r, 20, u16(p, kopf + 2)); put16(r, 22, u16(p, kopf))
        r[32] = 0x50
        if (flags and 0x10 != 0) {
            put32(r, 24, u32(p, kopf + 8)); r[33] = 0x04
        } else {
            val mehr = daten + (if (flags and 0x02 != 0) 1 else 0) + (if (flags and 0x01 != 0) 1 else 0)
            put32(r, 28, u32(p, kopf + 4) + mehr); r[33] = 0x14
        }
        put16(r, 36, pruefsumme(r, TCP))
        return r
    }

    private fun ipKopf(p: ByteArray, proto: Int, von: ByteArray, nach: ByteArray) {
        p[0] = 0x45; put16(p, 2, p.size); put16(p, 6, 0x4000); p[8] = 64; p[9] = proto.toByte()
        von.copyInto(p, 12); nach.copyInto(p, 16)
        put16(p, 10, falte(summe(p, 0, 20)))
    }

    private fun summe(b: ByteArray, von: Int, bis: Int): Long {
        var s = 0L; var i = von
        while (i + 1 < bis) { s += u16(b, i); i += 2 }
        if (i < bis) s += (b[i].toInt() and 0xff) shl 8
        return s
    }

    private fun falte(x: Long): Int {
        var s = x
        while (s ushr 16 != 0L) s = (s and 0xffff) + (s ushr 16)
        return s.inv().toInt() and 0xffff
    }

    private fun pruefsumme(p: ByteArray, proto: Int) =
        falte(summe(p, 12, 20) + proto + (p.size - 20) + summe(p, 20, p.size))
}

class Frage(val id: Int, val name: String, val typ: Int, val ende: Int)

object Dns {
    const val A = 1
    const val CNAME = 5
    const val AAAA = 28
    const val NXDOMAIN = 3
    const val SERVFAIL = 2

    fun leseFrage(m: ByteArray): Frage? {
        if (m.size < 17 || m[2].toInt() and 0xf8 != 0 || Ip.u16(m, 4) != 1) return null
        val name = StringBuilder()
        val ende = leseName(m, 12, name) ?: return null
        if (ende + 4 > m.size) return null
        return Frage(Ip.u16(m, 0), name.toString(), Ip.u16(m, ende), ende + 4)
    }

    /** Liest einen Namen klein geschrieben. Gibt die Stelle dahinter zurück oder null, wenn er kaputt ist. */
    private fun leseName(m: ByteArray, start: Int, aus: StringBuilder?): Int? {
        var i = start; var danach = -1; var spruenge = 0
        while (true) {
            if (i >= m.size) return null
            val n = m[i].toInt() and 0xff
            when {
                n == 0 -> return if (danach >= 0) danach else i + 1
                n and 0xc0 == 0xc0 -> {
                    if (i + 1 >= m.size || ++spruenge > 20) return null
                    if (danach < 0) danach = i + 2
                    i = Ip.u16(m, i) and 0x3fff
                }
                n and 0xc0 != 0 -> return null
                else -> {
                    if (i + 1 + n > m.size) return null
                    if (aus != null) {
                        if (aus.isNotEmpty()) aus.append('.')
                        for (k in i + 1..i + n) {
                            val c = m[k].toInt() and 0xff
                            aus.append(if (c in 65..90) (c + 32).toChar() else c.toChar())
                        }
                        if (aus.length > 255) return null
                    }
                    i += n + 1
                }
            }
        }
    }

    /** Ruft [f] für jeden Eintrag der Antwort auf: Typ, Stelle der TTL, Stelle der Daten. */
    private inline fun jederEintrag(m: ByteArray, abschnitte: Int, f: (typ: Int, ttl: Int, daten: Int) -> Unit) {
        if (m.size < 12) return
        var i = 12
        repeat(Ip.u16(m, 4)) { i = (leseName(m, i, null) ?: return) + 4 }
        var anzahl = 0
        for (a in 0 until abschnitte) anzahl += Ip.u16(m, 6 + 2 * a)
        repeat(anzahl) {
            i = leseName(m, i, null) ?: return
            if (i + 10 > m.size) return
            val laenge = Ip.u16(m, i + 8)
            if (i + 10 + laenge > m.size) return
            f(Ip.u16(m, i), i + 4, i + 10)
            i += 10 + laenge
        }
    }

    /** Alle CNAME-Ziele einer Antwort: So fallen Tracker auf, die sich hinter einer eigenen Adresse tarnen. */
    fun cnameZiele(m: ByteArray): List<String> {
        var liste: MutableList<String>? = null
        jederEintrag(m, 1) { typ, _, daten ->
            if (typ == CNAME) {
                val sb = StringBuilder()
                if (leseName(m, daten, sb) != null) (liste ?: mutableListOf<String>().also { liste = it }).add(sb.toString())
            }
        }
        return liste ?: emptyList()
    }

    /** Begrenzt die Gültigkeit, damit Android die Antwort nicht (länger) zwischenspeichert. */
    fun begrenzeTtl(m: ByteArray, sekunden: Int): ByteArray {
        jederEintrag(m, 3) { typ, ttl, _ ->
            if (typ != 41) {
                val alt = (Ip.u16(m, ttl).toLong() shl 16) or Ip.u16(m, ttl + 2).toLong()
                if (alt > sekunden) { Ip.put16(m, ttl, sekunden ushr 16); Ip.put16(m, ttl + 2, sekunden and 0xffff) }
            }
        }
        return m
    }

    fun antwortCode(m: ByteArray) = if (m.size < 12) SERVFAIL else m[3].toInt() and 0xf
    fun istAntwort(m: ByteArray, id: Int) = m.size >= 12 && m[2].toInt() and 0x80 != 0 && Ip.u16(m, 0) == id
    fun mitId(m: ByteArray, id: Int): ByteArray = m.copyOf().also { Ip.put16(it, 0, id) }

    /** 0.0.0.0 bzw. :: oder, bei anderen Typen, eine leere Antwort. */
    fun blockiert(anfrage: ByteArray, f: Frage, ttl: Int): ByteArray {
        val daten = when (f.typ) { A -> ByteArray(4); AAAA -> ByteArray(16); else -> null }
        val o = kopf(anfrage, f, 0, if (daten != null) 1 else 0, if (daten == null) 1 else 0)
        if (daten != null) {
            o.write(byteArrayOf(0xc0.toByte(), 12, 0, f.typ.toByte(), 0, 1)); o.write32(ttl)
            o.write16(daten.size); o.write(daten)
        } else soa(o, ttl)
        return o.toByteArray()
    }

    fun fehler(anfrage: ByteArray, f: Frage, code: Int): ByteArray {
        val o = kopf(anfrage, f, code, 0, if (code == NXDOMAIN) 1 else 0)
        if (code == NXDOMAIN) soa(o, 60)
        return o.toByteArray()
    }

    private fun kopf(anfrage: ByteArray, f: Frage, code: Int, antworten: Int, autoritaet: Int) = ByteArrayOutputStream(64).apply {
        write16(f.id)
        write(0x80 or (anfrage[2].toInt() and 1)); write(0x80 or code)
        write16(1); write16(antworten); write16(autoritaet); write16(0)
        write(anfrage, 12, f.ende - 12)
    }

    private fun soa(o: ByteArrayOutputStream, ttl: Int) {
        o.write(byteArrayOf(0xc0.toByte(), 12, 0, 6, 0, 1)); o.write32(ttl)
        o.write16(22); o.write16(0) // MNAME und RNAME: Wurzel
        o.write32(1); o.write32(3600); o.write32(600); o.write32(86400); o.write32(ttl)
    }

    private fun ByteArrayOutputStream.write16(v: Int) { write(v ushr 8); write(v) }
    private fun ByteArrayOutputStream.write32(v: Int) { write16(v ushr 16); write16(v and 0xffff) }

    fun baueFrage(name: String, typ: Int, id: Int = 0): ByteArray = ByteArrayOutputStream().apply {
        write16(id); write16(0x0100); write16(1); write16(0); write16(0); write16(0)
        name.split('.').forEach { write(it.length); write(it.toByteArray()) }
        write(0); write16(typ); write16(1)
    }.toByteArray()
}
