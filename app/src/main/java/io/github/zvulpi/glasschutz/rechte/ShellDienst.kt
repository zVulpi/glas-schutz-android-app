package io.github.zvulpi.glasschutz.rechte

import kotlin.system.exitProcess

/** Läuft über Shizuku mit den Rechten der ADB-Shell, in einem eigenen Prozess. */
class ShellDienst : IShell.Stub() {
    override fun destroy() { exitProcess(0) }

    override fun nutzung(op: String): String {
        require(op in OPS)
        // Eine Transaktion fasst höchstens 1 MB, die Ausgabe wird darum hier schon auf das Nötige gekürzt.
        return NutzungsLeser.kuerze(starte("dumpsys", "appops", "--op", op).second)
    }

    /** Leer bei Erfolg, sonst die Fehlermeldung. */
    override fun entziehe(paket: String, recht: String, nutzer: Int): String {
        require(paket.matches(Regex("[A-Za-z0-9_.]+")) && recht in RECHTE)
        val (code, text) = starte("pm", "revoke", "--user", nutzer.toString(), paket, recht)
        return if (code == 0 && "Exception" !in text) "" else text.ifBlank { "Code $code" }.take(400)
    }

    private fun starte(vararg b: String): Pair<Int, String> {
        val p = ProcessBuilder(*b).redirectErrorStream(true).start()
        p.outputStream.close()
        val text = p.inputStream.bufferedReader().readText()
        return p.waitFor() to text
    }

    companion object {
        val OPS = Recht.entries.flatMap { it.ops }.toSet()
        val RECHTE = Recht.entries.flatMap { it.rechte }.toSet()
    }
}
