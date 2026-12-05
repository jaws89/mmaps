package it.mmaps.app

// MMaps – lo stile dell'app: le stesse regole del sito (CLAUDE.md).
// Font Atkinson Hyperlegible Next, un solo colore di accento, pulsanti alti 56, angoli 16.

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

val Arancione = Color(0xFFFF5A1F)        // percorso e frecce
val ArancioneScuro = Color(0xFFD4430C)   // pulsanti pieni, sempre con testo bianco
val Nero = Color(0xFF111418)
val Sfondo = Color(0xFFF5F5F1)
val GrigioScuro = Color(0xFF4A4F57)
val GrigioChiaro = Color(0xFFE6E6E1)   // sfondo dei preferiti nella tendina

val Atkinson = FontFamily(
    Font(R.font.atkinson, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
    Font(R.font.atkinson, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700))),
)

// Testo per chi è dislessico: lettere più distanziate (+0,04 em), interlinea 1,45.
private fun stile(dimensione: Int, grassetto: Boolean = false, interlinea: Double = 1.45) = TextStyle(
    fontFamily = Atkinson,
    fontWeight = if (grassetto) FontWeight.Bold else FontWeight.Normal,
    fontSize = dimensione.sp,
    letterSpacing = 0.04.em,
    lineHeight = (dimensione * interlinea).sp,
)

// TUTTI gli stili vanno definiti qui, con la spaziatura in "em":
// Android, quando anima un testo (per esempio l'etichetta di un campo che si sposta),
// passa da uno stile all'altro, e non sa mescolare "em" con "sp" (l'app si chiudeva).
private val Testi = Typography(
    displayLarge = stile(56, true, 1.25),   // distanza alla svolta
    displayMedium = stile(44, true, 1.25),
    displaySmall = stile(36, true, 1.25),
    headlineLarge = stile(32, true, 1.25),  // titoli grandi
    headlineMedium = stile(26, true, 1.25),
    headlineSmall = stile(24, true, 1.25),
    titleLarge = stile(22, true),
    titleMedium = stile(18, true),
    titleSmall = stile(16, true),
    bodyLarge = stile(18),
    bodyMedium = stile(16),
    bodySmall = stile(14),
    labelLarge = stile(18, true),
    labelMedium = stile(16, true),
    labelSmall = stile(14, true),
)

@Composable
fun TemaMMaps(contenuto: @Composable () -> Unit) {
    // Di notte: sfondo nero e testi bianchi, ad alto contrasto.
    val colori = if (isSystemInDarkTheme()) darkColorScheme(
        primary = ArancioneScuro, onPrimary = Color.White,
        background = Color.Black, onBackground = Color.White,
        surface = Nero, onSurface = Color.White,
    ) else lightColorScheme(
        primary = ArancioneScuro, onPrimary = Color.White,
        background = Sfondo, onBackground = Nero,
        surface = Color.White, onSurface = Nero,
    )
    MaterialTheme(colorScheme = colori, typography = Testi, content = contenuto)
}

/** Pulsante principale: arancione scuro pieno, testo bianco 18 bold. Uno solo per schermata. */
@Composable
fun PulsantePrincipale(testo: String, modifier: Modifier = Modifier, attivo: Boolean = true, azione: () -> Unit) {
    Button(
        onClick = azione,
        enabled = attivo,
        modifier = modifier.fillMaxWidth().heightIn(min = 56.dp),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = ArancioneScuro, contentColor = Color.White),
    ) {
        Text(testo, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp))
    }
}

/** Pulsante secondario: bordo 2, testo 16 bold. */
@Composable
fun PulsanteSecondario(testo: String, modifier: Modifier = Modifier, attivo: Boolean = true, azione: () -> Unit) {
    OutlinedButton(
        onClick = azione,
        enabled = attivo,
        modifier = modifier.heightIn(min = 56.dp),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(2.dp, MaterialTheme.colorScheme.onBackground),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onBackground),
    ) {
        Text(testo, style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp), maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp))
    }
}

/** Il pulsante "Parti": grande, arancione scuro, con la freccia del navigatore. Fa partire la navigazione. */
@Composable
fun PulsanteParti(modifier: Modifier = Modifier, azione: () -> Unit) {
    Button(
        onClick = azione,
        modifier = modifier.fillMaxWidth().height(72.dp),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = ArancioneScuro, contentColor = Color.White),
    ) {
        androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(R.drawable.freccia_parti), contentDescription = null,
            tint = Color.White, modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(12.dp))
        Text("Parti", style = MaterialTheme.typography.labelLarge.copy(fontSize = 22.sp), maxLines = 1)
    }
}
