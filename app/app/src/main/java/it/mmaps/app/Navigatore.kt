package it.mmaps.app

// MMaps – il navigatore: segue il GPS lungo il percorso e fa parlare la voce al momento giusto.
// Continua anche con lo schermo spento: lo tiene acceso il servizio in primo piano (Guida.kt).

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.hypot

data class StatoNavigazione(
    val attivo: Boolean = false,
    val percorsi: Double = 0.0,           // metri fatti lungo il percorso
    val prossima: Int? = null,            // indice della prossima svolta
    val distanzaSvolta: Double? = null,   // metri alla prossima svolta
    val fuoriPercorso: Boolean = false,
    val gpsTrovato: Boolean = false,
    val arrivato: Boolean = false,        // sei arrivato: il GPS si è fermato
)

class Navigatore(private val ctx: Context, percorsoIniziale: Percorso) {
    // Bici o a piedi: i percorsi del sito non lo dicono, vale la scelta fatta sul telefono.
    private val aPiedi = percorsoIniziale.dati.aPiedi ?: Scelte.carica(ctx).aPiedi
    private fun conModo(x: Percorso) = if (x.dati.aPiedi == aPiedi) x else x.copy(dati = x.dati.copy(aPiedi = aPiedi))
    private var p = conModo(percorsoIniziale)
    private var coord = p.dati.coordinate
    private var progressivo = progressivi(coord)
    /** Il percorso che stai seguendo: cambia se sbagli strada e ne calcoliamo uno nuovo. */
    val percorsoAttuale = MutableStateFlow(p)
    private var fuoriDiFila = 0
    private var ultimiFatti = 0.0
    private var ricalcolando = false
    private var ultimoRicalcolo = 0L
    private var annunci = Frasi.annunci(p)
    private var preparatore: Job? = null
    private val detti = mutableSetOf<String>()
    private var ultimoSegmento = 0

    private val _stato = MutableStateFlow(StatoNavigazione())
    val stato: StateFlow<StatoNavigazione> = _stato

    private val ambito = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val coda = Channel<Annuncio>(Channel.UNLIMITED)
    private var lettore: Job? = null
    private val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private var avvisatoFuori = false

    private val ascolta = LocationListener { posizione -> aggiorna(posizione) }

    @SuppressLint("MissingPermission")
    fun parti() {
        _stato.value = StatoNavigazione(attivo = true)
        partenza = System.currentTimeMillis()
        // La voce legge le frasi una alla volta, in ordine.
        // Se una frase non è ancora pronta, la prepara al momento (1-3 secondi sul Samsung A12).
        // La musica si abbassa solo mentre la voce parla: se due frasi arrivano una dopo l'altra,
        // resta bassa per quelle poche parole e poi torna subito su. Mai mentre la voce si prepara.
        lettore = ambito.launch {
            for (primo in coda) {
                var a: Annuncio? = primo
                var fuoco: android.media.AudioFocusRequest? = null
                try {
                    while (a != null) {
                        val f = Archivio.audio(ctx, p, a)
                        if (!f.exists()) {
                            fuoco?.let { Voce.lasciaMusica(ctx, it) }; fuoco = null
                            runCatching { Voce.prepara(ctx, a.testo, f, calma = a.calma) }
                        }
                        if (f.exists()) {
                            android.util.Log.i("MMaps", "voce: ${a.testo}")
                            if (fuoco == null) fuoco = Voce.abbassaMusica(ctx)
                            runCatching { Voce.suona(ctx, f, abbassa = false) }
                        }
                        a = coda.tryReceive().getOrNull()
                    }
                } finally {
                    fuoco?.let { Voce.lasciaMusica(ctx, it) }
                }
            }
        }
        preparaInAnticipo()
        annunci.forEach { android.util.Log.d("MMaps-frasi", "${it.km.toInt()} m: ${it.testo}") }
        lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, ascolta, Looper.getMainLooper())
    }

    /** Prepara tutte le frasi in sottofondo, in ordine di strada: quella della prossima svolta per prima. */
    private fun preparaInAnticipo() {
        preparatore?.cancel()
        val lista = annunci.sortedBy { it.km }
        preparatore = ambito.launch {
            for (a in lista) {
                if (a.chiave in detti) continue
                val f = Archivio.audio(ctx, p, a)
                if (!f.exists()) runCatching { Voce.prepara(ctx, a.testo, f, calma = a.calma) }
            }
        }
    }

    /** Arrivano i nomi delle vie e i riferimenti mentre stai già pedalando: aggiorna le frasi. */
    fun aggiorna(nuovo: Percorso) {
        // Nomi e riferimenti di un percorso che non segui più (hai cambiato strada): li ignoriamo.
        if (nuovo.id != p.id) return
        p = conModo(nuovo)
        percorsoAttuale.value = p
        annunci = Frasi.annunci(p)
        if (_stato.value.attivo) preparaInAnticipo()
    }

    fun ferma() {
        lm.removeUpdates(ascolta)
        preparatore?.cancel()
        lettore?.cancel()
        Voce.ferma()
        _stato.value = _stato.value.copy(attivo = false)
    }

    /** Bici o a piedi (per l'omino dell'arrivo). */
    val aPiediAttivo get() = aPiedi

    /** L'ultima posizione GPS: la mappa la usa per spostare la freccia. */
    val posizione = MutableStateFlow<Location?>(null)

    // Per dirti all'arrivo quanta strada hai fatto e in quanto tempo.
    private var partenza = 0L
    private var strada = 0.0
    private var ultimaPos: Location? = null

    private fun aggiorna(pos: Location) {
        if (_stato.value.arrivato || pos.accuracy > 40) { posizione.value = pos; return } // GPS ancora impreciso: aspettiamo
        ultimaPos?.let { val d = it.distanceTo(pos); if (d > 3) { strada += d; ultimaPos = pos } } ?: run { ultimaPos = pos }
        val qui = listOf(pos.longitude, pos.latitude)
        val (fatti, distanza) = proietta(qui)
        val fuori = distanza > 50
        // Vicino al percorso (entro 25 metri): la freccia sta sulla linea arancione e punta lungo la strada.
        // Più lontano: la posizione vera, così vedi che sei fuori strada.
        posizione.value = if (distanza <= AGGANCIO) agganciata(pos, fatti) else pos

        // Prossima svolta
        val prossima = p.dati.svolte.indexOfFirst { it.km > fatti - 10 }.takeIf { it >= 0 }
        _stato.value = StatoNavigazione(
            attivo = true,
            percorsi = fatti,
            prossima = prossima,
            distanzaSvolta = prossima?.let { p.dati.svolte[it].km - fatti },
            fuoriPercorso = fuori,
            gpsTrovato = true,
        )

        if (fuori) {
            // Fuori percorso per qualche secondo: calcoliamo una strada nuova, semplice,
            // che va avanti e si riaggancia alla strada memorizzata più avanti.
            fuoriDiFila++
            if (fuoriDiFila >= 3) ricalcola(qui)
            return
        }
        fuoriDiFila = 0
        ultimiFatti = fatti
        avvisatoFuori = false

        // Arrivato (a meno di 25 metri dalla fine): diciamo "Sei arrivato" e fermiamo il GPS.
        val totale = progressivo.lastOrNull() ?: 0.0
        if (totale > 0 && fatti >= totale - 25) {
            annunci.firstOrNull { it.chiave == "arrivo" && it.chiave !in detti }?.let { detti += it.chiave; coda.trySend(it) }
            // Poi, con calma: quanta strada e quanto tempo. Si prepara adesso, mentre la voce dice la prima frase.
            val minuti = maxOf(1, Math.round((System.currentTimeMillis() - partenza) / 60000.0).toInt())
            val conti = Annuncio("arrivo-conti", fatti, Frasi.conti(aPiedi, strada, minuti), calma = true)
            ambito.launch {
                runCatching { Voce.prepara(ctx, conti.testo, Archivio.audio(ctx, p, conti), calma = true) }
                coda.trySend(conti)
            }
            lm.removeUpdates(ascolta)
            preparatore?.cancel()
            _stato.value = _stato.value.copy(arrivato = true, prossima = null)
            return
        }

        // Le frasi da dire adesso (quelle già superate da poco, non quelle vecchie).
        for (a in annunci) {
            if (a.chiave in detti) continue
            if (fatti >= a.km && fatti - a.km < 120) {
                detti += a.chiave
                coda.trySend(a)
            } else if (fatti - a.km >= 120) {
                detti += a.chiave // superata da tempo: non la diciamo più
            }
        }
    }

    private fun ricalcola(qui: List<Double>) {
        if (ricalcolando || System.currentTimeMillis() - ultimoRicalcolo < 20_000) return
        ricalcolando = true
        ultimoRicalcolo = System.currentTimeMillis()
        if (!avvisatoFuori) { avvisatoFuori = true; diFrase("ricalcolo", "Hai cambiato strada. Non preoccuparti: ne cerco subito una semplice.") }
        ambito.launch {
            // Punto di rientro: circa 400 metri più avanti sulla strada memorizzata (se non sei quasi arrivato).
            val j = progressivo.indexOfFirst { it >= ultimiFatti + 400 }
            val rientro = if (j in 1 until coord.size - 1) coord[j] else null
            val nuovo = runCatching { Calcolo.rientra(ctx, qui, rientro, p, Scelte.carica(ctx)) }.getOrNull()
            if (nuovo != null) {
                cambiaPercorso(nuovo)
                diFrase("nuova-strada", "Ecco fatto. Ho trovato la strada. Segui la linea arancione.")
                // Nomi delle vie e riferimenti per la strada nuova, in sottofondo.
                runCatching { Calcolo.arricchisci(nuovo) }.getOrNull()?.let { aggiorna(it) }
            }
            ricalcolando = false
        }
    }

    private fun cambiaPercorso(nuovoGrezzo: Percorso) {
        val nuovo = conModo(nuovoGrezzo)
        p = nuovo
        coord = nuovo.dati.coordinate
        progressivo = progressivi(coord)
        ultimoSegmento = 0
        ultimiFatti = 0.0
        fuoriDiFila = 0
        avvisatoFuori = false
        detti.clear()
        annunci = Frasi.annunci(nuovo)
        percorsoAttuale.value = nuovo
        preparaInAnticipo()
    }

    // Frase non preparata prima (rara): la prepariamo al volo.
    private fun diFrase(chiave: String, testo: String) {
        ambito.launch {
            val f = java.io.File(ctx.cacheDir, "frase-$chiave-v2-${Voce.chiave(ctx)}.pcm")
            runCatching { Voce.prepara(ctx, testo, f); Voce.suona(ctx, f) }
        }
    }

    /** Dove sono lungo il percorso: (metri fatti, distanza dalla linea). */
    private fun proietta(qui: List<Double>): Pair<Double, Double> {
        var migliore = Double.MAX_VALUE
        var fatti = 0.0
        var segmento = ultimoSegmento
        // Cerchiamo vicino all'ultimo punto, un po' indietro e parecchio avanti.
        val da = maxOf(0, ultimoSegmento - 20)
        val a = minOf(coord.size - 1, ultimoSegmento + 200)
        for (i in da until a) {
            val (d, t) = distanzaSegmento(qui, coord[i], coord[i + 1])
            if (d < migliore) {
                migliore = d
                fatti = progressivo[i] + t * (progressivo[i + 1] - progressivo[i])
                segmento = i
            }
        }
        ultimoSegmento = segmento
        return fatti to migliore
    }

    /** La posizione spostata sul percorso, a "fatti" metri dall'inizio, con la direzione della strada. */
    private fun agganciata(pos: Location, fatti: Double): Location {
        val i = ultimoSegmento.coerceIn(0, coord.size - 2)
        val a = coord[i]; val b = coord[i + 1]
        val lungo = progressivo[i + 1] - progressivo[i]
        val t = if (lungo > 0) ((fatti - progressivo[i]) / lungo).coerceIn(0.0, 1.0) else 0.0
        val mLon = M_LAT * cos(Math.toRadians(a[1]))
        val direzione = Math.toDegrees(kotlin.math.atan2((b[0] - a[0]) * mLon, (b[1] - a[1]) * M_LAT))
        return Location(pos).apply {
            longitude = a[0] + t * (b[0] - a[0])
            latitude = a[1] + t * (b[1] - a[1])
            bearing = ((direzione + 360) % 360).toFloat()
        }
    }

    companion object {
        private const val M_LAT = 111320.0
        private const val AGGANCIO = 25.0

        fun progressivi(c: List<List<Double>>) = DoubleArray(c.size).also { arr ->
            for (i in 1 until c.size) arr[i] = arr[i - 1] + metriTra(c[i - 1], c[i])
        }

        fun metriTra(a: List<Double>, b: List<Double>): Double {
            val mLon = M_LAT * cos(Math.toRadians(a[1]))
            return hypot((b[0] - a[0]) * mLon, (b[1] - a[1]) * M_LAT)
        }

        /** Distanza di un punto da un segmento, e a che punto del segmento (0..1). */
        fun distanzaSegmento(p: List<Double>, a: List<Double>, b: List<Double>): Pair<Double, Double> {
            val mLon = M_LAT * cos(Math.toRadians(p[1]))
            val ax = (a[0] - p[0]) * mLon; val ay = (a[1] - p[1]) * M_LAT
            val bx = (b[0] - p[0]) * mLon; val by = (b[1] - p[1]) * M_LAT
            val dx = bx - ax; val dy = by - ay
            val l2 = dx * dx + dy * dy
            val t = if (l2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / l2).coerceIn(0.0, 1.0)
            return hypot(ax + t * dx, ay + t * dy) to t
        }
    }
}
