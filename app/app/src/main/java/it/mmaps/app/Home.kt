package it.mmaps.app

// MMaps – la schermata principale dell'app, dall'alto in basso:
//   1. Da (la mia posizione) e A (cerca via e civico): pronti appena apri l'app;
//   2. la mappa e i 3 percorsi (poche svolte, equilibrio, più corto), poi "Parti";
//   3. i percorsi recenti mandati dal sito;
//   4. in fondo, la voce del navigatore.

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style

/** Nomi delle vie e riferimenti arrivano dopo: chi sta navigando li riceve da qui. */
object Aggiornamenti {
    val percorso = MutableStateFlow<Percorso?>(null)
    /** Continua anche se cambi schermata. */
    val ambito = CoroutineScope(SupervisorJob() + Dispatchers.Main)
}

private fun tempoScritto(secondi: Int): String {
    val min = maxOf(1, Math.round(secondi / 60.0).toInt())
    return if (min < 60) "$min min" else "${min / 60} h ${min % 60} min"
}

private fun kmScritti(m: Int) = Frasi.metri(m.toDouble()).replace(" metri", " m").replace(" chilometri", " km")

@Composable
fun SchermataHome(apri: (String) -> Unit) {
    val ctx = LocalContext.current
    val ambito = rememberCoroutineScope()
    val focus = LocalFocusManager.current

    // --- Da / A ---
    var daTesto by remember { mutableStateOf("") }          // vuoto = la mia posizione
    var daLuogo by remember { mutableStateOf<LuogoTrovato?>(null) }
    var aTesto by remember { mutableStateOf("") }
    var aLuogo by remember { mutableStateOf<LuogoTrovato?>(null) }
    var campo by remember { mutableStateOf<String?>(null) }  // "da" o "a": dove stai scrivendo
    var suggerimenti by remember { mutableStateOf<List<LuogoTrovato>>(emptyList()) }
    var posizione by remember { mutableStateOf<List<Double>?>(null) }
    var preferiti by remember { mutableStateOf<List<Preferito>>(emptyList()) }
    var note by remember { mutableStateOf<List<Pair<List<Double>, String>>>(emptyList()) }

    // --- I 3 percorsi ---
    var alternative by remember { mutableStateOf<List<Alternativa>>(emptyList()) }
    var scelta by remember { mutableStateOf(0) }
    var arricchiti by remember { mutableStateOf<Map<Int, Percorso>>(emptyMap()) }
    var messaggio by remember { mutableStateOf<String?>(null) }
    var mappa by remember { mutableStateOf<Pair<MapLibreMap, Style>?>(null) }

    // --- Recenti e voce ---
    var recenti by remember { mutableStateOf<List<PercorsoBreve>?>(null) }
    var voce by remember { mutableStateOf(Voce.scelta(ctx)) }
    var provando by remember { mutableStateOf(false) }

    val chiediPermessi = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { esiti ->
        if (esiti[Manifest.permission.ACCESS_FINE_LOCATION] == true) ambito.launch { posizione = Ricerca.posizioneAttuale(ctx) }
    }
    // All'apertura: niente attese. Posizione, preferiti e recenti arrivano in sottofondo.
    LaunchedEffect(Unit) {
        val servono = buildList {
            if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
                add(Manifest.permission.ACCESS_FINE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (servono.isNotEmpty()) chiediPermessi.launch(servono.toTypedArray())
        else posizione = Ricerca.posizioneAttuale(ctx)
    }
    LaunchedEffect(Unit) { runCatching { preferiti = Database.preferiti() } }
    LaunchedEffect(Unit) { runCatching { note = Database.note().map { it.punto to it.testo } } }
    LaunchedEffect(Unit) {
        Notifiche.registraTelefono()
        recenti = runCatching { Database.percorsiRecenti() }.getOrElse {
            Archivio.locali(ctx).filter { !it.id.startsWith("telefono-") }
                .map { PercorsoBreve(it.id, it.nome, it.creato, it.svolte, it.lunghezza) }
        }
    }

    // Suggerimenti mentre scrivi (con una piccola pausa, per non chiedere a ogni lettera).
    val testoAttivo = if (campo == "da") daTesto else if (campo == "a") aTesto else ""
    LaunchedEffect(campo, testoAttivo) {
        if (campo == null || testoAttivo.isBlank()) { suggerimenti = emptyList(); return@LaunchedEffect }
        delay(300)
        suggerimenti = Ricerca.suggerisci(testoAttivo, preferiti)
    }

    // Calcola i 3 percorsi quando c'è l'arrivo.
    fun calcola() {
        val a = aLuogo ?: return
        ambito.launch {
            alternative = emptyList(); arricchiti = emptyMap(); scelta = 0
            val da = daLuogo?.punto ?: posizione ?: Ricerca.posizioneAttuale(ctx).also { posizione = it }
            if (da == null) { messaggio = "Non trovo la tua posizione. Scrivi da dove parti, nel campo \"Da\"."; return@launch }
            messaggio = "Calcolo i percorsi…"
            runCatching {
                Calcolo.alternative(ctx, Luogo(da, daLuogo?.nome ?: "La mia posizione"), Luogo(a.punto, a.nome))
            }.onSuccess { alternative = it; messaggio = null }
                .onFailure { messaggio = "Non riesco a calcolare il percorso. Controlla internet e riprova." }
        }
    }
    // Nomi delle vie e riferimenti per il percorso scelto (in sottofondo).
    LaunchedEffect(alternative, scelta) {
        val alt = alternative.getOrNull(scelta) ?: return@LaunchedEffect
        if (arricchiti.containsKey(scelta)) return@LaunchedEffect
        val n = scelta
        Aggiornamenti.ambito.launch {
            val ricco = runCatching { Calcolo.arricchisci(alt.percorso, note) }.getOrNull() ?: return@launch
            arricchiti = arricchiti + (n to ricco)
            // Se stai già navigando su questo percorso, le frasi si aggiornano.
            if (Archivio.carica(ctx, ricco.id) != null) { Archivio.salva(ctx, ricco); Aggiornamenti.percorso.value = ricco }
        }
    }
    LaunchedEffect(mappa, alternative, scelta) {
        val (m, s) = mappa ?: return@LaunchedEffect
        if (alternative.isEmpty()) return@LaunchedEffect
        Mappa.mostraAlternative(s, alternative.map { it.percorso }, scelta)
        Mappa.inquadra(m, alternative[scelta].percorso)
        if (posizione != null) runCatching { Mappa.mostraPosizione(ctx, m, s, segui = false) }
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState())
            .padding(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val bordo = Modifier.padding(horizontal = 16.dp)

        // 1. Da e A
        CampoRicerca(
            // Vuoto = parto da dove sono: lo scriviamo chiaro anche senza toccare il campo.
            etichetta = if (daTesto.isEmpty()) "Da: la mia posizione" else "Da", valore = daTesto, segnaposto = "La mia posizione",
            cambia = { daTesto = it; daLuogo = null }, attivo = { campo = "da" }, modifier = bordo,
        )
        if (campo == "da") Suggerimenti(suggerimenti, bordo) { l ->
            daLuogo = l; daTesto = l.nome; campo = null; suggerimenti = emptyList(); focus.clearFocus(); calcola()
        }
        CampoRicerca(
            etichetta = if (aTesto.isEmpty()) "A: dove vai?" else "A", valore = aTesto, segnaposto = "Via e civico",
            cambia = { aTesto = it; aLuogo = null }, attivo = { campo = "a" }, modifier = bordo,
        )
        if (campo == "a") Suggerimenti(suggerimenti, bordo) { l ->
            aLuogo = l; aTesto = l.nome; campo = null; suggerimenti = emptyList(); focus.clearFocus(); calcola()
        }
        messaggio?.let { Text(it, bordo, style = MaterialTheme.typography.bodyLarge) }

        // 2. Mappa e 3 percorsi
        if (alternative.isNotEmpty()) {
            VistaMappa(Modifier.fillMaxWidth().height(300.dp)) { m, s -> mappa = m to s }
            Column(bordo, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                alternative.forEachIndexed { i, alt ->
                    val p = alt.percorso
                    val scelto = i == scelta
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .border(if (scelto) 3.dp else 2.dp, if (scelto) Arancione else GrigioScuro, RoundedCornerShape(16.dp))
                            .clickable { scelta = i }.padding(16.dp),
                    ) {
                        Text(alt.titolo, style = MaterialTheme.typography.titleLarge)
                        Text("${p.svolte} svolte, ${kmScritti(p.lunghezza)}, ${tempoScritto(alt.tempo)} in bici",
                            style = MaterialTheme.typography.bodyLarge)
                    }
                }
                PulsantePrincipale("Parti") {
                    val alt = alternative[scelta]
                    // Si parte subito: se nomi e riferimenti non sono ancora arrivati, arrivano mentre pedali.
                    val p = arricchiti[scelta] ?: alt.percorso
                    Archivio.salva(ctx, p)
                    apri(p.id)
                }
                if (!arricchiti.containsKey(scelta)) {
                    Text("Cerco nomi delle vie e riferimenti…", style = MaterialTheme.typography.bodyMedium, color = GrigioScuro)
                }
            }
        }

        // 3. Percorsi recenti (dal sito)
        Text("Percorsi recenti", bordo.padding(top = 8.dp), style = MaterialTheme.typography.titleLarge)
        val elenco = recenti
        when {
            elenco == null -> Text("Cerco i percorsi…", bordo, style = MaterialTheme.typography.bodyLarge)
            elenco.isEmpty() -> Text("Nessun percorso dal sito.", bordo, style = MaterialTheme.typography.bodyLarge)
            else -> LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(elenco, key = { it.id }) { p ->
                    Column(
                        Modifier.width(200.dp).clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .border(2.dp, MaterialTheme.colorScheme.onBackground, RoundedCornerShape(16.dp))
                            .clickable { apri(p.id) }.padding(16.dp),
                    ) {
                        Text(p.nome, style = MaterialTheme.typography.titleMedium, maxLines = 2)
                        Text("${p.svolte} svolte, ${kmScritti(p.lunghezza)}", style = MaterialTheme.typography.bodyMedium, color = GrigioScuro)
                    }
                }
            }
        }

        // 4. In fondo: la voce del navigatore
        Spacer(Modifier.height(24.dp))
        HorizontalDivider(bordo)
        Column(bordo, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Voce navigatore", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Voce.VOCI.forEach { v ->
                    FilterChip(
                        selected = voce == v.id, onClick = { voce = v.id; Voce.scegli(ctx, v.id) },
                        label = { Text("${v.nome} (${v.descrizione})", style = MaterialTheme.typography.bodyLarge) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }
            PulsanteSecondario(if (provando) "Preparo la voce…" else "Prova", Modifier.fillMaxWidth(), attivo = !provando) {
                ambito.launch { provando = true; runCatching { Voce.prova(ctx) }; provando = false }
            }
            PulsanteSecondario("Esci", Modifier.fillMaxWidth()) { ambito.launch { Database.esci() } }
        }
    }
}

@Composable
private fun CampoRicerca(etichetta: String, valore: String, segnaposto: String, cambia: (String) -> Unit, attivo: () -> Unit, modifier: Modifier) {
    OutlinedTextField(
        value = valore, onValueChange = cambia, singleLine = true,
        label = { Text(etichetta) }, placeholder = { Text(segnaposto) },
        textStyle = MaterialTheme.typography.bodyLarge,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier.fillMaxWidth().heightIn(min = 56.dp).onFocusChanged { if (it.isFocused) attivo() },
    )
}

@Composable
private fun Suggerimenti(lista: List<LuogoTrovato>, modifier: Modifier, scegli: (LuogoTrovato) -> Unit) {
    if (lista.isEmpty()) return
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .border(2.dp, MaterialTheme.colorScheme.onBackground, RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface),
    ) {
        lista.forEach { l ->
            Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { scegli(l) }.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(l.titolo, style = MaterialTheme.typography.titleMedium)
                if (l.dettaglio.isNotBlank()) Text(l.dettaglio, style = MaterialTheme.typography.bodyMedium, color = GrigioScuro)
            }
        }
    }
}
