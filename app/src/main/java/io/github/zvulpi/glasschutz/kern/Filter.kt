package io.github.zvulpi.glasschutz.kern

import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer

enum class Stufe(val titel: String, val listen: List<Liste>) {
    AUSGEWOGEN("Ausgewogen", listOf(Liste.LIGHT, Liste.TIKTOK)),
    STRENG("Streng", listOf(Liste.PRO, Liste.TIKTOK, Liste.DOH)),
}

enum class Liste(val datei: String, val titel: String, val zweck: String, val mindestens: Int) {
    LIGHT("light", "HaGeZi Multi Light", "Tracker und Werbung, zurückhaltend", 40_000),
    PRO("pro", "HaGeZi Multi Pro", "Tracker und Werbung, gründlich", 90_000),
    TIKTOK("native.tiktok", "HaGeZi TikTok", "Messadressen von TikTok", 150),
    DOH("doh", "HaGeZi DoH", "Eigenes DNS in Browsern und Apps", 500),
    GEFAHR("tif.medium", "HaGeZi Threat Intelligence", "Betrug, Phishing und Schadsoftware", 100_000);

    val adresse get() = "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/wildcard/$datei-onlydomains.txt"
}

/**
 * Menge von Adressen samt Unteradressen, als sortierte 64-Bit-Prüfwerte.
 * Der Prüfwert läuft von hinten nach vorn, so reicht ein Durchgang für alle übergeordneten Adressen.
 */
class AdressMenge(private val werte: LongArray) {
    val groesse get() = werte.size

    fun enthaelt(name: String): Boolean = treffer(name) >= 0

    /** Beginn des Treffers in [name] (kürzeste passende Endung) oder -1. */
    fun treffer(name: String): Int {
        var h = START; var i = name.length - 1
        while (i >= 0) {
            val c = name[i]
            if (c == '.' && werte.binarySearch(mische(h)) >= 0) return i + 1
            h = (h xor c.code.toLong()) * PRIM
            i--
        }
        return if (name.isNotEmpty() && werte.binarySearch(mische(h)) >= 0) 0 else -1
    }

    fun speichere(ziel: File) {
        val b = ByteBuffer.allocate(8 + werte.size * 8).putLong(KENNUNG)
        b.asLongBuffer().put(werte)
        val neu = File(ziel.path + ".neu")
        neu.outputStream().use { it.write(b.array()); it.fd.sync() }
        check(neu.renameTo(ziel))
    }

    companion object {
        private const val START = -0x340d631b7bdddcdbL
        private const val PRIM = 0x100000001b3L
        private const val KENNUNG = 0x474c41535343_0001L
        val LEER = AdressMenge(LongArray(0))

        private fun mische(x: Long): Long {
            var h = x
            h = (h xor (h ushr 33)) * -0xae502812aa7333L
            h = (h xor (h ushr 33)) * -0x3b314601e57a13adL
            return h xor (h ushr 33)
        }

        private fun wert(name: String): Long {
            var h = START
            for (i in name.length - 1 downTo 0) h = (h xor name[i].code.toLong()) * PRIM
            return mische(h)
        }

        fun aus(namen: Sequence<String>): AdressMenge {
            var a = LongArray(1024); var n = 0
            for (z in namen) { if (n == a.size) a = a.copyOf(n * 2); a[n++] = wert(z) }
            a = a.copyOf(n); a.sort()
            return AdressMenge(a)
        }

        /**
         * Liest eine Liste mit einer Adresse pro Zeile, direkt aus den Bytes: bei 240.000 Zeilen spart das viel Rechenzeit.
         * Eine einzige unpassende Zeile macht die Liste ungültig (z. B. eine HTML-Seite).
         */
        fun ausText(ein: InputStream): AdressMenge {
            var a = LongArray(1 shl 16); var n = 0
            val puffer = ByteArray(1 shl 16); val z = ByteArray(256); var l = 0; var kommentar = false
            fun zeile() {
                if (l > 0 && !kommentar) {
                    var h = START; var punkt = false
                    for (i in l - 1 downTo 0) {
                        val c = z[i].toInt()
                        if (c == '.'.code) punkt = true
                        else require(c in 97..122 || c in 48..57 || c == '-'.code || c == '_'.code) { "Keine Adressliste" }
                        h = (h xor c.toLong()) * PRIM
                    }
                    require(punkt) { "Keine Adressliste" }
                    if (n == a.size) a = a.copyOf(n * 2)
                    a[n++] = mische(h)
                }
                l = 0; kommentar = false
            }
            while (true) {
                val m = ein.read(puffer); if (m < 0) break
                for (i in 0 until m) {
                    val c = puffer[i]
                    when {
                        c == '\n'.code.toByte() -> zeile()
                        kommentar || c == '\r'.code.toByte() -> Unit
                        l == 0 && c == '#'.code.toByte() -> { kommentar = true; l = 1 }
                        else -> { require(l < 253) { "Keine Adressliste" }; z[l++] = c }
                    }
                }
            }
            zeile()
            a = a.copyOf(n); a.sort()
            return AdressMenge(a)
        }

        fun lade(datei: File): AdressMenge? = runCatching {
            val b = ByteBuffer.wrap(datei.readBytes())
            require(b.long == KENNUNG)
            AdressMenge(LongArray(b.remaining() / 8).also { b.asLongBuffer().get(it) })
        }.getOrNull()
    }
}

/** Von dir erlaubte Adressen. Paket "*" heißt überall. */
class Ausnahmen(private val regeln: Map<String, Set<String>> = emptyMap()) {
    /** Pakete, für die [name] (oder eine übergeordnete Adresse) erlaubt ist, sonst null. */
    fun fuer(name: String): Set<String>? {
        if (regeln.isEmpty()) return null
        var n = name; var alle: Set<String>? = null
        while (true) {
            regeln[n]?.let { alle = alle?.plus(it) ?: it }
            val p = n.indexOf('.'); if (p < 0) return alle
            n = n.substring(p + 1)
        }
    }
}

/** Unveränderlicher Stand aller Regeln. */
class Filter(
    private val listen: List<Pair<Liste, AdressMenge>>,
    private val frei: AdressMenge,
    val ausnahmen: Ausnahmen,
) {
    class Treffer(val liste: Liste, val eintrag: String)

    val groesse get() = listen.sumOf { it.second.groesse }

    fun pruefe(name: String): Treffer? {
        for ((liste, menge) in listen) {
            val i = menge.treffer(name)
            if (i >= 0) return if (frei.enthaelt(name)) null else Treffer(liste, name.substring(i))
        }
        return null
    }

    fun mit(a: Ausnahmen) = Filter(listen, frei, a)

    fun istFrei(name: String) = frei.enthaelt(name)

    companion object {
        val LEER = Filter(emptyList(), AdressMenge.LEER, Ausnahmen())

        /** Abschnitt [immer] gilt in jeder Stufe, [ausgewogen] nur dort. */
        fun leseFrei(text: String, stufe: Stufe): AdressMenge {
            var nimm = false
            return AdressMenge.aus(text.lines().map { it.substringBefore('#').trim() }.filter {
                if (it.startsWith("[")) { nimm = it == "[immer]" || stufe == Stufe.AUSGEWOGEN; false } else nimm && it.isNotEmpty()
            }.asSequence())
        }
    }
}

/** Namen, die nur das eigene Netz kennt (Router, Drucker, Firmennetz). Sie gehen an dessen DNS-Server. */
object Lokal {
    private val endungen = setOf(
        "local", "lan", "home", "home.arpa", "internal", "intranet", "corp", "localdomain", "fritz.box", "easy.box",
        "o2.box", "speedport.ip", "vodafone.box", "kabel.box", "giga.cube", "congstar.box", "tplinkwifi.net", "routerlogin.net", "miwifi.com",
        "10.in-addr.arpa", "168.192.in-addr.arpa", "254.169.in-addr.arpa", "d.f.ip6.arpa", "8.e.f.ip6.arpa",
    ) + (16..31).map { "$it.172.in-addr.arpa" }

    fun istLokal(name: String, suchDomains: Collection<String>): Boolean {
        if ('.' !in name) return true
        var n = name
        while (true) {
            if (n in endungen || n in suchDomains) return true
            val p = n.indexOf('.'); if (p < 0) return false
            n = n.substring(p + 1)
        }
    }
}
