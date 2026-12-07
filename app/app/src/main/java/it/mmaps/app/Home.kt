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
import androidx.compose.ui.Alignment
import io.github.jan.supabase.auth.auth
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextRange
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
    /** Il percorso per cui hai appena toccato "Parti": parte subito. Dai Percorsi recenti invece si apre fermo. */
    var partiSubito: String? = null
}

private fun tempoScritto(secondi: Int): String {
    val min = maxOf(1, Math.round(secondi / 60.0).toInt())
    return if (min < 60) "$min min" else "${min / 60} h ${min % 60} min"
}

private fun indirizzoDi(l: LuogoTrovato) =
    (if (l.dettaglio.isNotBlank() && l.dettaglio != "Preferito") "${l.titolo}, ${l.dettaglio}" else l.titolo).take(120)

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
    var viaScelta by remember { mutableStateOf<LuogoTrovato?>(null) } // via scelta, aspetta il civico
    var posizione by remember { mutableStateOf<List<Double>?>(null) }
    var preferiti by remember { mutableStateOf<List<Preferito>>(emptyList()) }
    var note by remember { mutableStateOf<List<Pair<List<Double>, String>>>(emptyList()) }

    // --- I 3 percorsi ---
    var alternative by remember { mutableStateOf<List<Alternativa>>(emptyList()) }
    var scelta by remember { mutableStateOf(0) }
    var arricchiti by remember { mutableStateOf<Map<Int, Percorso>>(emptyMap()) }
    var messaggio by remember { mutableStateOf<String?>(null) }
    var mappa by remember { mutableStateOf<Pair<MapLibreMap, Style>?>(null) }
    var scelte by remember { mutableStateOf(Scelte.carica(ctx)) }

    // --- Recenti e voce ---
    var recenti by remember { mutableStateOf<List<PercorsoBreve>?>(null) }
    var voce by remember { mutableStateOf(Voce.voluta(ctx)) }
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
    // Il nome della via dove sei, per il campo "Da" (dal GPS, in automatico).
    var nomeGps by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(posizione) { posizione?.let { p -> Ricerca.nomeDelPunto(p)?.let { nomeGps = it } } }
    LaunchedEffect(Unit) { runCatching { MappaMilano.preparaSeServe(ctx) } }
    val mappaMilano by MappaMilano.avanzamento.collectAsState()
    // Le voci piene di Serena e Ugo: una volta sola, col Wi-Fi, in sottofondo.
    LaunchedEffect(Unit) { Aggiornamenti.ambito.launch { runCatching { ScaricaVoci.preparaSeServe(ctx) } } }
    val voci by ScaricaVoci.stato.collectAsState()
    // Gli indirizzi salvati: si rileggono ogni volta che tocchi Da o A.
    var preferitiErrore by remember { mutableStateOf(false) }
    LaunchedEffect(campo) {
        runCatching { Database.preferiti() }
            .onSuccess { preferiti = it; preferitiErrore = false; Frasi.salvaNomiSalvati(ctx, it.map { p -> p.nome }) }
            .onFailure { android.util.Log.w("MMaps", "preferiti: ${it.message}"); preferitiErrore = true }
    }
    LaunchedEffect(Unit) { runCatching { note = Database.note().map { it.punto to it.testo } } }
    LaunchedEffect(Unit) {
        Notifiche.registraTelefono()
        recenti = caricaRecenti(ctx)
    }

    // Suggerimenti mentre scrivi (con una piccola pausa, per non chiedere a ogni lettera).
    val testoAttivo = if (campo == "da") daTesto else if (campo == "a") aTesto else ""
    LaunchedEffect(campo, testoAttivo, preferiti) {
        if (campo == null) { suggerimenti = emptyList(); return@LaunchedEffect }
        // Campo vuoto: subito i preferiti, senza aspettare.
        if (testoAttivo.isNotBlank()) delay(300)
        val trovati = Ricerca.suggerisci(testoAttivo, preferiti, viaScelta)
        // In "Da", a campo vuoto, la prima riga è "La mia posizione".
        suggerimenti = if (campo == "da" && testoAttivo.isBlank() && daLuogo != null)
            listOf(LuogoTrovato(emptyList(), "La mia posizione", "Parto da dove sono", "", ordine = -2)) + trovati else trovati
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
                Calcolo.alternative(ctx, Luogo(da, daLuogo?.nome ?: "La mia posizione"), Luogo(a.punto, a.nome), scelte)
            }.onSuccess { alternative = it; messaggio = null }
                .onFailure { messaggio = "Non riesco a calcolare il percorso. Controlla internet e riprova." }
        }
    }
    fun togliPreferito(l: LuogoTrovato) {
        val p = preferiti.firstOrNull { it.nome == l.nome && stessoPunto(it.punto, l.punto) } ?: return
        ambito.launch {
            runCatching { Database.togliPreferito(p.id) }.onSuccess {
                preferiti = preferiti - p
                suggerimenti = suggerimenti - l
            }.onFailure { messaggio = "Non riesco a togliere il preferito. Controlla internet." }
        }
    }

    /** Hai toccato un suggerimento. Se è una via, il campo resta aperto per il civico. */
    fun scegli(l: LuogoTrovato) {
        val daCampo = campo == "da"
        if (l.via) {
            viaScelta = l
            if (daCampo) { daTesto = l.nome + " "; daLuogo = null } else { aTesto = l.nome + " "; aLuogo = null }
            return
        }
        viaScelta = null
        if (l.ordine == -2) { daLuogo = null; daTesto = "" }
        else if (daCampo) { daLuogo = l; daTesto = l.nome } else { aLuogo = l; aTesto = l.nome }
        campo = null; suggerimenti = emptyList(); focus.clearFocus(); calcola()
    }
    /** Scrivi nel campo: se cancelli la via scelta, si ricomincia dalla via. */
    fun scrivi(testo: String) {
        if (viaScelta?.let { testo.startsWith(it.nome) } == false) viaScelta = null
        if (campo == "da") { daTesto = testo; daLuogo = null } else { aTesto = testo; aLuogo = null }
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
        // Se lo stile è vecchio (la mappa è stata rifatta), non si chiude l'app: aspetta quello nuovo.
        runCatching {
            Mappa.mostraAlternative(s, alternative.map { it.percorso }, scelta)
            Mappa.inquadra(m, alternative[scelta].percorso)
        }.onFailure { android.util.Log.w("MMaps", "mappa dei percorsi: ${it.message}") }
        if (posizione != null) runCatching { Mappa.mostraPosizione(ctx, m, s, segui = false) }
    }

    // Colori della schermata principale (versione "3B", scelta da Francesco il 7/12/2026):
    // sfondo bianco sporco molto chiaro, Da e A ognuno nel suo riquadro grigio chiaro, linee grigie sottili.
    val notte = androidx.compose.foundation.isSystemInDarkTheme()
    val sfondoHome = if (notte) MaterialTheme.colorScheme.background else Color(0xFFFCFCFA)
    val riquadro = if (notte) Color(0xFF1C1F24) else Color(0xFFF0F0EB)
    val linea = if (notte) Color(0xFF3A3F47) else Color(0xFFC9CBC5)
    Column(
        Modifier.fillMaxSize().background(sfondoHome).verticalScroll(rememberScrollState())
            .padding(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val bordo = Modifier.padding(horizontal = 16.dp)
        // Un riquadro grigio: tiene insieme un campo (Da o A) e le sue scritte piccole.
        val inRiquadro = bordo.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(riquadro).padding(12.dp)
        val dentro = Modifier
        @Composable fun Linea() = HorizontalDivider(bordo, thickness = 1.5.dp, color = linea)

        // Il nome dell'app, in alto
        Column(bordo) {
            Text("MMaps", style = MaterialTheme.typography.titleLarge, color = ArancioneScuro)
            Text("Meno svolte. Una strada più facile da ricordare.", style = MaterialTheme.typography.bodyMedium, color = GrigioScuro)
        }

        fun daPreferito(p: Preferito) = LuogoTrovato(p.punto, p.nome, p.indirizzo ?: "Preferito", p.nome)
        // 1. Da e A, ognuno nel suo riquadro
        Column(inRiquadro, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CampoRicerca(
            // Vuoto = parto da dove sono: si vede subito la via presa dal GPS.
            titolo = "Da", valore = daTesto, segnaposto = nomeGps ?: "La mia posizione", segnapostoForte = true,
            icona = R.drawable.gps, sotto = if (daTesto.isEmpty()) "La mia posizione, dal GPS" else null,
            cambia = { scrivi(it) }, attivo = { if (campo != "da") viaScelta = null; campo = "da" }, modifier = dentro,
        )
        if (campo == "da") Tendina(suggerimenti, viaScelta != null, if (testoAttivo.isBlank()) (if (preferitiErrore) "Non riesco a leggere i tuoi indirizzi salvati. Controlla internet." else "Nessun indirizzo salvato. Per salvarne uno tocca \"+ Salva questo indirizzo\".") else null, dentro, ::scegli) { p -> togliPreferito(p) }
        ZonaPreferiti(
            preferiti, senzaPunto = "Non trovo la tua posizione. Prima scrivi da dove parti.",
            // Campo vuoto = la mia posizione: si può salvare anche quella (per esempio "Casa").
            daSalvare = {
                daLuogo?.let { it.punto to indirizzoDi(it) }
                    ?: (posizione ?: Ricerca.posizioneAttuale(ctx))?.let { it to Ricerca.nomeDelPunto(it) }
            },
            usa = { p -> daLuogo = daPreferito(p); daTesto = p.nome; campo = null; focus.clearFocus(); calcola() },
            cambiati = { preferiti = it }, modifier = dentro,
            miaPosizione = { daLuogo = null; daTesto = ""; campo = null; focus.clearFocus(); calcola() },
        )
        }
        Column(inRiquadro, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CampoRicerca(
            titolo = "A", valore = aTesto, segnaposto = "Dove vai?",
            cambia = { scrivi(it) }, attivo = { if (campo != "a") viaScelta = null; campo = "a" }, modifier = dentro,
        )
        if (campo == "a") Tendina(suggerimenti, viaScelta != null, if (testoAttivo.isBlank()) (if (preferitiErrore) "Non riesco a leggere i tuoi indirizzi salvati. Controlla internet." else "Nessun indirizzo salvato. Per salvarne uno tocca \"+ Salva questo indirizzo\".") else null, dentro, ::scegli) { p -> togliPreferito(p) }
        ZonaPreferiti(
            preferiti, senzaPunto = "Prima scegli dove vai: scrivi la via nel campo \"A\".",
            daSalvare = { aLuogo?.let { it.punto to indirizzoDi(it) } },
            usa = { p -> aLuogo = daPreferito(p); aTesto = p.nome; campo = null; focus.clearFocus(); calcola() },
            cambiati = { preferiti = it }, modifier = dentro,
        )
        }
        // Le scelte del percorso, come sul sito. Cambiarle ricalcola i percorsi.
        // "Parti": sempre in vista. Fa partire subito il navigatore sul percorso scelto.
        PulsanteParti(bordo) {
            val alt = alternative.getOrNull(scelta)
            if (alt == null) {
                messaggio = if (aLuogo == null) "Prima scegli dove vai, nel campo \"A\"." else "Aspetta: sto calcolando i percorsi."
                return@PulsanteParti
            }
            // Si parte subito: se nomi e riferimenti non sono ancora arrivati, arrivano mentre pedali.
            val p = arricchiti[scelta] ?: alt.percorso
            Archivio.salva(ctx, p)
            Aggiornamenti.partiSubito = p.id
            apri(p.id)
        }
        messaggio?.let { Text(it, bordo, style = MaterialTheme.typography.bodyLarge) }
        PannelloScelte(scelte, bordo) { nuove -> scelte = nuove; nuove.salva(ctx); if (aLuogo != null) calcola() }

        // 2. Mappa e 3 percorsi
        if (alternative.isNotEmpty()) {
            VistaMappa(Modifier.fillMaxWidth().height(300.dp), persa = { mappa = null }) { m, s -> mappa = m to s }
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
                        Text("${p.svolte} svolte, ${kmScritti(p.lunghezza)}, ${tempoScritto(alt.tempo)} ${if (scelte.aPiedi) "a piedi" else "in bici"}",
                            style = MaterialTheme.typography.bodyLarge)
                    }
                }
                if (alternative.size < 3) Text(
                    if (alternative.size == 1) "Le altre strade erano uguali a questa." else "La terza strada era uguale a una di queste.",
                    style = MaterialTheme.typography.bodyMedium, color = GrigioScuro)
                if (!arricchiti.containsKey(scelta)) {
                    Text("Cerco nomi delle vie e riferimenti…", style = MaterialTheme.typography.bodyMedium, color = GrigioScuro)
                }
            }
        }

        // 3. Percorsi recenti (dal sito)
        // Le mie note: punti miei sulla mappa ("Agenzia tal dei tali"), usati come riferimenti.
        var mappaNote by remember { mutableStateOf(false) }
        Linea()
        PulsanteSecondario("Le mie note", bordo.fillMaxWidth()) { mappaNote = true }
        if (mappaNote) androidx.compose.ui.window.Dialog(
            onDismissRequest = { mappaNote = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        ) {
            SchermataNote(posizione) { mappaNote = false; ambito.launch { runCatching { note = Database.note().map { it.punto to it.testo } } } }
        }

        Linea()
        TendinaRecenti(recenti, apri, bordo) { recenti = it }

        // 4. In fondo, piccolo: le impostazioni (voce, profilo, esci). In bici non si toccano per sbaglio.
        var impostazioni by remember { mutableStateOf(false) }
        Linea()
        Text("Impostazioni", bordo.heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp))
            .clickable { impostazioni = true }.padding(vertical = 12.dp),
            style = MaterialTheme.typography.bodyLarge, color = GrigioScuro)
        if (impostazioni) androidx.compose.ui.window.Dialog(
            onDismissRequest = { impostazioni = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        ) {
            PannelloImpostazioni(voce, { voce = it }, voci, mappaMilano, provando, { provando = it }) { impostazioni = false }
        }
    }
}

/**
 * Un campo grande (Da o A): titolo piccolo sopra, bordo nero spesso, testo grande.
 * segnapostoForte: il testo grigio diventa nero (per la via presa dal GPS).
 */
@Composable
private fun CampoRicerca(
    titolo: String, valore: String, segnaposto: String, cambia: (String) -> Unit, attivo: () -> Unit, modifier: Modifier,
    segnapostoForte: Boolean = false, icona: Int? = null, sotto: String? = null,
) {
    // Quando l'app scrive nel campo (per esempio "Via Roma "), il cursore va in fondo, pronto per il civico.
    var campo by remember { mutableStateOf(TextFieldValue(valore)) }
    if (campo.text != valore) campo = TextFieldValue(valore, TextRange(valore.length))
    var acceso by remember { mutableStateOf(false) } // il campo in cui stai scrivendo ha il bordo arancione
    Column(modifier.fillMaxWidth()) {
        Text(titolo, Modifier.padding(start = 4.dp, bottom = 2.dp), style = MaterialTheme.typography.titleMedium, color = GrigioScuro)
        OutlinedTextField(
            value = campo, onValueChange = { campo = it; if (it.text != valore) cambia(it.text) }, singleLine = true,
            placeholder = {
                Text(segnaposto, style = MaterialTheme.typography.titleLarge, maxLines = 1,
                    color = if (segnapostoForte) MaterialTheme.colorScheme.onBackground else GrigioScuro)
            },
            leadingIcon = icona?.let { { Icon(painterResource(it), contentDescription = null, tint = Arancione) } },
            textStyle = MaterialTheme.typography.titleLarge,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            shape = RoundedCornerShape(16.dp),
            colors = OutlinedTextFieldDefaults.colors(
                unfocusedBorderColor = Color.Transparent, focusedBorderColor = Color.Transparent,
                unfocusedContainerColor = MaterialTheme.colorScheme.surface, focusedContainerColor = MaterialTheme.colorScheme.surface,
            ),
            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp)
                .border(2.dp, if (acceso) ArancioneScuro else MaterialTheme.colorScheme.onBackground, RoundedCornerShape(16.dp))
                .onFocusChanged { acceso = it.isFocused; if (it.isFocused) attivo() }.mostraTastiera(),
        )
        sotto?.let { Text(it, Modifier.padding(start = 4.dp, top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = GrigioScuro) }
    }
}

/**
 * Sotto Da e sotto A, in piccolo e in grigio (secondo piano):
 * "Indirizzi salvati" apre un menu grigio chiaro con i tuoi indirizzi; "+ Salva" salva quello del campo.
 * daSalvare() dà il punto da salvare con il suo indirizzo, oppure null se non c'è ancora.
 */
@Composable
private fun ZonaPreferiti(
    preferiti: List<Preferito>,
    senzaPunto: String,
    daSalvare: suspend () -> Pair<List<Double>, String?>?,
    usa: (Preferito) -> Unit,
    cambiati: (List<Preferito>) -> Unit,
    modifier: Modifier,
    miaPosizione: (() -> Unit)? = null,
) {
    val ambito = rememberCoroutineScope()
    var aperto by remember { mutableStateOf(false) }
    var scrivendo by remember { mutableStateOf<Pair<List<Double>, String?>?>(null) }
    var nome by remember { mutableStateOf("") }
    var aiuto by remember { mutableStateOf<String?>(null) }
    var lavoro by remember { mutableStateOf(false) }
    val grigioChiaro = if (androidx.compose.foundation.isSystemInDarkTheme()) Color(0xFF2A2E35) else GrigioChiaro

    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // Una riga piccola e grigia: le due azioni di secondo livello.
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (aperto) "Indirizzi salvati ▴" else "Indirizzi salvati ▾",
                Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).clickable { aperto = !aperto }
                    .padding(horizontal = 4.dp, vertical = 12.dp),
                style = MaterialTheme.typography.bodyLarge, color = GrigioScuro)
            Text("+ Salva",
                Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).clickable(enabled = !lavoro) {
                    ambito.launch {
                        lavoro = true
                        val p = daSalvare()
                        lavoro = false
                        when {
                            p == null -> aiuto = senzaPunto
                            preferiti.any { stessoPunto(it.punto, p.first) } ->
                                aiuto = "È già tra gli indirizzi salvati: \"${preferiti.first { stessoPunto(it.punto, p.first) }.nome}\"."
                            else -> { aiuto = null; nome = ""; aperto = false; scrivendo = p }
                        }
                    }
                }.padding(horizontal = 4.dp, vertical = 12.dp),
                style = MaterialTheme.typography.bodyLarge, color = GrigioScuro)
        }

        // Il menu dei salvati: grigio chiaro; oltre 10 indirizzi si scorre dentro.
        if (aperto) Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(grigioChiaro)
                .heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
        ) {
            miaPosizione?.let { tocca ->
                Text("La mia posizione", Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { aperto = false; tocca() }
                    .padding(horizontal = 16.dp, vertical = 12.dp), style = MaterialTheme.typography.bodyLarge)
            }
            if (preferiti.isEmpty()) Text("Nessun indirizzo salvato. Scegli un indirizzo e tocca \"+ Salva\".",
                Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, color = GrigioScuro)
            preferiti.forEach { p ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).heightIn(min = 48.dp).clickable { aperto = false; usa(p) }
                        .padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text(p.nome, style = MaterialTheme.typography.bodyLarge)
                        p.indirizzo?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = GrigioScuro, maxLines = 1) }
                    }
                    Text("×", Modifier.heightIn(min = 48.dp).clickable {
                        ambito.launch {
                            runCatching { Database.togliPreferito(p.id) }
                                .onSuccess { cambiati(preferiti - p) }
                                .onFailure { aiuto = "Non riesco a togliere l'indirizzo. Controlla internet." }
                        }
                    }.padding(horizontal = 20.dp, vertical = 12.dp), style = MaterialTheme.typography.titleLarge, color = GrigioScuro)
                }
            }
        }

        val punto = scrivendo
        if (punto != null) {
            // Il cursore va subito sul nome, con la tastiera aperta.
            val fuoco = remember { androidx.compose.ui.focus.FocusRequester() }
            LaunchedEffect(Unit) { runCatching { fuoco.requestFocus() } }
            OutlinedTextField(
                value = nome, onValueChange = { nome = it.take(20) }, singleLine = true,
                label = { Text("Nome, per esempio Casa") },
                textStyle = MaterialTheme.typography.bodyLarge, shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRequester(fuoco).mostraTastiera(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PulsanteSecondario("Salva", Modifier.weight(1f), attivo = nome.isNotBlank() && !lavoro) {
                    ambito.launch {
                        lavoro = true
                        runCatching { Database.aggiungiPreferito(nome.trim(), punto.first, punto.second) }
                            .onSuccess { nuovo ->
                                cambiati(preferiti.filter { !it.nome.equals(nuovo.nome, true) } + nuovo)
                                scrivendo = null
                                usa(nuovo)
                            }
                            .onFailure { aiuto = "Non riesco a salvare l'indirizzo. Controlla internet e riprova." }
                        lavoro = false
                    }
                }
                PulsanteSecondario("Annulla", Modifier.weight(1f)) { scrivendo = null }
            }
        }
        aiuto?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium)
            LaunchedEffect(it) { delay(6000); aiuto = null }
        }
    }
}

private fun stessoPunto(a: List<Double>, b: List<Double>) =
    kotlin.math.abs(a[0] - b[0]) < 1e-5 && kotlin.math.abs(a[1] - b[1]) < 1e-5

/** Bici o A piedi, cursore delle svolte, parchi, ciclabili. */
/** Il pannello "Impostazioni": voce, mappa, profilo, esci, elimina utente. */
@Composable
private fun PannelloImpostazioni(
    voce: String, cambiaVoce: (String) -> Unit, voci: Map<String, Float?>, mappaMilano: Float?,
    provando: Boolean, cambiaProvando: (Boolean) -> Unit, chiudi: () -> Unit,
) {
    val ctx = LocalContext.current
    val ambito = rememberCoroutineScope()
    var conferma by remember { mutableStateOf(false) }
    var errore by remember { mutableStateOf<String?>(null) }
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()
            .verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Impostazioni", style = MaterialTheme.typography.headlineSmall)

        Text("Voce navigatore", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Voce.VOCI.forEach { v ->
                FilterChip(
                    selected = voce == v.id, onClick = { cambiaVoce(v.id); Voce.scegli(ctx, v.id) },
                    label = { Text("${v.nome} (${v.descrizione})", style = MaterialTheme.typography.bodyLarge) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
        Voce.VOCI.forEach { v ->
            val s = voci[v.id]
            if (s != 1f) Text(
                when {
                    s != null -> "${v.nome}: la scarico, ${(s * 100).toInt()}%."
                    v.id == "serena" -> "Serena: per ora la versione leggera. Quella piena la scarico col Wi-Fi."
                    else -> "Ugo: lo scarico quando sei sul Wi-Fi. Fino ad allora parla Serena."
                },
                style = MaterialTheme.typography.bodyMedium, color = GrigioScuro,
            )
        }
        PulsanteSecondario(if (provando) "Preparo la voce…" else "Prova", Modifier.fillMaxWidth(), attivo = !provando) {
            ambito.launch { cambiaProvando(true); runCatching { Voce.prova(ctx) }; cambiaProvando(false) }
        }
        Text(
            when (mappaMilano) {
                null -> "Mappa di Milano: la scarico quando sei sul Wi-Fi."
                1f -> "Mappa di Milano: sul telefono, funziona anche senza internet."
                else -> "Mappa di Milano: la scarico, ${(mappaMilano * 100).toInt()}%."
            },
            style = MaterialTheme.typography.bodyMedium, color = GrigioScuro,
        )

        Text("Profilo", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
        Text(Database.client.auth.currentUserOrNull()?.email ?: "", style = MaterialTheme.typography.bodyLarge)
        PulsanteSecondario("Esci", Modifier.fillMaxWidth()) { ambito.launch { chiudi(); Database.esci() } }
        PulsanteSecondario("Elimina utente", Modifier.fillMaxWidth()) { conferma = true }
        errore?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }

        PulsantePrincipale("Chiudi", Modifier.fillMaxWidth().padding(top = 16.dp)) { chiudi() }
    }
    if (conferma) AlertDialog(
        onDismissRequest = { conferma = false },
        title = { Text("Eliminare l'utente?") },
        text = { Text("Cancello il tuo account e tutti i tuoi dati: percorsi, preferiti e note. Non si può tornare indietro.") },
        confirmButton = {
            TextButton({
                conferma = false
                ambito.launch {
                    runCatching { Database.eliminaUtente(ctx) }
                        .onSuccess { chiudi() }
                        .onFailure { errore = "Non riesco a eliminare l'utente. Controlla internet e riprova." }
                }
            }) { Text("Elimina") }
        },
        dismissButton = { TextButton({ conferma = false }) { Text("Annulla") } },
    )
}

@Composable
private fun PannelloScelte(sc: Scelte, modifier: Modifier, cambia: (Scelte) -> Unit) {
    var cursore by remember(sc.cursore) { mutableStateOf(sc.cursore.toFloat()) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(false to "Bici", true to "A piedi").forEach { (piedi, nome) ->
                val scelto = sc.aPiedi == piedi
                Box(
                    Modifier.weight(1f).heightIn(min = 56.dp).clip(RoundedCornerShape(16.dp))
                        .background(if (scelto) ArancioneScuro else MaterialTheme.colorScheme.background)
                        .border(2.dp, if (scelto) ArancioneScuro else MaterialTheme.colorScheme.onBackground, RoundedCornerShape(16.dp))
                        .clickable { if (!scelto) cambia(sc.copy(aPiedi = piedi)) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(nome, style = MaterialTheme.typography.titleMedium,
                        color = if (scelto) androidx.compose.ui.graphics.Color.White else MaterialTheme.colorScheme.onBackground)
                }
            }
        }
        Text("Svolte", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
        Slider(
            value = cursore, onValueChange = { cursore = it }, valueRange = 0f..100f,
            onValueChangeFinished = { cambia(sc.copy(cursore = cursore.toInt())) },
            colors = SliderDefaults.colors(thumbColor = ArancioneScuro, activeTrackColor = Arancione),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Poche", style = MaterialTheme.typography.bodyMedium, color = GrigioScuro)
            Text("Tante", style = MaterialTheme.typography.bodyMedium, color = GrigioScuro)
        }
        Interruttore("Passa nei parchi", sc.parchi) { cambia(sc.copy(parchi = it)) }
        if (!sc.aPiedi) Interruttore("Preferisci le ciclabili", sc.ciclabili) { cambia(sc.copy(ciclabili = it)) }
    }
}

@Composable
private fun Interruttore(testo: String, acceso: Boolean, cambia: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { cambia(!acceso) },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(testo, style = MaterialTheme.typography.bodyLarge)
        Switch(checked = acceso, onCheckedChange = cambia,
            colors = SwitchDefaults.colors(checkedTrackColor = ArancioneScuro))
    }
}

/**
 * La tendina sotto Da e A.
 * I preferiti hanno lo sfondo grigio e la × per toglierli; poi vie, civici e luoghi.
 */
@Composable
private fun Tendina(lista: List<LuogoTrovato>, aspettaCivico: Boolean, vuoto: String?, modifier: Modifier, scegli: (LuogoTrovato) -> Unit, togli: (LuogoTrovato) -> Unit) {
    if (lista.isEmpty() && !aspettaCivico && vuoto == null) return
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .border(2.dp, MaterialTheme.colorScheme.onBackground, RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface),
    ) {
        if (lista.none { it.ordine == -1 } && vuoto != null) Text(vuoto, Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            style = MaterialTheme.typography.bodyMedium, color = GrigioScuro)
        if (aspettaCivico) Text("Ora scrivi il numero civico.", Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            style = MaterialTheme.typography.titleMedium, color = ArancioneScuro)
        lista.forEach { l ->
            val mio = l.ordine == -1
            Row(
                Modifier.fillMaxWidth().background(if (mio) (if (androidx.compose.foundation.isSystemInDarkTheme()) GrigioScuro else GrigioChiaro) else MaterialTheme.colorScheme.surface),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).heightIn(min = 56.dp).clickable { scegli(l) }.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(l.titolo, style = MaterialTheme.typography.titleMedium)
                    if (l.dettaglio.isNotBlank()) Text(l.dettaglio, style = MaterialTheme.typography.bodyMedium, color = GrigioScuro)
                }
                if (mio) Text("×", Modifier.heightIn(min = 56.dp).clickable { togli(l) }.padding(horizontal = 20.dp, vertical = 14.dp),
                    style = MaterialTheme.typography.titleLarge, color = GrigioScuro)
            }
        }
    }
}

/**
 * Su alcuni Samsung la tastiera non si apre da sola quando tocchi un campo.
 * Qui la apriamo noi: quando il campo prende il "fuoco" e a ogni tocco.
 */
fun Modifier.mostraTastiera(): Modifier = composed {
    val tastiera = LocalSoftwareKeyboardController.current
    val vista = LocalView.current
    fun apri() {
        tastiera?.show()
        vista.post {
            val imm = vista.context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
                as android.view.inputmethod.InputMethodManager
            imm.showSoftInput(vista, 0)
        }
    }
    this
        .onFocusChanged { if (it.isFocused) apri() }
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    if (e.changes.any { !it.pressed && it.previousPressed }) apri()
                }
            }
        }
}

/**
 * I percorsi recenti: quelli mandati dal sito (database) più quelli calcolati sul telefono e fatti partire con "Parti".
 * Dal più nuovo, al massimo 10. Senza internet: quelli già sul telefono.
 */
private suspend fun caricaRecenti(ctx: android.content.Context): List<PercorsoBreve> {
    val locali = Archivio.locali(ctx)
    fun breve(p: Percorso) = PercorsoBreve(p.id, p.nome, p.creato, p.svolte, p.lunghezza)
    val dalSito = runCatching { Database.percorsiRecenti() }.getOrNull()
    val tutti = if (dalSito != null) dalSito + locali.filter { it.id.startsWith("telefono-") }.map(::breve)
                else locali.map(::breve)
    return tutti.distinctBy { it.id }.sortedByDescending { istante(it.creato) }.take(10)
}

private fun istante(creato: String): java.time.Instant =
    runCatching { java.time.OffsetDateTime.parse(creato).toInstant() }.getOrDefault(java.time.Instant.EPOCH)

/** "Oggi, 18:40", "Ieri, 9:15" oppure "6 dic". */
private fun quando(creato: String): String {
    val zona = java.time.ZoneId.systemDefault()
    val t = istante(creato).atZone(zona)
    val oggi = java.time.LocalDate.now(zona)
    val ora = "${t.hour}:${"%02d".format(t.minute)}"
    return when (t.toLocalDate()) {
        oggi -> "Oggi, $ora"
        oggi.minusDays(1) -> "Ieri, $ora"
        else -> t.format(java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.ITALIAN))
    }
}

/**
 * "Percorsi recenti": un riquadro che si apre verso il basso, senza lasciare la schermata.
 * Tocchi un percorso: si apre. Tocchi il cestino: chiede conferma, poi lo elimina (dal telefono e dal sito).
 */
@Composable
private fun TendinaRecenti(
    recenti: List<PercorsoBreve>?, apri: (String) -> Unit, modifier: Modifier, cambiati: (List<PercorsoBreve>) -> Unit,
) {
    val ctx = LocalContext.current
    val ambito = rememberCoroutineScope()
    var aperta by remember { mutableStateOf(false) }
    var chiedo by remember { mutableStateOf<String?>(null) }
    var avviso by remember { mutableStateOf<String?>(null) }
    // Il tasto indietro del telefono chiude la tendina, senza uscire dall'app.
    androidx.activity.compose.BackHandler(enabled = aperta) { aperta = false; chiedo = null }
    val nero = MaterialTheme.colorScheme.onBackground
    val forma = RoundedCornerShape(16.dp)
    Column(modifier.fillMaxWidth().clip(forma).border(2.dp, nero, forma).background(MaterialTheme.colorScheme.surface)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                .clickable { aperta = !aperta; chiedo = null; avviso = null }.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Percorsi recenti", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            Text(if (aperta) "\u25B4" else "\u25BE", style = MaterialTheme.typography.titleLarge)
        }
        if (aperta) {
            when {
                recenti == null -> Text("Cerco i percorsi…", Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge)
                recenti.isEmpty() -> Text("Nessun percorso recente.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge)
                else -> recenti.forEach { p ->
                    Box(Modifier.fillMaxWidth().height(1.dp).background(GrigioChiaro))
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).clickable { apri(p.id) }.padding(start = 16.dp, top = 8.dp, bottom = 8.dp)) {
                            Text(p.nome, style = MaterialTheme.typography.titleMedium, maxLines = 2)
                            Text("${quando(p.creato)} · ${p.svolte} ${if (p.svolte == 1) "svolta" else "svolte"}, ${kmScritti(p.lunghezza)}",
                                style = MaterialTheme.typography.bodyMedium, color = GrigioScuro)
                        }
                        Box(Modifier.size(56.dp).clickable { chiedo = p.id; avviso = null }, contentAlignment = Alignment.Center) {
                            androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(R.drawable.cestino),
                                contentDescription = "Elimina ${p.nome}", tint = GrigioScuro, modifier = Modifier.size(24.dp))
                        }
                    }
                    if (chiedo == p.id) Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("Eliminare?", style = MaterialTheme.typography.bodyLarge)
                        PulsantePrincipale("Elimina", Modifier.weight(1f)) {
                            ambito.launch {
                                val dalSito = !p.id.startsWith("telefono-")
                                val ok = !dalSito || runCatching { Database.eliminaPercorso(p.id) }.isSuccess
                                if (ok) {
                                    Archivio.cancella(ctx, p.id)
                                    chiedo = null
                                    cambiati(recenti.filter { it.id != p.id })
                                } else avviso = "Per eliminarlo serve internet."
                            }
                        }
                        PulsanteSecondario("No") { chiedo = null }
                    }
                }
            }
            avviso?.let { Text(it, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge) }
        }
    }
}
