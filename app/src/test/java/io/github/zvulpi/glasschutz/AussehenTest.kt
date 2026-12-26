package io.github.zvulpi.glasschutz

import android.app.Application
import android.content.Context
import android.os.Bundle
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.test.core.app.ApplicationProvider
import io.github.zvulpi.glasschutz.daten.*
import io.github.zvulpi.glasschutz.ui.Farben
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class AussehenTest {
    private val c = ApplicationProvider.getApplicationContext<Context>()
    private fun b(f: Bundle.() -> Unit) = Bundle().apply(f)

    @Test fun deutetNurVollstaendiges() {
        assertNull(Aussehen.deute(null)); assertNull(Aussehen.deute(Bundle()))
        assertNull(Aussehen.deute(b { putBoolean("ok", false); putString("grund", "x") }))
        assertNull(Aussehen.deute(b { putBoolean("ok", true); putBoolean("matt", true) }))
        assertEquals(Vorgabe(true, false, 0xFF123456.toInt()), Aussehen.deute(b { putBoolean("ok", true); putBoolean("matt", true); putBoolean("hell", false); putInt("mattfarbe", 0x123456) }))
    }
    @Test fun ohneLauncherBleibtGlas() {
        val e = Einstellungen(c); e.vorgabe = Vorgabe(true, true, 5); assertEquals(Vorgabe(true, true, 5), e.vorgabe)
        val a = Aussehen(c, e); a.aktualisiere(); assertNull(a.vorgabe.value); assertNull(Einstellungen(c).vorgabe)
        assertEquals(Flaeche.LAUNCHER, e.flaeche); assertNull(Farben.fuer(e.flaeche, null, true).matt)
    }
    @Test fun eigeneWahlHatVorrang() {
        val v = Vorgabe(true, false, 0xFF1D2328.toInt())
        assertEquals(Color(0xFF1D2328), Farben.fuer(Flaeche.LAUNCHER, v, false).matt)
        assertNull(Farben.fuer(Flaeche.GLAS, v, false).matt); assertFalse(Farben.fuer(Flaeche.GLAS, v, false).dunkel)
        assertFalse(Farben.fuer(Flaeche.MATT, v, false).dunkel)
        Farben.fuer(Flaeche.LAUNCHER, v.copy(matt = false), false).let { assertNull(it.matt); assertTrue(it.dunkel) }
    }
    /** Jede Farbe, die der Launcher schicken kann, muss lesbar bleiben. */
    @Test fun immerLesbar() {
        for (r in 0..255 step 15) for (g in 0..255 step 15) for (b in 0..255 step 15) {
            val m = Color(r, g, b); val f = Farben(false, m)
            fun pruefe(was: String, vorn: Color, hinten: Color) = assertTrue("$was $r,$g,$b ${Farben.kontrast(vorn, hinten)}", Farben.kontrast(vorn, hinten) >= 4.45f)
            pruefe("text", f.text, m); pruefe("textGrund", f.text, f.grund); pruefe("leise", f.leise, m); pruefe("leiseGrund", f.leise, f.grund)
            pruefe("akzent", f.aufAkzent, f.akzent); pruefe("knopf", f.text, f.knopf.compositeOver(m)); pruefe("knopfGrund", f.text, f.knopf.compositeOver(f.grund))
            pruefe("reiter", f.text, f.reiter.compositeOver(m)); pruefe("gewaehlt", f.text, f.gewaehlt.compositeOver(f.linie.compositeOver(m)))
            assertTrue("Karte hebt sich ab $r,$g,$b", Farben.kontrast(m, f.grund) >= 1.07f)
        }
    }
}
