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
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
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

// La schermata principale (Da / A, i 3 percorsi, recenti, voce) è in Home.kt.

// ---------------------------------------------------------------- Percorso e navigazione

@Composable
fun SchermataPercorso(id: String, indietro: () -> Unit) {
    val ctx = LocalContext.current
    val ambito = rememberCoroutineScope()
    var percorso by remember { mutableStateOf(Archivio.carica(ctx, id)) }
    var avanzamento by remember { mutableStateOf<Pair<String, Float>?>(null) }
    var mappaOffline by remember { mutableStateOf<Float?>(null) }
    var errore by remember { mutableStateOf<String?>(null) }
    // Il navigatore vive fuori dalla schermata (Guida): continua anche con lo schermo spento.
    val navAcceso by Guida.attivo.collectAsState()
    val navigatore = navAcceso?.takeIf { Guida.idAperto == id }
    val attivita = ctx as? Activity
    fun parti(p: Percorso) {
        attivita?.let { Guida.chiediBatteria(it) }
        Guida.parti(ctx, id, p)
    }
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
        val prima = runCatching { s.getSource("percorso") == null }.getOrDefault(false)
        runCatching { Mappa.ridisegna(s, p) }.onFailure { android.util.Log.w("MMaps", "disegno: ${it.message}"); return@LaunchedEffect }
        // In navigazione la mappa segue il GPS: non la spostiamo a mano.
        if (prima && navigatore == null) Mappa.inquadra(m, p)
    }

    val chiediPosizione = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) percorso?.let { p -> parti(p) }
    }
    // Schermo acceso mentre guardi la navigazione (se lo spegni, la voce continua lo stesso).
    DisposableEffect(navigatore) {
        if (navigatore != null) attivita?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { attivita?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    // "Indietro" durante la navigazione: la ferma e torna alla lista.
    androidx.activity.compose.BackHandler(enabled = navigatore != null) { Guida.ferma(ctx); indietro() }
    // Hai toccato "Vai" nella schermata principale: la navigazione comincia subito.
    LaunchedEffect(percorso) {
        val p = percorso ?: return@LaunchedEffect
        if (navigatore == null && Aggiornamenti.partiSubito == id &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            Aggiornamenti.partiSubito = null
            parti(p)
        }
    }
    // Strada sbagliata: il navigatore ha trovato un percorso nuovo. La mappa lo disegna.
    LaunchedEffect(navigatore) {
        navigatore?.percorsoAttuale?.collect { nuovo -> if (nuovo.id != percorso?.id) percorso = nuovo }
    }
    // Nomi delle vie e riferimenti arrivati mentre stai già pedalando.
    val aggiornato by Aggiornamenti.percorso.collectAsState()
    LaunchedEffect(aggiornato) {
        val nuovo = aggiornato ?: return@LaunchedEffect
        if (nuovo.id == id) { percorso = nuovo; navigatore?.aggiorna(nuovo) }
    }

    // Percorso arrivato dal sito: aggiungiamo le vie da attraversare e i riferimenti lungo i rettilinei.
    // (I percorsi fatti sul telefono li completa già la schermata principale.)
    LaunchedEffect(percorso?.id) {
        val p = percorso ?: return@LaunchedEffect
        // Già fatto (anche i percorsi del telefono, se calcolati con questa versione dell'app): niente da fare.
        if (p.dati.lungoAggiornato) return@LaunchedEffect
        val completo = runCatching { Calcolo.completaLungo(p) }.getOrNull()?.dati ?: return@LaunchedEffect
        if (!completo.lungoAggiornato) return@LaunchedEffect
        val lungo = completo.lungo
        // Aggiungiamo solo "lungo" all'ultima versione salvata, senza perdere niente.
        val ultimo = Archivio.carica(ctx, p.id)
        if (ultimo != null && !ultimo.dati.lungoAggiornato) Archivio.salva(ctx, ultimo.copy(dati = ultimo.dati.copy(lungo = lungo, lungoVersione = LUNGO_VERSIONE)))
        val attuale = percorso
        if (attuale?.id == p.id && !attuale.dati.lungoAggiornato) {
            val nuovo = attuale.copy(dati = attuale.dati.copy(lungo = lungo, lungoVersione = LUNGO_VERSIONE))
            percorso = nuovo; navigatore?.aggiorna(nuovo)
        }
    }

    // Sei arrivato: l'omino che salta, poi "Fine" ti riporta alla schermata iniziale.
    val statoNav by (navigatore?.stato ?: remember { kotlinx.coroutines.flow.MutableStateFlow(StatoNavigazione()) }).collectAsState()
    if (statoNav.arrivato && navigatore != null) {
        val p = percorso
        SchermataArrivo(
            aPiedi = navigatore!!.aPiediAttivo,
            nome = p?.nome,
            dettagli = p?.let { "${Frasi.metri(it.lunghezza.toDouble())}, ${it.svolte} svolte" },
        ) { Guida.ferma(ctx); indietro() }
        return
    }

    LaunchedEffect(navigatore, mappa) {
        val (m, s) = mappa ?: return@LaunchedEffect
        val nav = navigatore ?: return@LaunchedEffect
        runCatching { Mappa.mostraPosizione(ctx, m, s, segui = true, gpsDelNavigatore = true) }
            .onFailure { android.util.Log.w("MMaps", "freccia sulla mappa: ${it.message}") }
        // Ogni nuova posizione del GPS sposta freccia e mappa.
        launch { nav.posizione.collect { pos -> if (pos != null) Mappa.posizione(m, pos) } }
        // Lo zoom si sistema con la distanza dalla prossima svolta.
        launch { nav.stato.collect { st -> Mappa.zoomPerSvolta(m, st.distanzaSvolta) } }
        // Se la mappa non ti segue più e non la tocchi da 5 secondi, torna da sola a seguirti.
        while (true) { kotlinx.coroutines.delay(1000); Mappa.riprendi(m) }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Box(Modifier.fillMaxWidth().weight(1f)) {
            VistaMappa(Modifier.fillMaxSize(), persa = { mappa = null }) { m, s -> mappa = m to s }
            // In navigazione: un tocco e la mappa torna a seguirti.
            if (navigatore != null) {
                Box(
                    Modifier.align(Alignment.BottomEnd).padding(16.dp).size(56.dp).clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.background).border(2.dp, MaterialTheme.colorScheme.onBackground, RoundedCornerShape(16.dp))
                        .clickable { mappa?.first?.let { Mappa.centra(it) } },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(androidx.compose.ui.res.painterResource(R.drawable.gps), contentDescription = "Centra la mappa su di me",
                        tint = Arancione, modifier = Modifier.size(28.dp))
                }
            }
        }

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
                    PulsanteParti {
                        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                            parti(p)
                        } else chiediPosizione.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                    }
                    PulsanteSecondario("Indietro", Modifier.fillMaxWidth()) { indietro() }
                } else {
                    PulsanteSecondario("Ferma", Modifier.fillMaxWidth()) {
                        Guida.ferma(ctx)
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
    // Il percorso che il navigatore sta seguendo adesso (può essere cambiato se hai preso un'altra strada).
    val attuale by nav.percorsoAttuale.collectAsState()
    val i = stato.prossima
    val s = i?.let { attuale.dati.svolte.getOrNull(it) }
    if (i == null || s == null) {
        Text("Quasi arrivato.", style = MaterialTheme.typography.headlineMedium)
        return
    }
    val viaPrima = if (i == 0) attuale.dati.viaPartenza else attuale.dati.svolte.subList(0, i).lastOrNull { it.via != null }?.via
    // La distanza scende a scatti di 10 metri e non torna indietro per i piccoli salti del GPS:
    // così, guardandola, senti che ti stai avvicinando.
    var mostrata by remember(attuale.id, i) { mutableDoubleStateOf(Double.MAX_VALUE) }
    val adesso = (Math.round((stato.distanzaSvolta ?: 0.0) / 10) * 10).toDouble()
    if (adesso < mostrata || adesso > mostrata + 30) mostrata = adesso
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Freccia(s.angolo, s.rotonda, Modifier.size(96.dp))
        Text(Frasi.metri(mostrata).replace(" metri", " m").replace(" chilometri", " km"),
            style = MaterialTheme.typography.displayLarge)
    }
    Text(Frasi.azione(s, viaPrima, Frasi.stradaGrande(attuale, s)).replaceFirstChar { it.uppercase() } + ".", style = MaterialTheme.typography.headlineMedium)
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

// ---------------------------------------------------------------- Finestrella sopra le altre app

/**
 * Mentre navighi e apri un'altra app, MMaps diventa una finestrella in un angolo (come i video di YouTube).
 * Dentro solo: la freccia della prossima svolta, la distanza e il riferimento. Un tocco e torni alla navigazione.
 */
@Composable
fun FinestrellaGuida(nav: Navigatore) {
    val stato by nav.stato.collectAsState()
    val p by nav.percorsoAttuale.collectAsState()
    val i = stato.prossima
    val s = i?.let { p.dati.svolte.getOrNull(it) }
    BoxWithConstraints(Modifier.fillMaxSize().background(Nero).padding(8.dp), contentAlignment = Alignment.Center) {
        val w = maxWidth
        val grande = androidx.compose.ui.text.TextStyle(fontFamily = Atkinson, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
            color = androidx.compose.ui.graphics.Color.White, fontSize = (w.value * 0.2f).coerceAtLeast(14f).sp, letterSpacing = 0.04.em)
        val piccolo = grande.copy(fontSize = (w.value * 0.11f).coerceAtLeast(11f).sp)
        when {
            stato.arrivato -> Text("Sei arrivato", style = piccolo, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            !stato.gpsTrovato -> Text("Cerco il GPS…", style = piccolo, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            stato.fuoriPercorso -> Text("Fuori percorso", style = piccolo, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            s == null -> Text("Quasi arrivato", style = piccolo, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            else -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Freccia(s.angolo, s.rotonda, Modifier.size(w * 0.55f))
                val metri = Frasi.metri((Math.round((stato.distanzaSvolta ?: 0.0) / 10) * 10).toDouble())
                    .replace(" metri", " m").replace(" chilometri", " km")
                Text(metri, style = grande, maxLines = 1)
                s.riferimento?.let { Text(it.frase, style = piccolo, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
            }
        }
    }
}
