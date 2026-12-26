package pruef

import android.content.*
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.util.Log

/** Spielt das Aussehen des Launchers. Setzen: content call --uri content://io.github.zvulpi.glas.aussehen --method setze --arg "matt,hell,farbe" oder "absturz" */
class Aussehen : ContentProvider() {
    private val p by lazy { context!!.getSharedPreferences("aussehen", 0) }
    override fun onCreate() = true
    override fun call(m: String, arg: String?, e: Bundle?): Bundle {
        if (m == "setze") {
            p.edit().putString("wert", arg).commit()
            context!!.contentResolver.notifyChange(Uri.parse("content://${context!!.packageName}.aussehen"), null)
            return Bundle()
        }
        val w = p.getString("wert", "false,true,ffffffff")!!
        Log.i("PRUEF", "aussehen für ${Binder.getCallingUid()}: $w")
        if (w == "absturz") Runtime.getRuntime().halt(1)
        val (matt, hell, farbe) = w.split(',')
        return Bundle().apply { putBoolean("ok", true); putBoolean("matt", matt.toBoolean()); putBoolean("hell", hell.toBoolean()); putInt("mattfarbe", farbe.toLong(16).toInt()); putString("farbton", "Klar"); putInt("staerke", 1) }
    }
    override fun query(u: Uri, a: Array<String>?, b: String?, c: Array<String>?, d: String?) = null
    override fun getType(u: Uri) = null
    override fun insert(u: Uri, v: ContentValues?) = null
    override fun delete(u: Uri, s: String?, a: Array<String>?) = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
}
