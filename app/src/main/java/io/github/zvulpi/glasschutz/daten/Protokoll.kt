package io.github.zvulpi.glasschutz.daten

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Handler
import android.os.HandlerThread
import java.time.LocalDate

const val UNBEKANNT = "?"

class AppZahl(val paket: String, val anzahl: Int)
class Eintrag(val paket: String, val adresse: String, val quelle: String, val anzahl: Int, val letzte: Long)

/**
 * Zusammengefasstes Protokoll: pro Tag, App und Adresse eine Zeile. Liegt nur auf dem Handy.
 * Neues sammelt sich im Speicher und wird gebündelt geschrieben, das schont den Akku.
 */
class Protokoll(c: Context, private val e: Einstellungen, name: String? = "protokoll.db", private val tag: () -> Long = { LocalDate.now().toEpochDay() }) :
    SQLiteOpenHelper(c, name, null, 1) {

    private data class Schluessel(val tag: Long, val paket: String, val adresse: String)
    private class Wert(var n: Int, var letzte: Long, var quelle: String)

    private val neu = HashMap<Schluessel, Wert>()
    private var zahlTag = -1L
    private var zahl = 0
    private var zahlGeschrieben = 0
    private var geplant = false
    private var aufgeraeumtAm = -1L
    private val handler by lazy { Handler(HandlerThread("protokoll").apply { start() }.looper) }
    var beiAenderung: () -> Unit = {}

    override fun onConfigure(db: SQLiteDatabase) { db.enableWriteAheadLogging() }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE block(tag INTEGER, paket TEXT, adresse TEXT, quelle TEXT, n INTEGER, letzte INTEGER, PRIMARY KEY(tag, paket, adresse)) WITHOUT ROWID")
        db.execSQL("CREATE TABLE zahl(tag INTEGER PRIMARY KEY, n INTEGER)")
    }
    override fun onUpgrade(db: SQLiteDatabase, alt: Int, neu: Int) = Unit

    /** Schnell und ohne Datenbankzugriff, läuft im Filter-Thread. */
    fun blockiert(paket: String?, adresse: String, quelle: String) {
        synchronized(neu) {
            val t = tag()
            if (t != zahlTag) tageswechsel(t)
            zahl++
            if (e.protokollAn) {
                val w = neu.getOrPut(Schluessel(t, paket ?: UNBEKANNT, adresse)) { Wert(0, 0, quelle) }
                w.n++; w.letzte = System.currentTimeMillis(); w.quelle = quelle
            }
            if (!geplant) { geplant = true; handler.postDelayed({ schreibe() }, 20_000) }
        }
        beiAenderung()
    }

    private fun tageswechsel(t: Long) {
        if (zahlTag >= 0 && zahl > zahlGeschrieben) speichereZahl(writableDatabase, zahlTag, zahl)
        zahlTag = t
        zahl = readableDatabase.rawQuery("SELECT n FROM zahl WHERE tag=$t", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        zahlGeschrieben = zahl
    }

    private fun speichereZahl(db: SQLiteDatabase, t: Long, n: Int) =
        db.execSQL("INSERT OR REPLACE INTO zahl VALUES(?,?)", arrayOf<Any>(t, n))

    fun schreibe() {
        val db = writableDatabase
        synchronized(neu) {
            geplant = false
            db.beginTransactionNonExclusive()
            try {
                val s = db.compileStatement(
                    "INSERT INTO block VALUES(?,?,?,?,?,?) ON CONFLICT(tag,paket,adresse) DO UPDATE SET n=n+excluded.n, letzte=excluded.letzte, quelle=excluded.quelle")
                for ((k, w) in neu) {
                    s.bindLong(1, k.tag); s.bindString(2, k.paket); s.bindString(3, k.adresse); s.bindString(4, w.quelle)
                    s.bindLong(5, w.n.toLong()); s.bindLong(6, w.letzte); s.execute()
                }
                neu.clear()
                if (zahl != zahlGeschrieben) { speichereZahl(db, zahlTag, zahl); zahlGeschrieben = zahl }
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
        }
        raeumeAuf()
    }

    /** Löscht alles, was älter ist als eingestellt. 7 Tage heißt: heute und die 6 Tage davor. */
    fun raeumeAuf(sofort: Boolean = false) {
        val t = tag()
        if (!sofort && t == aufgeraeumtAm) return
        aufgeraeumtAm = t
        val grenze = t - e.tage + 1
        writableDatabase.execSQL("DELETE FROM block WHERE tag<$grenze")
        writableDatabase.execSQL("DELETE FROM zahl WHERE tag<$grenze")
    }

    fun loescheAlles() {
        synchronized(neu) {
            neu.clear(); zahl = 0; zahlGeschrieben = 0
            writableDatabase.execSQL("DELETE FROM block"); writableDatabase.execSQL("DELETE FROM zahl")
        }
        writableDatabase.execSQL("VACUUM")
        beiAenderung()
    }

    fun loescheEintraege() {
        synchronized(neu) { neu.clear(); writableDatabase.execSQL("DELETE FROM block") }
        beiAenderung()
    }

    fun heute(): Int = synchronized(neu) {
        val t = tag()
        if (t != zahlTag) tageswechsel(t)
        zahl
    }

    fun topApps(grenze: Int): List<AppZahl> { schreibe()
        return readableDatabase.rawQuery("SELECT paket, SUM(n) s FROM block WHERE tag=${tag()} GROUP BY paket ORDER BY s DESC, paket LIMIT $grenze", null)
            .use { c -> List(c.count) { c.moveToNext(); AppZahl(c.getString(0), c.getInt(1)) } }
    }

    fun letzte(paket: String?, grenze: Int = 100): List<Eintrag> { schreibe()
        val wo = if (paket != null) "WHERE paket=?" else ""
        return readableDatabase.rawQuery(
            "SELECT paket, adresse, quelle, SUM(n), MAX(letzte) m FROM block $wo GROUP BY paket, adresse ORDER BY m DESC LIMIT $grenze",
            if (paket != null) arrayOf(paket) else null,
        ).use { c -> List(c.count) { c.moveToNext(); Eintrag(c.getString(0), c.getString(1), c.getString(2), c.getInt(3), c.getLong(4)) } }
    }
}
