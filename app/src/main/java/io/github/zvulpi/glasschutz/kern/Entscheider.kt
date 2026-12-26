package io.github.zvulpi.glasschutz.kern

/** Verbindet Filter und Weiterleitung: eine Anfrage hinein, genau eine Antwort heraus. */
class Entscheider(
    private val filter: () -> Filter,
    private val weiter: (ByteArray, Frage, Boolean, (ByteArray?) -> Unit) -> Unit,
    private val suchDomains: () -> Collection<String>,
    private val beiBlock: (App?, name: String, Filter.Treffer) -> Unit,
) {
    /** Paketnamen hinter einer Anfrage. [paket] ist das erste davon. */
    class App(val uid: Int, val pakete: List<String>) { val paket get() = pakete.firstOrNull() }

    fun bearbeite(anfrage: ByteArray, wer: () -> App?, antworte: (ByteArray) -> Unit) {
        val f = Dns.leseFrage(anfrage) ?: return
        if (f.name == PROBE) return antworte(Dns.blockiert(anfrage, f, 0))
        // Vereinbartes Zeichen: Firefox schaltet sein automatisches eigenes DNS dann ab.
        if (f.name == "use-application-dns.net") return antworte(Dns.fehler(anfrage, f, Dns.NXDOMAIN))

        val fi = filter()
        var wen: App? = null; var gefragt = false
        fun app(): App? { if (!gefragt) { gefragt = true; wen = wer() }; return wen }

        val ausnahme = fi.ausnahmen.fuer(f.name)
        val ueberall = ausnahme != null && "*" in ausnahme
        // Regeln für einzelne Apps vertragen sich nicht mit Androids gemeinsamem Zwischenspeicher, darum dort Gültigkeit 0.
        val nurEinzelne = ausnahme != null && !ueberall
        val erlaubt = ueberall || (nurEinzelne && app()?.pakete.orEmpty().any { it in ausnahme!! })

        fun blocke(t: Filter.Treffer) {
            beiBlock(app(), f.name, t)
            antworte(Dns.blockiert(anfrage, f, if (nurEinzelne) 0 else BLOCK_TTL))
        }
        if (!erlaubt) fi.pruefe(f.name)?.let { return blocke(it) }

        weiter(anfrage, f, Lokal.istLokal(f.name, suchDomains())) { r ->
            if (r == null) return@weiter antworte(Dns.fehler(anfrage, f, Dns.SERVFAIL))
            if (!erlaubt && !fi.istFrei(f.name)) for (z in Dns.cnameZiele(r)) {
                val t = fi.pruefe(z) ?: continue
                val a = fi.ausnahmen.fuer(z)
                if (a != null && ("*" in a || app()?.pakete.orEmpty().any { it in a })) continue
                return@weiter blocke(t)
            }
            antworte(if (nurEinzelne) Dns.begrenzeTtl(r, 0) else r)
        }
    }

    companion object {
        /** Damit prüft die App selbst, ob Anfragen wirklich hier ankommen. */
        const val PROBE = "probe.glasschutz.internal"
        const val BLOCK_TTL = 20
    }
}
