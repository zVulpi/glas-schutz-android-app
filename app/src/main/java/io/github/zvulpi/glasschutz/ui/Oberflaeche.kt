package io.github.zvulpi.glasschutz.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zvulpi.glasschutz.GlasSchutzApp

/** Reiter und Unterseiten als einfacher Stapel. Unterseiten für eine App heißen "app:paket". */
object Ort {
    const val START = "start"; const val RECHTE = "rechte"; const val CHECK = "check"; const val REGLER = "regler"
    const val HILFE = "hilfe"; const val GRENZEN = "grenzen"; const val LIZENZEN = "lizenzen"; const val APPS = "apps"; const val AUSNAHMEN = "ausnahmen"
    val reiter = listOf(START, RECHTE, CHECK, REGLER)
}

class Navi(val stapel: MutableList<String>) {
    val ort get() = stapel.last()
    fun geh(o: String) { if (o in Ort.reiter) { stapel.clear(); if (o != Ort.START) stapel.add(Ort.START) }; stapel.add(o) }
    fun zurueck() { if (stapel.size > 1) stapel.removeAt(stapel.lastIndex) }
}

@Composable
fun Oberflaeche(app: GlasSchutzApp, ziel: MutableState<String?>, schalte: (Boolean) -> Unit, kachel: () -> Unit) {
    val navi = rememberSaveable(saver = listSaver({ it.stapel.toList() }, { Navi(it.toMutableStateList()) })) { Navi(mutableStateListOf(Ort.START)) }
    LaunchedEffect(ziel.value) { ziel.value?.let { navi.geh(it); ziel.value = null } }
    BackHandler(navi.stapel.size > 1) { navi.zurueck() }

    val ebene = rememberGraphicsLayer()
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().drawWithContent { ebene.record { this@drawWithContent.drawContent() }; drawLayer(ebene) }) {
            Hintergrund()
            AnimatedContent(navi.ort, transitionSpec = {
                val tiefer = targetState !in Ort.reiter; val zurueck = initialState !in Ort.reiter && !tiefer
                val feder = spring<androidx.compose.ui.unit.IntOffset>(0.9f, Spring.StiffnessMediumLow)
                val (rein, raus) = when { tiefer -> 1 to -1; zurueck -> -1 to 1; else -> 0 to 0 }
                (fadeIn(tween(260, 60)) + slideInHorizontally(feder) { it / 8 * rein } + scaleIn(tween(260), if (rein == 0) 0.985f else 1f)) togetherWith
                    (fadeOut(tween(140)) + slideOutHorizontally(feder) { it / 8 * raus })
            }, label = "seite") { o ->
                when {
                    o == Ort.START -> StartSeite(app, navi, schalte)
                    o == Ort.RECHTE -> RechteSeite(app)
                    o == Ort.CHECK -> CheckSeite(app, navi)
                    o == Ort.REGLER -> ReglerSeite(app, navi, kachel)
                    o == Ort.HILFE -> HilfeSeite(app, navi)
                    o == Ort.GRENZEN -> GrenzenSeite(navi)
                    o == Ort.LIZENZEN -> LizenzSeite(navi)
                    o == Ort.APPS -> AppAuswahlSeite(app, navi)
                    o == Ort.AUSNAHMEN -> AusnahmenSeite(app, navi)
                    o.startsWith("app:") -> AppSeite(app, navi, o.substring(4))
                }
            }
        }
        Leiste(ebene, navi, Modifier.align(Alignment.BottomCenter))
    }
}

/** Schwebende Leiste aus Milchglas: zeichnet den Inhalt darunter noch einmal, aber unscharf. */
@Composable
private fun Leiste(ebene: androidx.compose.ui.graphics.layer.GraphicsLayer, navi: Navi, modifier: Modifier) {
    val f = farben; val form = CircleShape
    var ort by remember { mutableStateOf(Offset.Zero) }
    val matt = rememberGraphicsLayer()
    val aktiv = navi.stapel.lastOrNull { it in Ort.reiter } ?: Ort.START
    val b = 76.dp
    Box(modifier.navigationBarsPadding().padding(bottom = 12.dp)
        .then(if (f.matt != null) Modifier else Modifier.dropShadow(form, Shadow(28.dp, f.schatten, offset = DpOffset(0.dp, 8.dp))))
        // Bei matt trennt ein Ring in der Hintergrundfarbe die Leiste von den gleichfarbigen Karten
        .then(if (f.matt != null) Modifier.clip(form).background(f.grund).padding(5.dp) else Modifier)
        .clip(form)
        .onGloballyPositioned { ort = it.positionInRoot() }
        .drawBehind {
            if (f.matt != null) return@drawBehind
            matt.renderEffect = BlurEffect(22.dp.toPx(), 22.dp.toPx(), TileMode.Clamp)
            matt.record { translate(-ort.x, -ort.y) { drawLayer(ebene) } }
            drawLayer(matt)
        }
        .glas(f, form).padding(5.dp)) {
        val x by animateDpAsState(b * Ort.reiter.indexOf(aktiv), spring(0.78f, Spring.StiffnessMediumLow), label = "reiter")
        Box(Modifier.offset(x).size(b, 54.dp).clip(form).background(f.reiter))
        Row {
            listOf("Start" to Zeichen.SCHILD, "Rechte" to Zeichen.RECHTE, "Check" to Zeichen.CHECK, "Regler" to Zeichen.REGLER).forEachIndexed { i, (name, z) ->
                val o = Ort.reiter[i]; val an = o == aktiv
                Column(Modifier.size(b, 54.dp).clickable(remember { MutableInteractionSource() }, null, role = Role.Tab) { navi.geh(o) }.semantics { selected = an },
                    Arrangement.Center, Alignment.CenterHorizontally) {
                    Bildchen(z, if (an) f.text else f.leise, 23.dp)
                    T(name, groesse = 12.sp, dicke = if (an) 600 else 500, farbe = if (an) f.text else f.leise, zeilen = 1)
                }
            }
        }
    }
}

@Composable
fun Seite(titel: String, navi: Navi? = null, inhalt: LazyListScope.() -> Unit) {
    val rand = WindowInsets.systemBars.asPaddingValues()
    LazyColumn(Modifier.fillMaxSize(), rememberLazyListState(),
        PaddingValues(20.dp, rand.calculateTopPadding() + 12.dp, 20.dp, rand.calculateBottomPadding() + 108.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item(key = "titel") {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (navi != null) {
                    Box(Modifier.tippbar(nachgeben = 0.9f) { navi.zurueck() }.size(48.dp).glas(farben, CircleShape), Alignment.Center) { Bildchen(Zeichen.ZURUECK, farben.text, name = "Zurück") }
                    Spacer(Modifier.width(14.dp))
                }
                T(titel, Modifier.semantics { heading() }, groesse = if (navi != null) 25.sp else 32.sp, dicke = 700, zeilen = 2)
            }
        }
        inhalt()
    }
}

/** Von unten einfahrende Karte. */
@Composable
fun Blatt(offen: Boolean, zu: () -> Unit, inhalt: @Composable ColumnScope.() -> Unit) {
    if (!offen) return
    androidx.compose.ui.window.Dialog(zu, androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        var da by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { da = true }
        Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null, onClick = zu), Alignment.BottomCenter) {
            AnimatedVisibility(da, enter = slideInVertically(spring(0.85f, Spring.StiffnessMediumLow)) { it / 3 } + fadeIn()) {
                Column(Modifier.navigationBarsPadding().padding(14.dp).widthIn(max = 520.dp).fillMaxWidth()
                    .glas(farben, RoundedCornerShape(34.dp), deckend = true).clickable(remember { MutableInteractionSource() }, null) { }
                    .padding(24.dp), content = inhalt)
            }
        }
    }
}
