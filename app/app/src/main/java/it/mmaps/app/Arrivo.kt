package it.mmaps.app

// MMaps – la schermata di arrivo: l'omino salta di gioia con le braccia alzate (a piedi) o con la bici sopra la testa.
// Il navigatore è già fermo (niente GPS, niente voce). "Fine" riporta alla schermata iniziale.

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.*
import kotlin.random.Random

@Composable
fun SchermataArrivo(aPiedi: Boolean, nome: String?, dettagli: String?, fine: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Omino(aPiedi, Modifier.fillMaxWidth().height(280.dp))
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

/**
 * L'omino che festeggia: un corpo con le articolazioni (spalle, gomiti, anche, ginocchia)
 * che salta da un lato all'altro. A piedi alza le due braccia, in bici tiene la bici sopra la testa.
 * Nel punto più alto del salto escono le stelline arancioni.
 */
@Composable
fun Omino(aPiedi: Boolean, modifier: Modifier = Modifier) {
    var tempo by remember { mutableFloatStateOf(0f) }
    val stelle = remember { mutableListOf<Stella>() }
    val ultimoSalto = remember { intArrayOf(-1) }
    LaunchedEffect(Unit) {
        var prima = -1L
        while (true) withFrameNanos { n ->
            if (prima >= 0) tempo += min((n - prima) / 1e9f, 0.05f)
            prima = n
        }
    }
    val colore = MaterialTheme.colorScheme.onBackground
    val ombra = colore.copy(alpha = 0.15f)
    Canvas(modifier) {
        val t = tempo
        val alto = if (aPiedi) -60f else -120f
        val altezza = 290f - alto
        val sc = min(size.width / 380f, size.height / altezza)
        val ox = (size.width - 380f * sc) / 2f
        val oy = (size.height - altezza * sc) / 2f - alto * sc
        fun P(x: Float, y: Float) = Offset(ox + x * sc, oy + y * sc)
        fun linea(a: Offset, b: Offset, s: Float) = drawLine(colore, a, b, strokeWidth = s * sc, cap = StrokeCap.Round)
        fun arto(a: Offset, j: Offset, b: Offset, s: Float) { linea(a, j, s); linea(j, b, s) }

        val bici = !aPiedi
        val T = 1.9f
        val ciclo = t % (2 * T)
        val idx = if (ciclo < T) 0 else 1
        val u = (ciclo % T) / T
        val s = if (idx == 0) 1f else -1f
        val x0 = if (idx == 0) 145f else 235f
        fun v(f: (Posa) -> Float) = interpola(POSE, u, f)

        val hx = x0 + s * v { it.hx }
        val hy = v { it.hy } + if (bici) 4f else 0f
        val ln = s * v { it.ln }
        val sp = v { it.sp }
        val ax = sin(ln); val ay = -cos(ln); val px = -ay; val py = ax
        val lung = if (bici) 64f else 70f
        val nx = hx + ax * lung; val ny = hy + ay * lung

        // Le gambe (con le ginocchia che si piegano in fuori).
        var piedeGiu = 0f
        val gambe = listOf(Triple(-1f, v { it.f1 }, v { it.y1 }), Triple(1f, v { it.f2 }, v { it.y2 }))
        val disegniGambe = gambe.map { (sd, fd, fy) ->
            val a = Offset(hx + px * sd * 10f, hy + py * sd * 10f)
            val (k, f) = ik(a, Offset(x0 + s * fd + sd * sp, fy), 44f, 44f, hx)
            piedeGiu = max(piedeGiu, f.y)
            Triple(a, k, f)
        }
        // L'ombra a terra: più piccola quando l'omino è in aria.
        val sca = max(0.4f, 1f - max(0f, 272f - piedeGiu) / 110f)
        drawOval(ombra, topLeft = P(hx - 34f * sca, 271f), size = Size(68f * sca * sc, 10f * sc))
        drawLine(colore.copy(alpha = 0.25f), P(20f, 274f), P(360f, 274f), strokeWidth = 2f * sc)

        disegniGambe.forEach { (a, k, f) -> arto(P(a.x, a.y), P(k.x, k.y), P(f.x, f.y), 17f) }
        linea(P(hx + ax * 14f, hy + ay * 14f), P(hx + ax * (lung - 16f), hy + ay * (lung - 16f)), if (bici) 36f else 42f)
        val hr = if (bici) 22f else 25f
        drawCircle(colore, radius = (if (bici) 18f else 20f) * sc, center = P(nx + ax * hr, ny + ay * hr))

        val spalla = { sd: Float -> Offset(nx - ax * 12f + px * sd * (if (bici) 13f else 15f), ny - ay * 12f + py * sd * (if (bici) 13f else 15f)) }
        val mani: List<Offset>
        if (bici) {
            val cx = nx + s * v { it.bx }; val cy = ny + v { it.by }; val bt = s * v { it.bt }
            val c = cos(bt); val sn = sin(bt)
            fun B(x: Float, y: Float) = P(cx + x * c - y * sn, cy + x * sn + y * c)
            fun tubo(a: Offset, b: Offset) = drawLine(colore, a, b, strokeWidth = 6f * sc, cap = StrokeCap.Round)
            listOf(-55f, 55f).forEach { drawCircle(colore, 30f * sc, B(it, -58f), style = Stroke(6f * sc)) }
            val dietro = B(-55f, -58f); val davanti = B(55f, -58f); val pedali = B(0f, -50f)
            val sella = B(-24f, -12f); val sterzo = B(26f, -14f)
            tubo(dietro, pedali); tubo(pedali, sella); tubo(sella, dietro)
            tubo(pedali, sterzo); tubo(sterzo, davanti); tubo(sella, sterzo)
            tubo(sella, B(-28f, 0f)); tubo(B(-38f, 0f), B(-18f, 0f))
            tubo(sterzo, B(30f, 0f)); tubo(B(20f, 0f), B(42f, 0f))
            fun g(x: Float, y: Float) = Offset(cx + x * c - y * sn, cy + x * sn + y * c)
            mani = listOf(g(-28f, 0f), g(30f, 0f))
        } else {
            val a = spalla(-1f); val b = spalla(1f)
            mani = listOf(
                Offset(a.x + v { it.a0 } + s * v { it.a2 }, a.y + v { it.a1 }),
                Offset(b.x - v { it.a0 } + s * v { it.a2 }, b.y + v { it.a1 }),
            )
        }
        listOf(-1f, 1f).forEachIndexed { i, sd ->
            val sh = spalla(sd)
            val l = if (bici) 32f else 30f
            val (j, m) = ik(sh, mani[i], l, l, hx)
            arto(P(sh.x, sh.y), P(j.x, j.y), P(m.x, m.y), if (bici) 11f else 15f)
        }

        // Le stelline: escono nel punto più alto del salto e ricadono.
        val salto = (t / T).toInt()
        if (u > 0.38f && ultimoSalto[0] != salto) {
            ultimoSalto[0] = salto
            val sx = nx; val sy = ny - if (bici) 100f else 40f
            repeat(10) { n ->
                val ang = -PI.toFloat() / 2 + (Random.nextFloat() - 0.5f) * 2.6f
                val vel = 90f + Random.nextFloat() * 90f
                stelle += Stella(sx, sy, cos(ang) * vel, sin(ang) * vel, (Random.nextFloat() - 0.5f) * 600f, t,
                    0.6f + Random.nextFloat() * 0.8f, if (n % 3 == 0) ArancioneChiaro else Arancione)
            }
        }
        stelle.removeAll { t - it.t0 > 1.1f || t < it.t0 }
        stelle.forEach { st ->
            val tt = t - st.t0
            val x = st.x + st.vx * tt; val y = st.y + st.vy * tt + 160f * tt * tt
            val z = max(0f, st.z * (if (tt < 0.12f) tt / 0.12f * 1.3f else 1.3f - tt * 0.6f))
            val o = if (tt < 0.7f) 1f else max(0f, 1f - (tt - 0.7f) / 0.4f)
            val c = P(x, y)
            withTransform({ translate(c.x, c.y); rotate(st.vr * tt, Offset.Zero); scale(z * sc, z * sc, Offset.Zero) }) {
                drawPath(STELLA, st.colore.copy(alpha = o))
            }
        }
    }
}

private val ArancioneChiaro = androidx.compose.ui.graphics.Color(0xFFFF8A5B)

private class Stella(val x: Float, val y: Float, val vx: Float, val vy: Float, val vr: Float, val t0: Float, val z: Float,
                     val colore: androidx.compose.ui.graphics.Color)

private val STELLA = Path().apply {
    val p = floatArrayOf(0f, -10f, 2.9f, -4f, 9.5f, -3.1f, 4.7f, 1.5f, 5.9f, 8.1f, 0f, 5f, -5.9f, 8.1f, -4.7f, 1.5f, -9.5f, -3.1f, -2.9f, -4f)
    moveTo(p[0], p[1]); var i = 2
    while (i < p.size) { lineTo(p[i], p[i + 1]); i += 2 }
    close()
}

/** Una posa del salto. hx, f1, f2, a2, bx sono spostamenti nel verso del salto. */
private class Posa(
    val t: Float, val hx: Float, val hy: Float, val ln: Float,
    val f1: Float, val f2: Float, val sp: Float, val y1: Float, val y2: Float,
    val a0: Float, val a1: Float, val a2: Float,
    val bx: Float, val by: Float, val bt: Float,
)

// Il salto: fermo, si piega, si spinge, in aria, tocca terra, ammortizza, fermo.
private val POSE = listOf(
    Posa(0f, 0f, 190f, 0f, 0f, 0f, 10f, 272f, 272f, -10f, -72f, 0f, 0f, -50f, 0f),
    Posa(.14f, 3f, 222f, .22f, 0f, 0f, 14f, 272f, 272f, -14f, 46f, -10f, -4f, -34f, -.05f),
    Posa(.25f, 18f, 186f, .12f, 6f, 2f, 10f, 272f, 266f, -8f, -76f, 8f, 6f, -56f, .08f),
    Posa(.40f, 45f, 134f, -.04f, 40f, 47f, 13f, 198f, 204f, -14f, -74f, 6f, 4f, -56f, .16f),
    Posa(.55f, 84f, 184f, -.08f, 88f, 92f, 10f, 266f, 272f, -10f, -72f, 6f, 0f, -46f, -.06f),
    Posa(.66f, 90f, 216f, .13f, 90f, 90f, 13f, 272f, 272f, -18f, -56f, 4f, 0f, -36f, 0f),
    Posa(.82f, 90f, 190f, 0f, 90f, 90f, 10f, 272f, 272f, -10f, -72f, 0f, 0f, -50f, 0f),
    Posa(1f, 90f, 190f, 0f, 90f, 90f, 10f, 272f, 272f, -10f, -72f, 0f, 0f, -50f, 0f),
)

/** Passa da una posa all'altra in modo morbido (curva di Hermite). */
private fun interpola(k: List<Posa>, u: Float, f: (Posa) -> Float): Float {
    var i = 0
    while (i < k.size - 2 && u > k[i + 1].t) i++
    val k0 = k[i]; val k1 = k[i + 1]
    val h = k1.t - k0.t
    val x = ((u - k0.t) / h).coerceIn(0f, 1f)
    fun tan(j: Int) = if (j <= 0 || j >= k.size - 1) 0f else (f(k[j + 1]) - f(k[j - 1])) / (k[j + 1].t - k[j - 1].t)
    val p0 = f(k0); val p1 = f(k1); val m0 = tan(i) * h; val m1 = tan(i + 1) * h
    val x2 = x * x; val x3 = x2 * x
    return (2 * x3 - 3 * x2 + 1) * p0 + (x3 - 2 * x2 + x) * m0 + (-2 * x3 + 3 * x2) * p1 + (x3 - x2) * m1
}

/** Trova dove sta il gomito o il ginocchio: sempre verso l'esterno del corpo. */
private fun ik(a: Offset, t: Offset, l1: Float, l2: Float, centro: Float): Pair<Offset, Offset> {
    val dx = t.x - a.x; val dy = t.y - a.y
    val d = hypot(dx, dy).coerceIn(abs(l1 - l2) + 1f, l1 + l2 - 0.5f)
    val ang = atan2(dy, dx)
    val al = acos(((l1 * l1 + d * d - l2 * l2) / (2 * l1 * d)).coerceIn(-1f, 1f))
    val j1 = Offset(a.x + l1 * cos(ang + al), a.y + l1 * sin(ang + al))
    val j2 = Offset(a.x + l1 * cos(ang - al), a.y + l1 * sin(ang - al))
    val fine = Offset(a.x + cos(ang) * d, a.y + sin(ang) * d)
    return (if (abs(j1.x - centro) > abs(j2.x - centro)) j1 else j2) to fine
}
