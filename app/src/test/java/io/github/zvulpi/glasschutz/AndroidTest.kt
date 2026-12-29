package io.github.zvulpi.glasschutz

import android.app.Application
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import io.github.zvulpi.glasschutz.daten.*
import io.github.zvulpi.glasschutz.dienst.StatusProvider
import io.github.zvulpi.glasschutz.kern.Liste
import io.github.zvulpi.glasschutz.kern.Stufe
import io.github.zvulpi.glasschutz.rechte.NutzungsLeser
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBinder
import java.time.Duration
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ProtokollTest {
    private val c = ApplicationProvider.getApplicationContext<Context>()
    private val e = Einstellungen(c)
    private var tag = 100L
    private fun neu() = Protokoll(c, e, "t.db") { tag }

    @Test fun zaehltUndFasstZusammen() {
        val p = neu()
        repeat(3) { p.blockiert("a", "x.com", "L") }; p.blockiert("b", "y.com", "L"); p.blockiert(null, "z.com", "L")
        assertEquals(5, p.heute()); assertEquals("a" to 3, p.topApps(5).first().let { it.paket to it.anzahl })
        p.blockiert("a", "x.com", "L"); assertEquals(4, p.letzte("a").single().anzahl); assertEquals(3, p.letzte(null).size)
        p.close(); assertEquals("nach Prozessende noch da", 6, neu().heute())
    }
    @Test fun loeschtNachSiebenTagen() {
        val p = neu(); p.blockiert("a", "x.com", "L"); p.schreibe()
        tag = 106; assertEquals(0, p.heute()); p.blockiert("a", "neu.com", "L"); assertEquals(2, p.letzte(null).size)
        tag = 107; p.blockiert("a", "neu.com", "L"); assertEquals(listOf("neu.com"), p.letzte(null).map { it.adresse })
        e.tage = 1; p.raeumeAuf(true); assertEquals(1, p.letzte(null).single().anzahl)
    }
    @Test fun ausgeschaltetNurZahl() {
        e.protokollAn = false; val p = neu(); p.blockiert("a", "x.com", "L")
        assertEquals(1, p.heute()); assertTrue(p.letzte(null).isEmpty()); p.loescheAlles(); assertEquals(0, p.heute())
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ListenTest {
    private val c = ApplicationProvider.getApplicationContext<Context>()
    private fun klient(code: Int, text: (String) -> String) = OkHttpClient.Builder().addInterceptor {
        Response.Builder().request(it.request()).protocol(Protocol.HTTP_1_1).code(code).message("").header("etag", "\"1\"").body(text(it.request().url.toString()).toResponseBody()).build()
    }.build()

    @Test fun kaputteAktualisierungAendertNichts() {
        val e = Einstellungen(c); val l = Listen(c, e); l.lade(); val n = l.filter.groesse
        assertTrue(n > 100_000); assertNotNull(l.filter.pruefe("log.tiktokv.com"))
        assertEquals(Listen.Ergebnis.FEHLER, l.aktualisiere(klient(200) { "<html>Anmelden</html>" }))
        assertEquals(Listen.Ergebnis.FEHLER, l.aktualisiere(klient(200) { "nur.eine.de" }))
        assertEquals(Listen.Ergebnis.FEHLER, l.aktualisiere(klient(500) { "" }))
        assertEquals(n, l.filter.groesse); assertEquals(0L, e.letzteListe)
    }
    @Test fun neueListeUndUnveraendert() {
        val e = Einstellungen(c); val l = Listen(c, e); l.lade()
        val gross = (1..200_000).joinToString("\n") { "neu$it.example" }
        assertEquals(Listen.Ergebnis.NEU, l.aktualisiere(klient(200) { gross }))
        assertNotNull(l.filter.pruefe("a.neu77.example")); assertNull(l.filter.pruefe("google-analytics.com"))
        assertEquals(Listen.Ergebnis.UNVERAENDERT, l.aktualisiere(klient(304) { "" }))
        assertNotNull("übersteht Neustart", Listen(c, e).also { it.lade() }.filter.pruefe("neu77.example"))
    }
    @Test fun schadseitenSchaltbar() {
        val e = Einstellungen(c); val l = Listen(c, e); l.lade(); val mit = l.filter.groesse
        val boese = java.util.zip.GZIPInputStream(c.assets.open("listen/tif.medium.bin")).bufferedReader().useLines { z -> z.first { !it.startsWith("#") && l.filter.pruefe(it)?.liste == Liste.GEFAHR } }
        e.schadseiten = false; l.lade(); assertNull(l.filter.pruefe(boese)); assertNotNull(l.filter.pruefe("log.tiktokv.com")); assertTrue(mit - l.filter.groesse > 200_000)
        e.schadseiten = true; l.lade()
        for (n in listOf("accounts.google.com", "paypal.com", "www.sparkasse.de", "mtalk.google.com", "web.whatsapp.com", "www.tiktok.com", "login.microsoftonline.com", "github.com", "dns.quad9.net")) assertNull(n, l.filter.pruefe(n))
    }
    @Test fun strengLaedtOffline() { val e = Einstellungen(c); e.stufe = Stufe.STRENG; val l = Listen(c, e); l.lade(); assertTrue(l.filter.groesse > 200_000) }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ProviderTest {
    private val app = ApplicationProvider.getApplicationContext<GlasSchutzApp>()
    private fun ruf(m: String = "status") = app.contentResolver.call(StatusProvider.ADRESSE, m, null, null)!!

    @Test fun fremdeBekommenNichts() {
        ShadowBinder.setCallingUid(12345)
        val b = ruf(); assertFalse(b.getBoolean("ok")); assertEquals("falsches_paket", b.getString("grund")); assertFalse(b.containsKey("an")); assertFalse(b.containsKey("topApps"))
        ShadowBinder.reset()
    }
    @Test fun hoechstensEinmalProMinute() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(3))
        var n = 0
        app.contentResolver.registerContentObserver(StatusProvider.ADRESSE, true, object : ContentObserver(Handler(Looper.getMainLooper())) { override fun onChange(s: Boolean) { n++ } })
        repeat(600) { StatusProvider.melde(app); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500)) } // 5 Minuten lang zweimal pro Sekunde
        assertTrue("$n", n in 5..6)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(2)); assertTrue("letzte Änderung kommt an: $n", n in 6..7)
    }
}

class NutzungsLeserTest {
    @Test fun liest() {
        val t = """
            Uid 10123:
              Package com.a:
                RECORD_AUDIO (allow):
                  null=[
                    Access: [top-s] 2026-12-26 10:00:00.000 (-2h) duration=+5s0ms
                    Access: [fgsvc-s] 2026-12-26 09:00:00.500 (-3h)
                    Reject: [bg-s] 2026-12-26 11:00:00.000 (-1h)
                  ]
              Package com.b:
                RECORD_AUDIO (allow):
                    Access: [fg-s] 2026-12-26 10:00:00.000 (-2h)"""
        val z = NutzungsLeser.lies(NutzungsLeser.kuerze(t), ZoneOffset.UTC)
        val zehn = java.time.Instant.parse("2026-12-26T10:00:00Z").toEpochMilli()
        assertEquals(zehn, z["com.a"]!!.letzter); assertEquals(zehn - 3_599_500, z["com.a"]!!.hintergrund); assertEquals("fg ist nicht eindeutig", 0L, z["com.b"]!!.hintergrund)
    }
}
