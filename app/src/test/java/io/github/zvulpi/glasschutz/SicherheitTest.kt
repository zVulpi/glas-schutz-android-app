package io.github.zvulpi.glasschutz

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.zvulpi.glasschutz.daten.Einstellungen
import io.github.zvulpi.glasschutz.daten.Sicherheit
import io.github.zvulpi.glasschutz.kern.*
import io.github.zvulpi.glasschutz.kern.Dringlichkeit.*
import io.github.zvulpi.glasschutz.rechte.Ampel
import io.github.zvulpi.glasschutz.rechte.HandyCheck
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SicherheitTest {
    private val c = ApplicationProvider.getApplicationContext<Context>()
    private val s = Sicherheit(c, Einstellungen(c))
    private val k by lazy { s.kennungen() }
    private fun urteil(m: Merkmale) = AppPruefung.beurteile(m, k)?.stufe
    private val m = Merkmale("de.beispiel", "Beispiel")

    @Test fun liestDieEchteListe() {
        assertTrue("${k.pakete.size}", k.pakete.size > 140); assertTrue("${k.zertifikate.size}", k.zertifikate.size > 110)
        assertEquals("TheTruthSpy", k.pakete["com.thetruth"]!!.name); assertTrue(k.zertifikate["31A6ECECD97CF39BC4126B8745CD94A7C30BF81C"]!!.heimlich)
        assertFalse(k.pakete["com.wisemo.host.v10"]!!.heimlich)
        // Öffentlich bekannter Testschlüssel von Android, würde massenhaft falsch treffen
        assertNull(k.zertifikate["61ED377E85D386A8DFEE6B864BD85B0BFAA5AF81"])
        for (p in listOf("com.whatsapp", "com.android.vending", "com.google.android.gms", "com.miui.securitycenter")) assertNull(p, k.pakete[p])
    }
    @Test fun bekannteUeberwachung() {
        val z = setOf("31A6ECECD97CF39BC4126B8745CD94A7C30BF81C")
        assertEquals(DRINGEND, urteil(m.copy(zertifikate = z))); assertEquals("auch als System-App", DRINGEND, urteil(m.copy(zertifikate = z, system = true)))
        assertEquals(DRINGEND, urteil(m.copy(paket = "com.thetruth"))); assertEquals(ANSEHEN, urteil(m.copy(paket = "com.thetruth", ausStore = true)))
        assertEquals(ANSEHEN, urteil(m.copy(paket = "com.wondershare.famisafe")))
    }
    @Test fun nurKombinationenSindDringend() {
        assertNull(urteil(m)); assertNull(urteil(m.copy(versteckt = true))); assertNull(urteil(m.copy(ueberlagern = true))); assertNull(urteil(m.copy(testschluessel = true)))
        assertEquals(ANSEHEN, urteil(m.copy(bedienungshilfe = true))); assertEquals(ANSEHEN, urteil(m.copy(sms = true)))
        assertEquals(DRINGEND, urteil(m.copy(bedienungshilfe = true, sms = true))); assertEquals(DRINGEND, urteil(m.copy(geraeteverwaltung = true, versteckt = true)))
        assertEquals(ANSEHEN, urteil(m.copy(versteckt = true, ueberlagern = true))); assertEquals(ANSEHEN, urteil(m.copy(zielSdk = 22)))
        val alles = m.copy(bedienungshilfe = true, sms = true, mitteilungen = true, geraeteverwaltung = true, ueberlagern = true)
        assertNull(urteil(alles.copy(ausStore = true))); assertNull(urteil(alles.copy(system = true)))
    }
    @Test fun nachahmer() {
        assertEquals(ANSEHEN, urteil(m.copy(name = "WhatsApp"))); assertEquals(DRINGEND, urteil(m.copy(name = "Whats\u200bApp ", sms = true)))
        assertNull(urteil(m.copy(paket = "com.whatsapp", name = "WhatsApp"))); assertNull(urteil(m.copy(paket = "app.revanced.android.youtube", name = "YouTube")))
        assertTrue(AppPruefung.ahmtNach("PayPal", "com.paypalx.app")); assertFalse(AppPruefung.ahmtNach("Mein Kalender", "x.y")); assertTrue(AppPruefung.ahmtNach("Flash Player", "x.y"))
    }
    @Test fun familieNurMitPaketUndZertifikat() {
        assertTrue(Sicherheit.inFamilie("io.github.zvulpi.glas", BuildConfig.LAUNCHER_ZERTIFIKAT)); assertFalse(Sicherheit.inFamilie("io.github.zvulpi.glas", "00".repeat(32)))
        assertFalse(Sicherheit.inFamilie("io.github.zvulpi.anders", BuildConfig.LAUNCHER_ZERTIFIKAT))
    }
    private fun klient(code: Int, t: String) = OkHttpClient.Builder().addInterceptor { Response.Builder().request(it.request()).protocol(Protocol.HTTP_1_1).code(code).message("").body(t.toResponseBody()).build() }.build()
    @Test fun kaputteListeAendertNichts() {
        val n = k.pakete.size
        for (t in listOf("", "<html>Anmelden</html>", "- name: X\n  packages:\n  - a.b\n", "x".repeat(3_000_000))) { s.aktualisiere(klient(200, t)); assertEquals(n, s.kennungen().pakete.size) }
        s.aktualisiere(klient(500, "")); assertEquals(n, s.kennungen().pakete.size)
        val neu = (1..200).joinToString("\n") { "- name: N$it\n  type: stalkerware\n  packages:\n  - neu.p$it\n  certificates:\n  - ${"%040X".format(it)}" }
        s.aktualisiere(klient(200, neu)); assertEquals("N7", s.kennungen().pakete["neu.p7"]!!.name)
    }
    @Test fun updateAlter() {
        val h = LocalDate.of(2026, 12, 29)
        assertEquals(Ampel.GUT, HandyCheck.updates("2026-11-01", h)!!.ampel); assertEquals(Ampel.HINWEIS, HandyCheck.updates("2026-08-01", h)!!.ampel)
        assertEquals(Ampel.ANSEHEN, HandyCheck.updates("2026-01-01", h)!!.ampel); assertNull(HandyCheck.updates("", h))
    }
}
