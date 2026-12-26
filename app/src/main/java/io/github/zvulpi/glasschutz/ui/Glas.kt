package io.github.zvulpi.glasschutz.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.core.graphics.drawable.toBitmap
import androidx.activity.compose.LocalActivity
import androidx.core.view.WindowCompat
import io.github.zvulpi.glasschutz.GlasSchutzApp
import io.github.zvulpi.glasschutz.R
import io.github.zvulpi.glasschutz.daten.Flaeche
import io.github.zvulpi.glasschutz.daten.Vorgabe
import io.github.zvulpi.glasschutz.rechte.Apps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Farben der Oberfläche. Mit [matt] sind Flächen einfarbig, ohne Verlauf, Lichtkante und Schatten; alles Übrige leitet sich davon ab. */
class Farben(dunkel: Boolean, val matt: Color? = null) {
    // Bei matt entscheidet die Fläche selbst, ob helle oder dunkle Schrift darauf besser lesbar ist
    val dunkel = if (matt == null) dunkel else kontrast(Color.White, matt) >= kontrast(Color.Black, matt)
    private fun <E> w(d: E, h: E) = if (this.dunkel) d else h

    val grund = if (matt == null) w(Color(0xFF0E1114), Color(0xFFEEF1F4)) else when {
        this.dunkel -> if (matt.luminance() < 0.011f) Color.White.copy(alpha = 0.11f).compositeOver(matt) else lerp(matt, Color.Black, 0.35f)
        matt.luminance() > 0.6f -> lerp(matt, Color.Black, 0.06f)
        else -> lerp(matt, Color.White, 0.25f)
    }
    val fleck1 = w(Color(0xFF2A343D), Color(0xFFFFFFFF))
    val fleck2 = w(Color(0xFF1B2830), Color(0xFFCFDAE4))
    val fleck3 = w(Color(0xFF232A35), Color(0xFFDCE0EA))
    val text = w(HELL, DUNKEL).let { if (matt == null || lesbar(it)) it else w(Color.White, Color.Black) }
    val leise = if (matt == null) w(Color(0xFFA3AEB8), Color(0xFF55616C))
        else listOf(0.35f, 0.25f, 0.15f, 0.08f).map { lerp(text, matt, it) }.firstOrNull(::lesbar) ?: text
    val akzent = if (matt == null) w(Color(0xFFDDE6ED), Color(0xFF3A4854)) else text
    val aufAkzent = matt ?: w(Color(0xFF14191D), Color(0xFFFFFFFF))
    val glasOben = matt ?: w(Color(0x24FFFFFF), Color(0xB8FFFFFF))
    val glasUnten = matt ?: w(Color(0x12FFFFFF), Color(0x7AFFFFFF))
    val kanteOben = w(Color(0x4DFFFFFF), Color(0xFFFFFFFF))
    val kanteUnten = w(Color(0x14FFFFFF), Color(0x59FFFFFF))
    val linie = if (matt == null) w(Color(0x1FFFFFFF), Color(0x1A2B3A47)) else text.copy(alpha = 0.12f)
    val schatten = if (matt == null) w(Color(0x59000000), Color(0x1F33475A)) else Color.Transparent
    /** Das gewählte Feld in einer Auswahl. */
    val gewaehlt = if (matt == null) w(Color(0x40FFFFFF), Color.White) else ton(0.18f, Color.White)
    val reiter = if (matt == null) w(Color(0x2BFFFFFF), Color(0xB3FFFFFF)) else ton(0.14f, null)
    /** Knöpfe liegen oft auf einer Karte und brauchen bei matt einen eigenen Ton. */
    val knopf = if (matt == null) Color.Transparent else ton(0.10f, null)

    private fun lesbar(c: Color) = kontrast(c, matt!!) >= 4.5f && kontrast(c, grund) >= 4.5f
    /** Leichter Ton aus der Schriftfarbe. Würde die Schrift darauf zu schwach, geht es in die andere Richtung. */
    private fun ton(a: Float, hell: Color?) = when {
        !dunkel && hell != null -> hell.copy(alpha = 0.85f)
        text.copy(alpha = a).let { t -> listOf(matt!!, grund).all { kontrast(text, t.compositeOver(linie.compositeOver(it))) >= 4.5f } } -> text.copy(alpha = a)
        else -> w(Color.Black, Color.White).copy(alpha = 0.3f)
    }

    companion object {
        private val HELL = Color(0xFFF1F4F6)
        private val DUNKEL = Color(0xFF1B2229)
        fun kontrast(a: Color, b: Color): Float { val x = a.luminance() + 0.05f; val y = b.luminance() + 0.05f; return maxOf(x, y) / minOf(x, y) }
        fun mattStandard(dunkel: Boolean) = if (dunkel) Color(0xFF1D2328) else Color(0xFFFAFBFC)

        /** Eigene Wahl zuerst. „Wie Launcher“ übernimmt, was er vorgibt; ohne ihn bleibt es beim Glas. */
        fun fuer(f: Flaeche, v: Vorgabe?, system: Boolean): Farben = when (f) {
            Flaeche.GLAS -> Farben(system)
            Flaeche.MATT -> Farben(system, mattStandard(system))
            Flaeche.LAUNCHER -> if (v == null) Farben(system) else Farben(!v.hell, if (v.matt) v.farbe?.let { Color(it) } ?: mattStandard(!v.hell) else null)
        }
    }
}

val LocalFarben = staticCompositionLocalOf { Farben(false) }
val farben @Composable get() = LocalFarben.current

private fun schnitt(w: Int) = Font(R.font.snpro, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
val SnPro = FontFamily(listOf(400, 500, 600, 700).map(::schnitt))

@Composable
fun GlasThema(f: Farben, inhalt: @Composable () -> Unit) = CompositionLocalProvider(LocalFarben provides f, content = inhalt)

@Composable
fun AppThema(app: GlasSchutzApp, inhalt: @Composable () -> Unit) {
    val flaeche by app.aussehen.flaeche.collectAsState(); val vorgabe by app.aussehen.vorgabe.collectAsState()
    val system = isSystemInDarkTheme()
    val f = remember(flaeche, vorgabe, system) { Farben.fuer(flaeche, vorgabe, system) }
    // Uhr und Symbole der Statusleiste müssen zum Hintergrund passen, auch wenn der vom System abweicht
    val fenster = LocalActivity.current?.window
    if (fenster != null) SideEffect {
        WindowCompat.getInsetsController(fenster, fenster.decorView).apply { isAppearanceLightStatusBars = !f.dunkel; isAppearanceLightNavigationBars = !f.dunkel }
    }
    GlasThema(f, inhalt)
}

@Composable
fun T(
    text: String, modifier: Modifier = Modifier, groesse: TextUnit = 16.sp, dicke: Int = 400, farbe: Color = farben.text,
    zeilen: Int = Int.MAX_VALUE, mitte: Boolean = false, schrumpft: Boolean = false,
) = BasicText(
    text, modifier,
    TextStyle(farbe, groesse, FontWeight(dicke), fontFamily = SnPro, lineHeight = groesse * 1.32f,
        textAlign = if (mitte) TextAlign.Center else TextAlign.Unspecified),
    maxLines = zeilen, overflow = TextOverflow.Ellipsis,
    autoSize = if (schrumpft) TextAutoSize.StepBased(12.sp, groesse) else null,
)

/** Ruhiger Hintergrund aus drei weichen Lichtflecken. Steht still, kostet also keinen Akku. */
@Composable
fun Hintergrund(modifier: Modifier = Modifier) {
    val f = farben
    Spacer(modifier.fillMaxSize().drawBehind {
        drawRect(f.grund)
        if (f.matt != null) return@drawBehind
        fun fleck(c: Color, x: Float, y: Float, r: Float) {
            val m = Offset(size.width * x, size.height * y)
            drawRect(Brush.radialGradient(listOf(c, c.copy(alpha = 0f)), m, size.width * r))
        }
        fleck(f.fleck2, 0.95f, 0.10f, 1.0f)
        fleck(f.fleck1, 0.10f, 0.28f, 0.9f)
        fleck(f.fleck3, 0.15f, 0.85f, 1.1f)
    })
}

fun Modifier.glas(f: Farben, form: Shape = RoundedCornerShape(28.dp), deckend: Boolean = false) = if (f.matt != null) clip(form).background(f.matt) else this
    .dropShadow(form, Shadow(24.dp, f.schatten, offset = DpOffset(0.dp, 8.dp)))
    .clip(form)
    .then(if (deckend) Modifier.background(if (f.dunkel) Color(0xF21D2328) else Color(0xF5F7F9FB)) else Modifier)
    .background(Brush.verticalGradient(listOf(f.glasOben, f.glasUnten)))
    .border(1.dp, Brush.verticalGradient(listOf(f.kanteOben, f.kanteUnten)), form)

@Composable
fun Karte(modifier: Modifier = Modifier, innen: Dp = 20.dp, inhalt: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().glas(farben).padding(innen), content = inhalt)

/** Tippen mit leichtem Nachgeben statt Wellen. */
@Composable
fun Modifier.tippbar(rolle: Role = Role.Button, an: Boolean = true, nachgeben: Float = 0.97f, tu: () -> Unit): Modifier {
    val quelle = remember { MutableInteractionSource() }
    val gedrueckt by quelle.collectIsPressedAsState()
    val s by animateFloatAsState(if (gedrueckt) nachgeben else 1f, spring(0.6f, Spring.StiffnessMediumLow), label = "druck")
    return this.graphicsLayer { scaleX = s; scaleY = s; alpha = if (gedrueckt) 0.8f else 1f }
        .clickable(quelle, null, an, role = rolle, onClick = tu)
}

@Composable
fun Knopf(text: String, modifier: Modifier = Modifier, voll: Boolean = false, tu: () -> Unit) {
    val f = farben; val form = CircleShape
    Box(
        modifier.tippbar(tu = tu).heightIn(min = 48.dp)
            .then(if (voll) Modifier.clip(form).background(f.akzent) else if (f.matt != null) Modifier.clip(form).background(f.knopf) else Modifier.glas(f, form))
            .padding(horizontal = 20.dp, vertical = 11.dp),
        Alignment.Center,
    ) { T(text, groesse = 16.sp, dicke = 600, farbe = if (voll) f.aufAkzent else f.text, mitte = true) }
}

@Composable
fun Schalter(an: Boolean, name: String, setze: (Boolean) -> Unit) {
    val f = farben
    val x by animateDpAsState(if (an) 22.dp else 2.dp, spring(0.7f, Spring.StiffnessMedium), label = "schalter")
    val c by animateColorAsState(if (an) f.akzent else f.leise.copy(alpha = 0.35f), label = "schalterfarbe")
    Box(Modifier.clickable(remember { MutableInteractionSource() }, null, role = Role.Switch) { setze(!an) }
        .semantics { contentDescription = name; toggleableState = ToggleableState(an) }
        .padding(vertical = 8.dp).size(50.dp, 30.dp).clip(CircleShape).background(c)) {
        Box(Modifier.offset(x, 2.dp).size(26.dp).clip(CircleShape).background(if (an) f.aufAkzent else Color.White))
    }
}

@Composable
fun <E> Auswahl(alle: List<E>, gewaehlt: E, name: (E) -> String, modifier: Modifier = Modifier, waehle: (E) -> Unit) {
    val f = farben
    BoxWithConstraints(modifier.fillMaxWidth().height(48.dp).clip(CircleShape).background(f.linie).padding(4.dp)) {
        val b = maxWidth / alle.size
        val x by animateDpAsState(b * alle.indexOf(gewaehlt), spring(0.8f, Spring.StiffnessMediumLow), label = "auswahl")
        Box(Modifier.offset(x).width(b).fillMaxHeight().clip(CircleShape)
            .background(f.gewaehlt))
        Row { alle.forEach { e ->
            Box(Modifier.width(b).fillMaxHeight().clickable(remember { MutableInteractionSource() }, null, role = Role.Tab) { waehle(e) }
                .semantics { stateDescription = if (e == gewaehlt) "ausgewählt" else "" }, Alignment.Center) {
                T(name(e), Modifier.padding(horizontal = 6.dp), groesse = 15.sp, dicke = if (e == gewaehlt) 600 else 500, farbe = if (e == gewaehlt) f.text else f.leise, zeilen = 1, schrumpft = true)
            }
        } }
    }
}

/** Eine Zeile in einer Karte. */
@Composable
fun Zeile(
    titel: String, unter: String? = null, vorn: (@Composable () -> Unit)? = null, hinten: (@Composable () -> Unit)? = null,
    zeilenUnter: Int = 3, tu: (() -> Unit)? = null,
) = Row(
    Modifier.fillMaxWidth().then(if (tu != null) Modifier.tippbar(nachgeben = 0.985f, tu = tu) else Modifier).heightIn(min = 52.dp).padding(vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (vorn != null) { vorn(); Spacer(Modifier.width(14.dp)) }
    Column(Modifier.weight(1f)) {
        T(titel, dicke = 500, zeilen = 2)
        if (unter != null) T(unter, groesse = 14.sp, farbe = farben.leise, zeilen = zeilenUnter)
    }
    if (hinten != null) { Spacer(Modifier.width(12.dp)); hinten() }
}

@Composable
fun Strich() = Spacer(Modifier.fillMaxWidth().height(1.dp).background(farben.linie))

@Composable
fun AppBild(paket: String, groesse: Dp = 38.dp) {
    val c = LocalContext.current.applicationContext
    val bild by produceState<ImageBitmap?>(null, paket) {
        value = withContext(Dispatchers.IO) { runCatching { Apps.bild(c, paket)?.toBitmap(112, 112)?.asImageBitmap() }.getOrNull() }
    }
    val b = bild
    if (b != null) Image(b, null, Modifier.size(groesse).clip(RoundedCornerShape(groesse * 0.27f)))
    else Box(Modifier.size(groesse).clip(RoundedCornerShape(groesse * 0.27f)).background(farben.linie))
}

enum class Zeichen(vararg val pfade: String) {
    SCHILD("M12,3.2C14,4.9 16.6,5.6 19.2,5.7C19.6,12.3 17.4,17.6 12,20.8C6.6,17.6 4.4,12.3 4.8,5.7C7.4,5.6 10,4.9 12,3.2Z"),
    HAKEN("M8.9,11.9L11.2,14.2L15.3,9.7"),
    RECHTE("M12,3.5C13.7,3.5 15,4.8 15,6.5L15,11.5C15,13.2 13.7,14.5 12,14.5C10.3,14.5 9,13.2 9,11.5L9,6.5C9,4.8 10.3,3.5 12,3.5Z", "M5.8,11.5C5.8,15 8.5,17.6 12,17.6C15.5,17.6 18.2,15 18.2,11.5", "M12,17.6L12,20.5"),
    CHECK("M4.5,6.8L6,8.3L8.8,5.3", "M4.5,16.3L6,17.8L8.8,14.8", "M12.5,7L19.5,7", "M12.5,16.5L19.5,16.5"),
    REGLER("M4,8L13,8", "M18,8L20,8", "M15.5,5.8C16.8,5.8 17.8,6.8 17.8,8C17.8,9.2 16.8,10.2 15.5,10.2C14.3,10.2 13.3,9.2 13.3,8C13.3,6.8 14.3,5.8 15.5,5.8Z", "M4,16L6,16", "M11,16L20,16", "M8.5,13.8C9.8,13.8 10.8,14.8 10.8,16C10.8,17.2 9.8,18.2 8.5,18.2C7.3,18.2 6.3,17.2 6.3,16C6.3,14.8 7.3,13.8 8.5,13.8Z"),
    PFEIL("M9.5,6L15.5,12L9.5,18"),
    ZURUECK("M14.5,6L8.5,12L14.5,18"),
    PAUSE("M10.2,9.2L10.2,14.4", "M13.8,9.2L13.8,14.4");

    val wege by lazy { pfade.map { PathParser().parsePathString(it).toPath() } }
}

fun DrawScope.zeichne(z: Zeichen, farbe: Color, dicke: Float = 1.7f, anteil: Float = 1f) {
    val s = size.minDimension / 24f
    drawContext.canvas.save(); drawContext.canvas.scale(s, s)
    z.wege.forEach { w ->
        val p = if (anteil >= 1f) w else Path().also { val m = PathMeasure(); m.setPath(w, false); m.getSegment(0f, m.length * anteil, it) }
        drawPath(p, farbe, style = Stroke(dicke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
    drawContext.canvas.restore()
}

@Composable
fun Bildchen(z: Zeichen, farbe: Color = farben.leise, groesse: Dp = 24.dp, name: String? = null) =
    Spacer(Modifier.size(groesse).then(if (name != null) Modifier.semantics { contentDescription = name; role = Role.Image } else Modifier)
        .drawBehind { zeichne(z, farbe) })

@Composable
fun Hakenfeld(an: Boolean) {
    val f = farben
    val a by animateFloatAsState(if (an) 1f else 0f, spring(0.8f, Spring.StiffnessMediumLow), label = "haken")
    Spacer(Modifier.size(28.dp).clip(CircleShape).drawBehind {
        drawCircle(f.leise.copy(alpha = 0.5f), size.minDimension / 2 - 1.dp.toPx(), style = Stroke(1.5.dp.toPx()))
        if (a > 0f) { drawCircle(f.akzent, size.minDimension / 2 * a.coerceIn(0f, 1f)); zeichne(Zeichen.HAKEN, f.aufAkzent, 2f, a.coerceIn(0f, 1f)) }
    })
}
