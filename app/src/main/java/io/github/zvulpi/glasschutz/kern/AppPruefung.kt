package io.github.zvulpi.glasschutz.kern

import java.io.InputStream

/** Eine bekannte Überwachungs-App. [heimlich]: gebaut, um sich zu verstecken. Sonst z. B. Kindersicherung oder Fernwartung. */
class Kennung(val name: String, val heimlich: Boolean)

/** Paketnamen und Zertifikate (SHA-1) bekannter Überwachungs-Apps aus „stalkerware-indicators“. */
class Kennungen(val pakete: Map<String, Kennung>, val zertifikate: Map<String, Kennung>) {
    /** Steht eine App in beiden Listen, gilt die spätere. */
    operator fun plus(b: Kennungen) = Kennungen(pakete + b.pakete, zertifikate + b.zertifikate)

    companion object {
        val LEER = Kennungen(emptyMap(), emptyMap())
        private val PAKET = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")
        private val SHA1 = Regex("[0-9A-F]{40}")

        /** Liest nur die drei benötigten Felder. Zu wenig Brauchbares heißt: Das ist nicht die Liste. */
        fun lies(ein: InputStream, mindestens: Int): Kennungen {
            val p = HashMap<String, Kennung>(); val z = HashMap<String, Kennung>()
            var name = ""; var heimlich = true; var feld = ""
            val pakete = ArrayList<String>(); val zerti = ArrayList<String>()
            fun fertig() {
                val k = Kennung(name, heimlich)
                pakete.forEach { p[it] = k }; zerti.forEach { z[it] = k }
                pakete.clear(); zerti.clear(); heimlich = true; feld = ""
            }
            ein.bufferedReader().forEachLine { roh ->
                val l = roh.substringBefore(" #").trimEnd()
                fun wert(ab: Int) = l.substring(ab).trim().trim('"', '\'')
                when {
                    l.startsWith("- name:") -> { fertig(); name = wert(7).take(60) }
                    l.startsWith("  type:") -> { heimlich = wert(7) != "watchware"; feld = "" }
                    l.startsWith("  - ") -> when (feld) {
                        "packages" -> wert(4).let { if (PAKET.matches(it)) pakete += it }
                        "certificates" -> wert(4).uppercase().let { if (SHA1.matches(it)) zerti += it }
                    }
                    l.startsWith("  ") && !l.startsWith("   ") && l.endsWith(":") -> feld = l.trim().dropLast(1)
                }
            }
            fertig()
            require(p.size >= mindestens && z.size >= mindestens) { "nur ${p.size} Pakete, ${z.size} Zertifikate" }
            return Kennungen(p, z)
        }
    }
}

/** Was sich ohne Root von außen über eine App sagen lässt. */
data class Merkmale(
    val paket: String, val name: String, val system: Boolean = false, val ausStore: Boolean = false,
    val zertifikate: Set<String> = emptySet(), // SHA-1, Großbuchstaben
    val bedienungshilfe: Boolean = false, val geraeteverwaltung: Boolean = false, val mitteilungen: Boolean = false,
    val sms: Boolean = false, val ueberlagern: Boolean = false, val versteckt: Boolean = false, val testschluessel: Boolean = false, val zielSdk: Int = 36,
)

enum class Dringlichkeit(val titel: String) { DRINGEND("Bald ansehen"), ANSEHEN("Ansehen") }

class Befund(val paket: String, val name: String, val stufe: Dringlichkeit, val grund: String, val system: Boolean, val verwaltet: Boolean, val ueberwachung: Boolean, val schluessel: String)

/**
 * Beurteilt Apps nach außen sichtbaren Merkmalen. Ein einzelnes Recht reicht nie, solange die App aus einem Store kommt.
 * Findet das Offensichtliche, ersetzt aber keinen Virenscanner.
 */
object AppPruefung {
    /** Oft nachgeahmte Apps: Name → Anfang der echten Paketnamen. */
    private val bekannt: Map<String, List<String>> = mapOf(
        "whatsapp" to listOf("com.whatsapp"), "whatsapp business" to listOf("com.whatsapp"), "telegram" to listOf("org.telegram", "org.thunderdog"),
        "signal" to listOf("org.thoughtcrime"), "instagram" to listOf("com.instagram"), "facebook" to listOf("com.facebook"), "messenger" to listOf("com.facebook"),
        "tiktok" to listOf("com.zhiliaoapp", "com.ss.android"), "snapchat" to listOf("com.snapchat"), "youtube" to listOf("com.google", "app.revanced", "app.rvx"),
        "chrome" to listOf("com.android.chrome", "com.chrome"), "google chrome" to listOf("com.android.chrome", "com.chrome"), "google" to listOf("com.google"),
        "google play store" to listOf("com.android.vending"), "play store" to listOf("com.android.vending"), "google play" to listOf("com.android.vending"),
        "google play protect" to listOf("com.google", "com.android.vending"), "play protect" to listOf("com.google", "com.android.vending"),
        "google play-dienste" to listOf("com.google"), "google play services" to listOf("com.google"), "google authenticator" to listOf("com.google"),
        "gmail" to listOf("com.google"), "paypal" to listOf("com.paypal"), "netflix" to listOf("com.netflix"), "spotify" to listOf("com.spotify"),
        "amazon" to listOf("com.amazon"), "amazon shopping" to listOf("com.amazon"), "klarna" to listOf("com.myklarnamobile"), "sparkasse" to listOf("com.starfinanz"),
        "s-pushtan" to listOf("com.starfinanz"), "dhl" to listOf("de.dhl"), "post & dhl" to listOf("de.dhl"), "n26" to listOf("de.number26"),
        "ing" to listOf("de.ingdiba"), "ing banking to go" to listOf("de.ingdiba"), "flash player" to emptyList(), "adobe flash player" to emptyList(),
        "android system webview" to listOf("com.google", "com.android"), "system update" to listOf("com.google", "com.android"), "systemupdate" to listOf("com.google", "com.android"),
    )

    /** Gibt sich mit seinem Namen als bekannte App aus. Unsichtbare Zeichen im Namen zählen nicht. */
    fun ahmtNach(name: String, paket: String): Boolean {
        val n = name.filter { it.isLetterOrDigit() || it in " -&" }.trim().lowercase()
        return bekannt[n]?.none { paket == it || paket.startsWith("$it.") } == true
    }

    private fun reihe(l: List<String>) = if (l.size < 2) l.joinToString() else l.dropLast(1).joinToString() + " und " + l.last()

    fun beurteile(m: Merkmale, k: Kennungen): Befund? {
        val zert = m.zertifikate.sorted()
        fun b(s: Dringlichkeit, grund: String, ueberwachung: Boolean = false) =
            Befund(m.paket, m.name, s, grund, m.system, m.geraeteverwaltung, ueberwachung, m.paket + "|" + zert.joinToString(","))

        val z = zert.firstNotNullOfOrNull { k.zertifikate[it] }; val p = k.pakete[m.paket]
        if (z?.heimlich == true) return b(Dringlichkeit.DRINGEND, "Trägt die Unterschrift von „${z.name}“. Das ist als heimliche Überwachungs-App bekannt.", true)
        if (p?.heimlich == true) return b(if (m.system || m.ausStore) Dringlichkeit.ANSEHEN else Dringlichkeit.DRINGEND,
            "Hat denselben internen Namen wie „${p.name}“, eine bekannte heimliche Überwachungs-App.", true)
        if (p != null) return b(Dringlichkeit.ANSEHEN, "„${p.name}“ dient der Überwachung oder Fernsteuerung, etwa als Kindersicherung. In Ordnung, wenn du davon weißt.", true)
        if (z != null) return b(Dringlichkeit.ANSEHEN, "Kommt vom selben Hersteller wie „${z.name}“, eine App zur Überwachung oder Fernsteuerung. Sie selbst kann harmlos sein.")
        if (m.system || m.ausStore) return null

        val darf = listOfNotNull(
            "alles auf dem Bildschirm lesen und bedienen".takeIf { m.bedienungshilfe }, "das Gerät verwalten".takeIf { m.geraeteverwaltung },
            "deine Mitteilungen lesen".takeIf { m.mitteilungen }, "SMS lesen oder senden".takeIf { m.sms }, "andere Apps überdecken".takeIf { m.ueberlagern })
        val rechte = if (darf.isEmpty()) "" else " Sie darf ${reihe(darf)}."
        val herkunft = "Kommt nicht aus einem bekannten Store."
        val nachahmer = ahmtNach(m.name, m.paket)
        val steuert = m.bedienungshilfe || m.geraeteverwaltung
        return when {
            nachahmer && darf.isNotEmpty() -> b(Dringlichkeit.DRINGEND, "Nennt sich „${m.name.trim()}“, ist aber nicht die echte App. $herkunft$rechte")
            steuert && m.sms -> b(Dringlichkeit.DRINGEND, "$herkunft$rechte Diese Mischung ist typisch für Banking-Trojaner.")
            steuert && m.versteckt -> b(Dringlichkeit.DRINGEND, "$herkunft$rechte Außerdem hat sie kein Symbol, mit dem man sie öffnen könnte.")
            nachahmer -> b(Dringlichkeit.ANSEHEN, "Nennt sich „${m.name.trim()}“, ist aber nicht die echte App. $herkunft")
            steuert || m.mitteilungen || m.sms -> b(Dringlichkeit.ANSEHEN, "$herkunft$rechte In Ordnung, wenn du das so eingerichtet hast.")
            m.versteckt && m.ueberlagern -> b(Dringlichkeit.ANSEHEN, "$herkunft$rechte Außerdem hat sie kein Symbol, mit dem man sie öffnen könnte.")
            m.testschluessel && m.ueberlagern -> b(Dringlichkeit.ANSEHEN, "$herkunft$rechte Unterschrieben ist sie nur mit einem Testschlüssel, den jeder benutzen kann.")
            m.zielSdk < 23 -> b(Dringlichkeit.ANSEHEN, "$herkunft Sie ist für ein sehr altes Android gebaut und bekommt dadurch Rechte, ohne zu fragen.")
            else -> null
        }
    }
}
