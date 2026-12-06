package it.mmaps.app

// MMaps – la schermata di arrivo: l'omino salta di gioia (a piedi) o alza le braccia in bici.
// Il navigatore è già fermo (niente GPS, niente voce). "Fine" riporta alla schermata iniziale.

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@Composable
fun SchermataArrivo(aPiedi: Boolean, nome: String?, dettagli: String?, fine: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Omino(aPiedi, Modifier.size(220.dp))
        Spacer(Modifier.height(16.dp))
        Text("Sei arrivato!", style = MaterialTheme.typography.displaySmall, textAlign = TextAlign.Center)
        nome?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        }
        dettagli?.let {
            Text(it, style = MaterialTheme.typography.bodyLarge, color = GrigioScuro, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(32.dp))
        PulsantePrincipale("Fine", Modifier.fillMaxWidth()) { fine() }
    }
}

/** L'omino arancione che festeggia. A piedi salta; in bici saltella sulla bici con le braccia alzate. */
@Composable
fun Omino(aPiedi: Boolean, modifier: Modifier = Modifier) {
    val giro = rememberInfiniteTransition(label = "omino")
    val salto by giro.animateFloat(
        0f, 1f, infiniteRepeatable(tween(450, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "salto",
    )
    val ombra = GrigioChiaro
    val bici = MaterialTheme.colorScheme.onBackground
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val spessore = w * 0.065f
        // L'ombra a terra: più piccola quando l'omino è in alto.
        drawOval(ombra, topLeft = Offset(w * (0.30f + 0.06f * salto), h * 0.92f),
            size = androidx.compose.ui.geometry.Size(w * (0.40f - 0.12f * salto), h * 0.05f))
        val su = -h * (if (aPiedi) 0.16f else 0.06f) * salto
        if (aPiedi) personaChesalta(w, h, su, spessore, salto) else inBici(w, h, su, spessore, salto, bici)
    }
}

private fun DrawScope.linea(a: Offset, b: Offset, s: Float) =
    drawLine(Arancione, a, b, strokeWidth = s, cap = StrokeCap.Round)

private fun DrawScope.personaChesalta(w: Float, h: Float, su: Float, s: Float, salto: Float) {
    val cx = w / 2
    val testa = Offset(cx, h * 0.24f + su)
    drawCircle(Arancione, radius = w * 0.09f, center = testa)
    val collo = Offset(cx, h * 0.35f + su); val anca = Offset(cx, h * 0.62f + su)
    linea(collo, anca, s * 1.3f)
    // Braccia in alto, a V (più aperte in alto nel salto).
    val apri = w * (0.16f + 0.05f * salto)
    linea(Offset(cx, h * 0.40f + su), Offset(cx - apri, h * 0.20f + su), s)
    linea(Offset(cx, h * 0.40f + su), Offset(cx + apri, h * 0.20f + su), s)
    // Gambe: piegate a terra, distese in aria.
    val gamba = w * (0.12f - 0.04f * salto)
    linea(anca, Offset(cx - gamba, h * 0.86f + su), s)
    linea(anca, Offset(cx + gamba, h * 0.86f + su), s)
    // Raggi di gioia sopra la testa.
    if (salto > 0.5f) {
        val r = w * 0.15f
        listOf(-50.0, 0.0, 50.0).forEach { gradi ->
            val a = Math.toRadians(gradi - 90)
            val dx = kotlin.math.cos(a).toFloat(); val dy = kotlin.math.sin(a).toFloat()
            drawLine(ArancioneScuro, Offset(testa.x + dx * r, testa.y + dy * r), Offset(testa.x + dx * r * 1.4f, testa.y + dy * r * 1.4f),
                strokeWidth = s * 0.5f, cap = StrokeCap.Round)
        }
    }
}

private fun DrawScope.inBici(w: Float, h: Float, su: Float, s: Float, salto: Float, colore: androidx.compose.ui.graphics.Color) {
    // La bici: due ruote, telaio, manubrio e sella.
    val raggio = w * 0.15f
    val dietro = Offset(w * 0.27f, h * 0.76f + su * 0.4f); val davanti = Offset(w * 0.73f, h * 0.76f + su * 0.4f)
    val stile = Stroke(width = s * 0.8f)
    drawCircle(colore, radius = raggio, center = dietro, style = stile)
    drawCircle(colore, radius = raggio, center = davanti, style = stile)
    val pedali = Offset(w * 0.46f, h * 0.76f + su * 0.4f)
    val sella = Offset(w * 0.40f, h * 0.55f + su * 0.4f)
    val sterzo = Offset(w * 0.66f, h * 0.53f + su * 0.4f)
    fun telaio(a: Offset, b: Offset) = drawLine(colore, a, b, strokeWidth = s * 0.7f, cap = StrokeCap.Round)
    telaio(dietro, pedali); telaio(pedali, sella); telaio(sella, dietro)
    telaio(sella, sterzo); telaio(pedali, sterzo); telaio(sterzo, davanti)
    telaio(Offset(sterzo.x - w * 0.03f, sterzo.y - h * 0.04f), Offset(sterzo.x + w * 0.05f, sterzo.y - h * 0.05f))
    // L'omino seduto, che si alza un po' e alza le braccia.
    val anca = Offset(sella.x, sella.y - h * 0.02f + su)
    val spalle = Offset(w * 0.47f, h * 0.30f + su)
    linea(anca, spalle, s * 1.3f)
    drawCircle(Arancione, radius = w * 0.08f, center = Offset(spalle.x + w * 0.01f, spalle.y - h * 0.13f))
    val apri = w * (0.17f + 0.04f * salto)
    linea(spalle, Offset(spalle.x - apri, spalle.y - h * 0.16f), s)
    linea(spalle, Offset(spalle.x + apri, spalle.y - h * 0.16f), s)
    // Gamba sul pedale.
    val ginocchio = Offset(w * 0.53f, h * 0.60f + su * 0.7f)
    linea(anca, ginocchio, s); linea(ginocchio, pedali, s)
}
