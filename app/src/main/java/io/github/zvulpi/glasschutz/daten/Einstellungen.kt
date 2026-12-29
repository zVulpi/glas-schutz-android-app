package io.github.zvulpi.glasschutz.daten

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.zvulpi.glasschutz.kern.Anbieter
import io.github.zvulpi.glasschutz.kern.Ausnahmen
import io.github.zvulpi.glasschutz.kern.Liste
import io.github.zvulpi.glasschutz.kern.Stufe

class Einstellungen(c: Context) {
    val p: SharedPreferences = c.getSharedPreferences("einstellungen", Context.MODE_PRIVATE)

    var gewollt by Bool("gewollt")
    var begruesst by Bool("begruesst")
    var fremdesVpnGesehen by Bool("fremdesVpnGesehen")
    var protokollAn by Bool("protokoll", true)
    var micHinweis by Bool("micHinweis", true)
    var pauseBis by Lang("pauseBis")
    var letzteListe by Lang("letzteListe")
    var letzterVersuch by Lang("letzterVersuch")
    var micGesehen by Lang("micGesehen")
    var letztePruefung by Lang("letztePruefung")
    var schadseiten by Bool("schadseiten", true)
    /** Zahl auffälliger Apps bei der letzten Prüfung, -1: noch nie geprüft. */
    var auffaellig: Int
        get() = p.getInt("auffaellig", -1)
        set(v) = p.edit { putInt("auffaellig", v) }
    /** Von dir freigegebene Apps als "paket|zertifikat". */
    var appsInOrdnung: Set<String>
        get() = p.getStringSet("appsInOrdnung", null)?.toSet() ?: emptySet()
        set(v) = p.edit { putStringSet("appsInOrdnung", v) }
    var gemeldet: Set<String>
        get() = p.getStringSet("gemeldet", null)?.toSet() ?: emptySet()
        set(v) = p.edit { putStringSet("gemeldet", v) }
    var tage: Int
        get() = p.getInt("tage", 7)
        set(v) = p.edit { putInt("tage", v) }
    var stufe: Stufe
        get() = Stufe.entries.firstOrNull { it.name == p.getString("stufe", null) } ?: Stufe.AUSGEWOGEN
        set(v) = p.edit { putString("stufe", v.name) }
    /** Alle Filterlisten, die gerade gelten. */
    val listen get() = stufe.listen + if (schadseiten) listOf(Liste.GEFAHR) else emptyList()
    var anbieter: Anbieter
        get() = Anbieter.entries.firstOrNull { it.name == p.getString("anbieter", null) } ?: Anbieter.QUAD9
        set(v) = p.edit { putString("anbieter", v.name) }

    var flaeche: Flaeche
        get() = Flaeche.entries.firstOrNull { it.name == p.getString("flaeche", null) } ?: Flaeche.LAUNCHER
        set(v) = p.edit { putString("flaeche", v.name) }

    /** Zuletzt gelesenes Aussehen des Launchers als "matt|hell|farbe". */
    var vorgabe: Vorgabe?
        get() = p.getString("vorgabe", null)?.split('|')?.takeIf { it.size == 3 }?.let { Vorgabe(it[0] == "true", it[1] == "true", it[2].toIntOrNull()) }
        set(v) = p.edit { putString("vorgabe", v?.let { "${it.matt}|${it.hell}|${it.farbe}" }) }

    /** Apps, die ganz am Filter vorbeilaufen. */
    var ohneFilter: Set<String>
        get() = p.getStringSet("ohneFilter", null)?.toSet() ?: emptySet()
        set(v) = p.edit { putStringSet("ohneFilter", v) }

    /** Regeln als "adresse|paket", "*" steht für überall. */
    var regeln: Set<String>
        get() = p.getStringSet("regeln", null)?.toSet() ?: emptySet()
        set(v) = p.edit { putStringSet("regeln", v) }

    var erledigt: Set<String>
        get() = p.getStringSet("erledigt", null)?.toSet() ?: emptySet()
        set(v) = p.edit { putStringSet("erledigt", v) }

    fun ausnahmen() = Ausnahmen(regeln.map { it.substringBefore('|') to it.substringAfter('|') }
        .groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() })

    private inner class Bool(val k: String, val std: Boolean = false) {
        operator fun getValue(a: Any?, b: Any?) = p.getBoolean(k, std)
        operator fun setValue(a: Any?, b: Any?, v: Boolean) = p.edit { putBoolean(k, v) }
    }
    private inner class Lang(val k: String) {
        operator fun getValue(a: Any?, b: Any?) = p.getLong(k, 0)
        operator fun setValue(a: Any?, b: Any?, v: Long) = p.edit { putLong(k, v) }
    }
}
