package io.github.zvulpi.glasschutz

import android.Manifest
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import androidx.compose.ui.graphics.Color
import io.github.zvulpi.glasschutz.daten.Flaeche
import io.github.zvulpi.glasschutz.ui.AppThema
import io.github.zvulpi.glasschutz.ui.Farben
import io.github.zvulpi.glasschutz.ui.GlasThema
import io.github.zvulpi.glasschutz.ui.Oberflaeche
import io.github.zvulpi.glasschutz.ui.Ort
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "de-w400dp-h869dp-480dpi")
class BilderTest {
    @get:Rule val r = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<GlasSchutzApp>()
    private val ziel = mutableStateOf<String?>(null)

    @Before fun daten() {
        val alle = arrayOf("android.permission.INTERNET", Manifest.permission.RECORD_AUDIO, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        for ((p, n, z) in listOf(Triple("com.zhiliaoapp.musically", "TikTok", 412), Triple("com.instagram.android", "Instagram", 187), Triple("de.wetter", "Wetter", 96), Triple("com.shop", "Ein Shop mit sehr langem Namen", 41), Triple("org.spiel", "Spiel", 12))) {
            shadowOf(app.packageManager).installPackage(PackageInfo().apply {
                packageName = p; requestedPermissions = alle; requestedPermissionsFlags = IntArray(4) { PackageInfo.REQUESTED_PERMISSION_GRANTED }
                applicationInfo = ApplicationInfo().apply { packageName = p; name = n; nonLocalizedLabel = n }
            })
            repeat(z) { app.protokoll.blockiert(p, listOf("analytics.tiktok.com", "app-measurement.com", "graph.tracker-mit-langem-namen.example.net")[it % 3], "HaGeZi Multi Light") }
        }
        app.protokoll.schreibe()
        app.lage.value = Lage(Zustand.AN)
    }

    private fun zeige(dunkel: Boolean, matt: Long? = null) { r.setContent { GlasThema(Farben(dunkel, matt?.let { Color(it) })) { Oberflaeche(app, ziel, {}, {}) } }; warte() }
    private fun warte() { repeat(6) { r.mainClock.advanceTimeBy(700); Thread.sleep(120); r.waitForIdle() } }
    private fun bild(n: String) { warte(); captureScreenRoboImage("build/bilder/$n.png") }

    @Test fun hell() {
        zeige(false); bild("start")
        for (o in listOf(Ort.HILFE, Ort.RECHTE, Ort.REGLER, Ort.GRENZEN, Ort.APPS, Ort.LIZENZEN)) { ziel.value = o; bild(o) }
    }
    @Test fun dunkel() {
        zeige(true); bild("start-dunkel")
        app.lage.value = Lage(Zustand.PAUSE, System.currentTimeMillis() + 300_000); bild("pause-dunkel")
        ziel.value = Ort.REGLER; warte(); r.onNodeWithText("DNS-Anbieter").performClick(); bild("dns-dunkel")
    }
    @Test fun check() {
        zeige(false); ziel.value = Ort.CHECK; r.waitUntil(20_000) { warte(); app.sicherheit.stand.value != null }; bild("check-leer")
        val sms = "android.permission.READ_SMS"
        for ((p, n) in listOf("de.falsch" to "WhatsApp", "com.thetruth" to "System Service")) shadowOf(app.packageManager).installPackage(PackageInfo().apply {
            packageName = p; requestedPermissions = arrayOf(sms); requestedPermissionsFlags = IntArray(1) { PackageInfo.REQUESTED_PERMISSION_GRANTED }
            applicationInfo = ApplicationInfo().apply { packageName = p; name = n; nonLocalizedLabel = n; targetSdkVersion = 36 }
        })
        r.onNodeWithText("Jetzt prüfen").performClick(); r.waitUntil(20_000) { warte(); app.sicherheit.stand.value!!.befunde.size == 2 }; bild("check-funde")
        r.onNodeWithText("WhatsApp").performClick(); bild("check-blatt")
        r.onNodeWithText("Ist in Ordnung").performClick(); r.waitUntil(20_000) { warte(); app.sicherheit.stand.value!!.befunde.size == 1 }
        check(app.einstellungen.auffaellig == 1)
        r.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Glas Schutz sieht Apps", substring = true)); bild("check-unten")
        r.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Privatsphäre")); r.onNodeWithText("Privatsphäre").performClick(); bild("check-privat")
        ziel.value = Ort.START; bild("start-fund")
    }
    @Test fun checkMatt() { zeige(true, 0xFF1D2328); ziel.value = Ort.CHECK; r.waitUntil(20_000) { warte(); app.sicherheit.stand.value != null }; bild("check-matt") }
    @Test fun mattHell() {
        zeige(false, 0xFFFAFBFC); bild("matt-start")
        for (o in listOf(Ort.HILFE, Ort.RECHTE, Ort.CHECK, Ort.REGLER)) { ziel.value = o; bild("matt-$o") }
        r.onNodeWithText("DNS-Anbieter").performClick(); bild("matt-dns")
    }
    @Test fun mattDunkel() { zeige(true, 0xFF1D2328); bild("matt-start-dunkel"); ziel.value = Ort.REGLER; bild("matt-regler-dunkel") }
    @Test fun mattKupfer() { zeige(true, 0xFFB87A55); bild("matt-start-kupfer"); ziel.value = Ort.REGLER; bild("matt-regler-kupfer") }
    @Test fun aussehenWaehlen() {
        r.setContent { AppThema(app) { Oberflaeche(app, ziel, {}, {}) } }; ziel.value = Ort.REGLER; warte()
        r.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Matt")); warte()
        r.onNodeWithText("Braucht den Launcher", substring = true).assertExists()
        r.onNodeWithText("Matt").performClick(); bild("matt-gewaehlt")
        check(app.einstellungen.flaeche == Flaeche.MATT)
    }
    @Test fun erlauben() {
        zeige(false); ziel.value = Ort.HILFE; warte()
        r.onAllNodesWithText("Erlauben")[0].performClick(); bild("erlauben")
        r.onNodeWithText("Überall erlauben").performClick(); warte()
        check(app.einstellungen.regeln.single().endsWith("|*")) { app.einstellungen.regeln }
    }
    @Test @Config(fontScale = 1.5f) fun grosseSchrift() { zeige(false); bild("start-gross"); ziel.value = Ort.RECHTE; bild("rechte-gross") }
}
