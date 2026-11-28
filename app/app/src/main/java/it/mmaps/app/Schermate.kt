package it.mmaps.app

// MMaps – le schermate dell'app: accesso, home con "Percorsi recenti", percorso e navigazione.

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import kotlin.math.cos
import kotlin.math.sin

// ---------------------------------------------------------------- Accesso

@Composable
fun SchermataAccesso() {
    val ambito = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var codice by remember { mutableStateOf("") }
    var mandata by remember { mutableStateOf(false) }
    var messaggio by remember { mutableStateOf<String?>(null) }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(24.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(Modifier.height(32.dp))
        Text("MMaps", style = MaterialTheme.typography.headlineLarge)
        Text("Meno svolte. Una strada più facile da ricordare.", style = MaterialTheme.typography.bodyMedium,
            color = GrigioScuro)
        Spacer(Modifier.height(16.dp))
        Text("Entra con la stessa email del sito.", style = MaterialTheme.typography.bodyLarge)
        CampoTesto(email, { email = it.trim() }, "La tua email", KeyboardType.Email)
        PulsantePrincipale("Mandami il link", attivo = email.contains("@")) {
            ambito.launch {
                messaggio = runCatching { Database.mandaLink(email) }.fold(
                    { mandata = true; "Ti ho mandato un'email. Aprila su questo telefono e tocca il link." },
                    { "Non riesco a mandare l'email. Riprova tra qualche minuto." })
            }
        }
        messaggio?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
        if (mandata) {
            Spacer(Modifier.height(8.dp))
            Text("Il link non apre l'app? Se nell'email c'è un codice di 6 cifre, scrivilo qui:",
                style = MaterialTheme.typography.bodyMedium, color = GrigioScuro)
            CampoTesto(codice, { codice = it.filter(Char::isDigit).take(6) }, "Codice", KeyboardType.Number)
            PulsanteSecondario("Entra", Modifier.fillMaxWidth(), attivo = codice.length == 6) {
                ambito.launch {
                    runCatching { Database.entraConCodice(email, codice) }
                        .onFailure { messaggio = "Il codice non va bene. Controllalo e riprova." }
                }
            }
        }
    }
}

@Composable
private fun CampoTesto(valore: String, cambia: (String) -> Unit, etichetta: String, tipo: KeyboardType) {
    OutlinedTextField(
        value = valore, onValueChange = cambia, singleLine = true,
        label = { Text(etichetta) },
        textStyle = MaterialTheme.typography.bodyLarge,
        keyboardOptions = KeyboardOptions(keyboardType = tipo),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
    )
}

// ---------------------------------------------------------------- Home

@Composable
fun SchermataHome(apri: (String) -> Unit) {
    val ctx = LocalContext.current
    val ambito = rememberCoroutineScope()
    var recenti by remember { mutableStateOf<List<PercorsoBreve>?>(null) }
    var errore by remember { mutableStateOf(false) }
    var voce by remember { mutableStateOf(Voce.scelta(ctx)) }
    var provando by remember { mutableStateOf(false) }
    val locali = remember { Archivio.locali(ctx) }

    // Permesso per le notifiche (Android 13 e più nuovi)
    val chiediNotifiche = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            chiediNotifiche.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        Notifiche.registraTelefono()
        runCatching { Database.percorsiRecenti() }
            .onSuccess { recenti = it }
            .onFailure { errore = true }
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("MMaps", style = MaterialTheme.typography.headlineLarge, modifier = Modifier.padding(horizontal = 24.dp))

        // Barra "Percorsi recenti", come Google Maps
        Text("Percorsi recenti", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp))
        val elenco: List<PercorsoBreve> = recenti
            ?: locali.map { PercorsoBreve(it.id, it.nome, it.creato, it.svolte, it.lunghezza) }
        if (recenti == null && !errore) {
            Text("Cerco i percorsi…", Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.bodyLarge)
        } else if (elenco.isEmpty()) {
            Text(if (errore) "Niente internet, e nessun percorso sul telefono." else
                "Nessun percorso. Preparalo sul sito e tocca \"Manda al telefono\".",
                Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.bodyLarge)
        } else {
            if (errore) Text("Niente internet: ecco i percorsi già sul telefono.",
                Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.bodyMedium, color = GrigioScuro)
            LazyRow(contentPadding = PaddingValues(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(elenco, key = { it.id }) { p ->
                    val giaQui = locali.any { it.id == p.id }
                    Column(
                        Modifier.width(220.dp).clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .border(2.dp, if (giaQui) Arancione else MaterialTheme.colorScheme.onBackground, RoundedCornerShape(16.dp))
                            .clickable { apri(p.id) }.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(p.nome, style = MaterialTheme.typography.titleMedium, maxLines = 2)
                        Text("${p.svolte} svolte, ${Frasi.metri(p.lunghezza.toDouble()).replace(" metri", " m").replace(" chilometri", " km")}",
                            style = MaterialTheme.typography.bodyMedium, color = GrigioScuro)
                        if (giaQui) Text("Sul telefono", style = MaterialTheme.typography.bodyMedium, color = ArancioneScuro)
                    }
                }
            }
        }

        // Voce del navigatore
        Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Voce navigatore", style = MaterialTheme.typography.titleLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Voce.VOCI.forEach { v ->
                    FilterChip(
                        selected = voce == v.id,
                        onClick = { voce = v.id; Voce.scegli(ctx, v.id) },
                        label = { Text("${v.nome} (${v.descrizione})", style = MaterialTheme.typography.bodyLarge) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }
            PulsanteSecondario(if (provando) "Preparo la voce…" else "Prova", Modifier.fillMaxWidth(), attivo = !provando) {
                ambito.launch { provando = true; runCatching { Voce.prova(ctx) }; provando = false }
            }
        }

        Spacer(Modifier.weight(1f))
        PulsanteSecondario("Esci", Modifier.padding(horizontal = 24.dp).fillMaxWidth()) {
            ambito.launch { Database.esci() }
        }
    }
}


// ---------------------------------------------------------------- Percorso e navigazione

@Composable
fun SchermataPercorso(id: String, indietro: () -> Unit) {
    val ctx = LocalContext.current
    val ambito = rememberCoroutineScope()
    var percorso by remember { mutableStateOf(Archivio.carica(ctx, id)) }
    var avanzamento by remember { mutableStateOf<Pair<String, Float>?>(null) }
    var mappaOffline by remember { mutableStateOf<Float?>(null) }
    var errore by remember { mutableStateOf<String?>(null) }
    var navigatore by remember { mutableStateOf<Navigatore?>(null) }
    var mappa by remember { mutableStateOf<Pair<MapLibreMap, Style>?>(null) }

    // Scarica il percorso e prepara le frasi (una volta sola).
    LaunchedEffect(id) {
        runCatching {
            val p = Archivio.scarica(ctx, id) { testo, parte -> avanzamento = testo to parte }
            percorso = p
            avanzamento = null
            Mappa.scaricaOffline(ctx, p, { mappaOffline = it }, { mappaOffline = 1f })
        }.onFailure {
            avanzamento = null
            errore = if (percorso == null) "Non riesco a scaricare il percorso. Controlla internet e riprova."
            else null
        }
    }
    // Disegna il percorso quando mappa e percorso sono pronti.
    LaunchedEffect(mappa, percorso) {
        val (m, s) = mappa ?: return@LaunchedEffect
        val p = percorso ?: return@LaunchedEffect
        if (s.getSource("percorso") == null) { Mappa.disegna(s, p); Mappa.inquadra(m, p) }
    }

    val chiediPosizione = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) percorso?.let { p -> navigatore = Navigatore(ctx, p).also { it.parti() } }
    }
    // Schermo sempre acceso durante la navigazione (fase 5).
    val attivita = ctx as? Activity
    DisposableEffect(navigatore) {
        if (navigatore != null) attivita?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { attivita?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    DisposableEffect(Unit) { onDispose { navigatore?.ferma() } }
    LaunchedEffect(navigatore, mappa) {
        val (m, s) = mappa ?: return@LaunchedEffect
        if (navigatore != null) Mappa.mostraPosizione(ctx, m, s, segui = true)
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        VistaMappa(Modifier.fillMaxWidth().weight(1f)) { m, s -> mappa = m to s }

        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val p = percorso
            when {
                errore != null -> Text(errore!!, style = MaterialTheme.typography.bodyLarge)
                avanzamento != null -> {
                    // Copiamo i valori adesso: la barra li rilegge dopo, quando "avanzamento" può essere già vuoto.
                    val (testo, parte) = avanzamento!!
                    Text(testo, style = MaterialTheme.typography.bodyLarge)
                    LinearProgressIndicator(progress = { parte }, Modifier.fillMaxWidth(), color = Arancione)
                }
                p != null && navigatore != null -> PannelloGuida(p, navigatore!!)
                p != null -> {
                    Text(p.nome, style = MaterialTheme.typography.headlineMedium)
                    Text("${p.svolte} svolte, ${Frasi.metri(p.lunghezza.toDouble())}", style = MaterialTheme.typography.bodyLarge)
                    mappaOffline?.let {
                        Text(if (it >= 1f) "Mappa salvata: funziona anche senza internet."
                            else "Salvo la mappa per usarla senza internet: ${(it * 100).toInt()}%",
                            style = MaterialTheme.typography.bodyMedium, color = GrigioScuro)
                    }
                }
            }
            if (p != null && avanzamento == null) {
                if (navigatore == null) {
                    PulsantePrincipale("Parti") {
                        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                            navigatore = Navigatore(ctx, p).also { it.parti() }
                        } else chiediPosizione.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                    }
                    PulsanteSecondario("Indietro", Modifier.fillMaxWidth()) { indietro() }
                } else {
                    PulsanteSecondario("Ferma", Modifier.fillMaxWidth()) {
                        navigatore?.ferma(); navigatore = null
                    }
                }
            } else if (errore != null) {
                PulsanteSecondario("Indietro", Modifier.fillMaxWidth()) { indietro() }
            }
        }
    }
}

/** Lo schermo di guida: freccia enorme, distanza, cosa fare e il riferimento. Niente altro. */
@Composable
private fun PannelloGuida(p: Percorso, nav: Navigatore) {
    val stato by nav.stato.collectAsState()
    if (!stato.gpsTrovato) {
        Text("Cerco il GPS… Stai all'aperto.", style = MaterialTheme.typography.headlineMedium)
        return
    }
    if (stato.fuoriPercorso) {
        Text("Sei fuori dal percorso.", style = MaterialTheme.typography.headlineMedium)
        Text("Torna sulla strada arancione.", style = MaterialTheme.typography.bodyLarge)
        return
    }
    val i = stato.prossima
    if (i == null) {
        Text("Quasi arrivato.", style = MaterialTheme.typography.headlineMedium)
        return
    }
    val s = p.dati.svolte[i]
    val viaPrima = if (i == 0) p.dati.viaPartenza else p.dati.svolte.subList(0, i).lastOrNull { it.via != null }?.via
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Freccia(s.angolo, s.rotonda, Modifier.size(96.dp))
        Text(Frasi.metri(stato.distanzaSvolta ?: 0.0).replace(" metri", " m").replace(" chilometri", " km"),
            style = MaterialTheme.typography.displayLarge)
    }
    Text(Frasi.azione(s, viaPrima).replaceFirstChar { it.uppercase() } + ".", style = MaterialTheme.typography.headlineMedium)
    Frasi.riferimento(s)?.let { Text(it.replaceFirstChar { c -> c.uppercase() } + ".", style = MaterialTheme.typography.titleLarge) }
}

/** La freccia della svolta: parte dal basso, va su, poi piega (come sul sito). */
@Composable
fun Freccia(angolo: Double?, rotonda: Boolean, modifier: Modifier) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val tratto = Stroke(width = w * 0.11f, cap = StrokeCap.Round)
        if (rotonda || angolo == null) {
            drawCircle(Arancione, radius = w * 0.2f, center = Offset(w / 2, h * 0.42f), style = tratto)
            drawLine(Arancione, Offset(w / 2, h * 0.92f), Offset(w / 2, h * 0.62f), strokeWidth = w * 0.11f, cap = StrokeCap.Round)
            return@Canvas
        }
        val a = Math.toRadians(angolo.coerceIn(-170.0, 170.0))
        val sx = w / 2; val sy = h * 0.52f; val lung = w * 0.33f
        val tx = sx + (sin(a) * lung).toFloat(); val ty = sy - (cos(a) * lung).toFloat()
        val linea = Path().apply { moveTo(sx, h * 0.92f); lineTo(sx, sy); lineTo(tx, ty) }
        drawPath(linea, Arancione, style = tratto)
        val dx = sin(a).toFloat(); val dy = -cos(a).toFloat()
        val px = -dy; val py = dx; val pu = w * 0.15f
        val punta = Path().apply {
            moveTo(tx + dx * pu, ty + dy * pu)
            lineTo(tx + px * pu, ty + py * pu)
            lineTo(tx - px * pu, ty - py * pu)
            close()
        }
        drawPath(punta, Arancione)
    }
}
