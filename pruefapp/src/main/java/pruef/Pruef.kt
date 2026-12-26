package pruef

import android.app.*
import android.content.*
import android.media.*
import android.net.*
import android.net.VpnService
import android.os.*
import android.util.Log
import java.net.InetAddress
import kotlin.concurrent.thread

private const val T = "PRUEF"

class Leer : Activity() {
    override fun onCreate(b: Bundle?) { super.onCreate(b); intent.getStringExtra("mikro")?.let { startForegroundService(Intent(this, Mikro::class.java)) } }
}

/** am broadcast -n paket/pruef.Auftrag --es namen "a.de,b.de" | --es status x | --es beobachte x */
class Auftrag : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val p = goAsync(); val ich = c.packageName
        val uri = Uri.parse("content://io.github.zvulpi.glasschutz.status")
        thread {
            i.getStringExtra("namen")?.split(',')?.forEach { n ->
                val t = SystemClock.elapsedRealtime()
                val r = runCatching { InetAddress.getAllByName(n).joinToString { it.hostAddress!! } }.getOrElse { "FEHLER" }
                Log.i(T, "$ich $n -> $r (${SystemClock.elapsedRealtime() - t} ms)")
            }
            if (i.hasExtra("status")) {
                val b = runCatching { c.contentResolver.call(uri, "status", null, null) }.getOrElse { Log.i(T, "$ich status $it"); null }
                b?.classLoader = c.classLoader
                Log.i(T, "$ich status " + b?.keySet()?.sorted()?.joinToString { k -> @Suppress("DEPRECATION") val v = b.get(k); "$k=" + if (v is List<*>) v.joinToString(prefix = "[", postfix = "]") { x -> (x as Bundle).let { "${it.getString("name")}:${it.getInt("anzahl")}" } } else v })
            }
            if (i.hasExtra("beobachte")) c.applicationContext.contentResolver.registerContentObserver(uri, true, object : android.database.ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(s: Boolean) { Log.i(T, "$ich notifyChange") }
            })
            p.finish()
        }
    }
}

class Mikro : Service() {
    override fun onBind(i: Intent?) = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("a", "a", NotificationManager.IMPORTANCE_LOW))
        startForeground(1, Notification.Builder(this, "a").setSmallIcon(android.R.drawable.ic_btn_speak_now).build())
        thread {
            Thread.sleep(25_000) // bis dahin ist die App nicht mehr sichtbar
            val n = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val r = AudioRecord(MediaRecorder.AudioSource.MIC, 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, n * 4)
            runCatching { r.startRecording(); r.read(ByteArray(n), 0, n); Thread.sleep(3000); r.stop() }.also { Log.i(T, "Mikrofon ${it.isSuccess}") }
            r.release(); stopSelf()
        }
        return START_NOT_STICKY
    }
}

class FremdVpn : VpnService() {
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i?.action == "aus") { fd?.close(); fd = null; stopSelf() }
        else { fd = Builder().addAddress("10.99.0.1", 32).addRoute("10.99.0.2", 32).setSession("Fremd").establish(); Log.i(T, "Fremdes VPN: ${fd != null}") }
        return START_NOT_STICKY
    }
    companion object { var fd: ParcelFileDescriptor? = null }
}

class Schalter : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.getStringExtra("vpn") == "an") VpnService.prepare(c)
        c.startService(Intent(c, FremdVpn::class.java).setAction(i.getStringExtra("vpn")))
    }
}
