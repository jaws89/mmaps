package it.mmaps.app

// MMaps – calcolare i percorsi direttamente dal telefono.
// È la stessa logica del sito (percorso.js, svolte.js, osm.js, nomi.js, riferimenti.js), in Kotlin:
//   1. BRouter con il profilo "memorizzabile" → la linea e le svolte (subito, 1-2 secondi);
//   2. OpenStreetMap (Overpass) → nomi delle vie e riferimenti (dopo, qualche secondo in più).
// Così la mappa e i 3 percorsi compaiono subito, e le frasi si completano mentre guardi.

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add
import java.time.Instant
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Una delle 3 proposte: "Poche svolte", "Equilibrio", "Più corto". */
/** Le scelte del percorso, come sul sito. Si ricordano sul telefono. */
data class Scelte(val cursore: Int = 35, val parchi: Boolean = false, val ciclabili: Boolean = false, val aPiedi: Boolean = false) {
    fun salva(ctx: Context) = ctx.getSharedPreferences("mmaps", 0).edit()
        .putInt("cursore", cursore).putBoolean("parchi", parchi)
        .putBoolean("ciclabili", ciclabili).putBoolean("a_piedi", aPiedi).apply()
    companion object {
        fun carica(ctx: Context) = ctx.getSharedPreferences("mmaps", 0).let {
            Scelte(it.getInt("cursore", 35), it.getBoolean("parchi", false), it.getBoolean("ciclabili", false), it.getBoolean("a_piedi", false))
        }
    }
}

data class Alternativa(val titolo: String, val percorso: Percorso, val tempo: Int /* secondi */)

object Calcolo {
    private const val BROUTER = "https://brouter.de/brouter"
    private var idProfilo: String? = null

    // ------------------------------------------------------------ BRouter

    private fun caricaProfilo(ctx: Context): String {
        val testo = ctx.assets.open("profilo-mmaps.brf").bufferedReader().readText()
        val risposta = Ricerca.scarica("$BROUTER/profile", testo, "text/plain")
        return json.parseToJsonElement(risposta).jsonObject["profileid"]!!.jsonPrimitive.content.also { idProfilo = it }
    }

    /** Cursore 0 (poche svolte) … 100 (tante): costo di una svolta in metri, come sul sito. */
    private fun costoSvolta(cursore: Int) = Math.round(2000 * (20.0 / 2000).pow(cursore / 100.0))

    private class Grezzo(val coordinate: List<List<Double>>, val lunghezza: Double, val tempo: Int, val indicazioni: JsonArray)

    private fun chiedi(ctx: Context, da: List<Double>, a: List<Double>, cursore: Int, sc: Scelte, via: List<Double>? = null): Grezzo {
        fun richiesta(id: String) = Ricerca.scarica(
            "$BROUTER?lonlats=${da[0]},${da[1]}|${via?.let { "${it[0]},${it[1]}|" } ?: ""}${a[0]},${a[1]}&profile=$id&alternativeidx=0&format=geojson&timode=2" +
                "&profile:turncost_mmaps=${costoSvolta(cursore)}&profile:passa_parchi=${if (sc.parchi) 1 else 0}" +
                "&profile:preferisci_ciclabili=${if (sc.ciclabili && !sc.aPiedi) 1 else 0}&profile:a_piedi=${if (sc.aPiedi) 1 else 0}",
            attesa = 20000)
        val testo = try {
            richiesta(idProfilo ?: caricaProfilo(ctx))
        } catch (e: RuntimeException) {
            // Il server cancella i profili dopo un po': lo ricarichiamo e riproviamo una volta.
            if (e.message?.contains("profile", true) == true) richiesta(caricaProfilo(ctx)) else throw e
        }
        val f = json.parseToJsonElement(testo).jsonObject["features"]!!.jsonArray.first().jsonObject
        val prop = f["properties"]!!.jsonObject
        val coord = f["geometry"]!!.jsonObject["coordinates"]!!.jsonArray.map { p ->
            val c = p.jsonArray; listOf(c[0].jsonPrimitive.double, c[1].jsonPrimitive.double)
        }
        return Grezzo(
            coord,
            prop["track-length"]!!.jsonPrimitive.content.toDouble(),
            prop["total-time"]?.jsonPrimitive?.content?.toDoubleOrNull()?.toInt() ?: 0,
            prop["voicehints"]?.jsonArray ?: JsonArray(emptyList()),
        )
    }

    // ------------------------------------------------------------ Svolte (svolte.js)

    private val TESTI = mapOf(
        2 to "gira a sinistra", 3 to "gira leggermente a sinistra", 4 to "fai una svolta stretta a sinistra",
        5 to "gira a destra", 6 to "gira leggermente a destra", 7 to "fai una svolta stretta a destra",
        // Mai "tieni la sinistra": in bici non ci si sposta tra le corsie (Codice della strada).
        8 to "al bivio segui la strada a sinistra", 9 to "al bivio segui la strada a destra",
        10 to "fai inversione a U", 11 to "fai inversione a U", 12 to "fai inversione a U",
        17 to "esci a sinistra", 18 to "esci a destra",
    )
    private val ROTONDA = setOf(14, 15)
    private val LEGGERE = setOf(3, 6, 8, 9)
    private val IGNORA = setOf(1, 13, 16)
    private val ORDINALI = listOf("prima", "seconda", "terza", "quarta", "quinta", "sesta")

    fun metriTra(a: List<Double>, b: List<Double>): Double {
        val r = 6371000.0; val rad = Math.PI / 180
        val dLat = (b[1] - a[1]) * rad; val dLon = (b[0] - a[0]) * rad
        val h = sin(dLat / 2).pow(2) + cos(a[1] * rad) * cos(b[1] * rad) * sin(dLon / 2).pow(2)
        return 2 * r * asin(sqrt(h))
    }

    private fun progressivo(c: List<List<Double>>) = DoubleArray(c.size).also { p ->
        for (i in 1 until c.size) p[i] = p[i - 1] + metriTra(c[i - 1], c[i])
    }

    /**
     * Una curva (per esempio una curva a U) fatta di tante svolte vicine dalla stessa parte
     * diventa una sola indicazione, così la voce non dice "gira a destra" ogni 10 metri.
     * Stessa regola del sito (svolte.js, unisciCurve).
     */
    fun unisciCurve(lista: List<Svolta>): List<Svolta> {
        val gruppi = mutableListOf<MutableList<Svolta>>()
        for (s in lista) {
            val g = gruppi.lastOrNull()
            val a = s.angolo
            val stessaParte = g != null && a != null && a != 0.0 && !s.rotonda &&
                g.all { !it.rotonda && it.angolo != null && kotlin.math.sign(it.angolo) == kotlin.math.sign(a) }
            if (g != null && stessaParte && s.km - g.last().km <= 40 && s.km - g.first().km <= 150) g += s
            else gruppi += mutableListOf(s)
        }
        return gruppi.map { g ->
            if (g.size == 1) return@map g[0]
            val totale = g.sumOf { it.angolo ?: 0.0 }
            val lato = if (totale < 0) "sinistra" else "destra"
            val ampio = kotlin.math.abs(totale)
            g[0].copy(
                testo = if (ampio >= 150) "segui la curva a U verso $lato" else "segui la curva verso $lato",
                angolo = totale.coerceIn(-180.0, 180.0),
                leggera = ampio < 40,
            )
        }
    }

    private fun prepara(g: Grezzo, da: Luogo, a: Luogo, id: String, aPiedi: Boolean): Percorso {
        val prog = progressivo(g.coordinate)
        val grezze = mutableListOf<Svolta>()
        for (v in g.indicazioni) {
            val h = v.jsonArray
            val codice = h[1].jsonPrimitive.int
            if (codice in IGNORA) continue
            val i = minOf(h[0].jsonPrimitive.int, g.coordinate.size - 1)
            val rotonda = codice in ROTONDA
            val angolo = h.getOrNull(4)?.jsonPrimitive?.doubleOrNull ?: 0.0
            // BRouter a volte dice "leggermente" anche quando la curva è ampia: guardiamo l'angolo vero.
            val ampia = (codice in setOf(3, 6) && kotlin.math.abs(angolo) >= 40) || (codice in setOf(8, 9) && kotlin.math.abs(angolo) >= 55)
            val testo = if (rotonda) {
                val uscita = h[2].jsonPrimitive.int
                // Uscita 0: BRouter non sa il numero. Diciamo solo di passare la rotonda.
                if (uscita < 1) "alla rotonda segui la linea arancione"
                else "alla rotonda prendi la ${ORDINALI.getOrElse(uscita - 1) { "numero $uscita" }} uscita"
            } else if (ampia) { if (angolo < 0) "gira a sinistra" else "gira a destra" }
            else TESTI[codice] ?: if (angolo < 0) "gira a sinistra" else "gira a destra"
            val leggera = codice in LEGGERE && !ampia
            grezze += Svolta(
                punto = g.coordinate[i], km = prog[i], testo = testo, dopo = 0.0,
                angolo = if (rotonda) null else angolo, rotonda = rotonda, leggera = leggera,
            )
        }
        // Curve fatte di tante svolte vicine dalla stessa parte: una sola indicazione.
        var ultimo = 0.0
        var numero = 0
        val svolte = unisciCurve(grezze).map { s ->
            s.copy(dopo = s.km - ultimo, numero = if (s.leggera) null else ++numero).also { ultimo = s.km }
        }
        val totale = prog.lastOrNull() ?: 0.0
        return Percorso(
            id = id, nome = a.nome ?: "Percorso", creato = Instant.now().toString(),
            svolte = numero, lunghezza = Math.round(g.lunghezza).toInt(), partenza = da, arrivo = a,
            dati = DatiPercorso(
                coordinate = g.coordinate, svolte = svolte, viaPartenza = null,
                finale = totale - ultimo, contate = numero, leggere = svolte.size - numero, lunghezza = g.lunghezza,
                aPiedi = aPiedi,
            ),
        )
    }

    /**
     * I 3 percorsi, calcolati insieme. Se due sono uguali, ne resta uno.
     * "Equilibrio" usa la tua preferenza (cursore, come sul sito).
     */
    suspend fun alternative(ctx: Context, da: Luogo, a: Luogo, sc: Scelte): List<Alternativa> =
        withContext(Dispatchers.IO) {
            val proposte = listOf("Poche svolte" to 0, "Equilibrio" to sc.cursore, "Più corto" to 100)
            if (idProfilo == null) runCatching { caricaProfilo(ctx) }
            val base = System.currentTimeMillis()
            val risultati = coroutineScope {
                proposte.mapIndexed { n, (titolo, c) ->
                    async { runCatching { titolo to chiedi(ctx, da.punto, a.punto, c, sc) }.getOrNull() }
                }.map { it.await() }
            }
            val fatte = mutableListOf<Alternativa>()
            for ((n, r) in risultati.withIndex()) {
                val (titolo, g) = r ?: continue
                val p = prepara(g, da, a, "telefono-$base-$n", sc.aPiedi)
                // Uguale a una già trovata (stessa lunghezza e stesse svolte)? La saltiamo.
                if (fatte.any { kotlin.math.abs(it.percorso.lunghezza - p.lunghezza) < 30 && it.percorso.svolte == p.svolte }) continue
                // Tempo stimato in città: bici circa 15 km/h, a piedi circa 5 km/h.
                fatte += Alternativa(titolo, p, (p.lunghezza / if (sc.aPiedi) 1.39 else 4.17).toInt())
            }
            if (fatte.isEmpty()) throw RuntimeException("nessun percorso")
            fatte
        }

    // ------------------------------------------------------------ Nomi e riferimenti (osm.js, nomi.js, riferimenti.js)

    private val OVERPASS = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
        "https://overpass.private.coffee/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter",
    )

    private class Elemento(val tags: Map<String, String>, val punto: List<Double>?, val geometria: List<List<Double>>?, val id: String)

    private fun lineaSemplice(c: List<List<Double>>): String {
        val punti = mutableListOf(c.first())
        var fatti = 0.0
        for (i in 1 until c.size) {
            fatti += hypot((c[i][0] - c[i - 1][0]) * 78000, (c[i][1] - c[i - 1][1]) * 111000)
            if (fatti > 40) { punti += c[i]; fatti = 0.0 }
        }
        punti += c.last()
        return punti.joinToString(",") { "%.6f,%.6f".format(java.util.Locale.US, it[1], it[0]) }
    }

    /**
     * Chiede a OpenStreetMap vie e riferimenti lungo la linea.
     * I server a volte sono pieni: riprova fino a 4 volte, aspettando sempre un po' di più (10, 20, 40 secondi).
     */
    private suspend fun chiediOsm(coord: List<List<Double>>): List<Elemento>? {
        for (attesa in listOf(0L, 10_000L, 20_000L, 40_000L)) {
            if (attesa > 0) kotlinx.coroutines.delay(attesa)
            chiediOsmUnaVolta(coord)?.let { return it }
        }
        return null
    }

    /** Una domanda a OpenStreetMap: prova tutti i server insieme, vince il primo che risponde bene. */
    private suspend fun chiediOsmUnaVolta(coord: List<List<Double>>): List<Elemento>? = coroutineScope {
        val l = lineaSemplice(coord)
        val cerca = listOf(
            """nwr(around:50,$l)[shop~"^(supermarket|car|convenience|department_store|mall)$"];""",
            """nwr(around:50,$l)[shop][name];""",
            """nwr(around:50,$l)[amenity~"^(fuel|fast_food|pharmacy|bank|hospital|place_of_worship|cinema|theatre|school|university|post_office|townhall|library|police|fire_station|marketplace|fountain)$"];""",
            """nwr(around:50,$l)[amenity~"^(cafe|bar|restaurant|ice_cream|pub)$"][name];""",
            """nwr(around:50,$l)[historic~"^(memorial|monument|statue|castle|tower)$"];""",
            """nwr(around:50,$l)[tourism=artwork];""",
            """nwr(around:50,$l)[railway~"^(subway_entrance|station|level_crossing|tram_stop)$"];""",
            """node(around:30,$l)[highway=bus_stop];""",
            """node(around:20,$l)[highway=traffic_signals];""",
            """nwr(around:40,$l)[place=square];""",
        ).joinToString("")
        // Acqua (Navigli, fiumi, canali), parchi e ferrovia: per dire "costeggi il Naviglio, sulla sinistra".
        val lineari = """way(around:40,$l)[waterway~"^(canal|river)$"][name];way(around:40,$l)[leisure=park][name];way(around:40,$l)[railway=rail];"""
        val domanda = "[out:json][timeout:30];way(around:25,$l)[highway][name]->.vie;.vie out tags geom;($lineari)->.lin;.lin out tags geom;($cerca)->.rif;.rif out tags center;"
        val corpo = "data=" + Ricerca.codifica(domanda)
        // Ogni server risponde con i dati, oppure null (pieno, errore, pagina non valida).
        val arrivi = Channel<JsonArray?>(OVERPASS.size)
        val lavori = OVERPASS.map { url ->
            launch(Dispatchers.IO) {
                arrivi.send(runCatching {
                    json.parseToJsonElement(Ricerca.scarica(url, corpo, attesa = 60000)).jsonObject["elements"]!!.jsonArray
                }.getOrNull())
            }
        }
        var elementi: JsonArray? = null
        repeat(OVERPASS.size) { if (elementi == null) elementi = arrivi.receive() }
        lavori.forEach { it.cancel() }
        val trovati = elementi ?: return@coroutineScope null
        trovati.map { e ->
            val o = e.jsonObject
            val tags = o["tags"]?.jsonObject?.mapValues { it.value.jsonPrimitive.content } ?: emptyMap()
            val geom = o["geometry"]?.jsonArray?.map { g -> listOf(g.jsonObject["lon"]!!.jsonPrimitive.double, g.jsonObject["lat"]!!.jsonPrimitive.double) }
            val lat = o["lat"]?.jsonPrimitive?.doubleOrNull ?: o["center"]?.jsonObject?.get("lat")?.jsonPrimitive?.doubleOrNull
            val lon = o["lon"]?.jsonPrimitive?.doubleOrNull ?: o["center"]?.jsonObject?.get("lon")?.jsonPrimitive?.doubleOrNull
            Elemento(tags, if (lat != null && lon != null) listOf(lon, lat) else null, geom,
                (o["type"]?.jsonPrimitive?.contentOrNull ?: "") + (o["id"]?.jsonPrimitive?.contentOrNull ?: ""))
        }
    }

    // Punto del percorso a "metri" dall'inizio.
    private fun puntoA(c: List<List<Double>>, prog: DoubleArray, metri: Double): List<Double> {
        val m = metri.coerceIn(0.0, prog.last())
        var i = 1
        while (i < prog.size - 1 && prog[i] < m) i++
        val tratto = (prog[i] - prog[i - 1]).takeIf { it > 0 } ?: 1.0
        val t = (m - prog[i - 1]) / tratto
        return listOf(c[i - 1][0] + (c[i][0] - c[i - 1][0]) * t, c[i - 1][1] + (c[i][1] - c[i - 1][1]) * t)
    }

    private fun inMetri(p: List<Double>, o: List<Double>) =
        listOf((p[0] - o[0]) * 111320 * cos(Math.toRadians(o[1])), (p[1] - o[1]) * 111320)

    /** Il nome della via in cui entri: la via più vicina che va nella stessa direzione. */
    private fun scegliVia(punto: List<Double>, prima: List<Double>, poi: List<Double>, vie: List<Elemento>): String? {
        val d0 = inMetri(prima, punto); val d1 = inMetri(poi, punto)
        val dir = listOf(d1[0] - d0[0], d1[1] - d0[1]); val lDir = hypot(dir[0], dir[1]).takeIf { it > 0 } ?: 1.0
        var migliore: String? = null; var voto = Double.MAX_VALUE
        for (via in vie) {
            val nome = via.tags["name"] ?: continue
            val g = via.geometria?.map { inMetri(it, punto) } ?: continue
            for (i in 1 until g.size) {
                val a = g[i - 1]; val b = g[i]
                val dx = b[0] - a[0]; val dy = b[1] - a[1]; val l2 = dx * dx + dy * dy
                val t = if (l2 == 0.0) 0.0 else (-(a[0] * dx + a[1] * dy) / l2).coerceIn(0.0, 1.0)
                val dist = hypot(a[0] + t * dx, a[1] + t * dy)
                if (dist > 20) continue
                val allineamento = kotlin.math.abs((dx * dir[0] + dy * dir[1]) / ((sqrt(l2).takeIf { it > 0 } ?: 1.0) * lDir))
                val v = dist + (1 - allineamento) * 30
                if (v < voto) { voto = v; migliore = nome }
            }
        }
        return migliore
    }

    private val ABBREVIAZIONI = listOf(
        Regex("\\bP\\.ta\\b") to "Porta", Regex("\\bP\\.za\\b") to "Piazza", Regex("\\bP\\.le\\b") to "Piazzale",
        Regex("\\bV\\.le\\b") to "Viale", Regex("\\bC\\.so\\b") to "Corso",
    )
    private fun espandi(s: String?) = s?.let { ABBREVIAZIONI.fold(it) { n, (da, a) -> n.replace(da, a) } }

    private class Descrizione(val etichetta: String, val frase: String, val priorita: Int, val personale: Boolean = false)

    /**
     * Dai dati di OpenStreetMap a etichetta, frase e priorità (le regole del CLAUDE.md).
     * Priorità 4: luoghi che non cambiano mai (monumenti, chiese, metro, stazioni, castello).
     * 3: grandi e ben visibili (supermercati, distributori, farmacie, ospedali). 2: medi. 1: negozi e bar.
     */
    private fun descrivi(t: Map<String, String>): Descrizione? {
        t["mmaps_nota"]?.let { return Descrizione(it, it, 10, true) }
        val marchio = espandi(t["brand"] ?: t["name"]); val nome = espandi(t["name"])
        val am = t["amenity"]
        return when {
            am == "fuel" -> if (marchio != null) Descrizione(marchio, "il distributore $marchio", if (t["brand"] != null) 3 else 2)
                else Descrizione("Distributore", "un distributore di benzina", 2)
            t["shop"] == "supermarket" && marchio != null -> Descrizione(marchio, "il supermercato $marchio", 3)
            t["shop"] == "car" -> if (marchio != null) Descrizione(marchio, "il concessionario $marchio", if (t["brand"] != null) 3 else 2)
                else Descrizione("Concessionario", "un concessionario di auto", 2)
            am == "fast_food" && marchio != null -> Descrizione(marchio, marchio, if (Regex("mcdonald|burger king|kfc", RegexOption.IGNORE_CASE).containsMatchIn(marchio)) 3 else 1)
            am == "pharmacy" -> Descrizione("Farmacia", "la farmacia", 3)
            t["railway"] == "subway_entrance" || t["station"] == "subway" ->
                Descrizione(nome?.let { "M $it" } ?: "Metro", nome?.let { "la metro $it" } ?: "l'ingresso della metro", 4)
            t["railway"] == "station" -> Descrizione(nome ?: "Stazione", nome?.let { "la stazione $it" } ?: "la stazione", 4)
            t["railway"] == "level_crossing" -> Descrizione("Passaggio a livello", "il passaggio a livello", 3)
            t["historic"] != null || t["tourism"] == "artwork" -> {
                val statua = t["artwork_type"] == "statue" || t["memorial"] == "statue" || t["historic"] == "statue"
                val primo = nome?.substringBefore(" ")?.lowercase()
                when {
                    nome != null && primo in setOf("monumento", "statua", "busto", "lapide", "fontana") ->
                        Descrizione(nome, "${if (primo in setOf("statua", "lapide", "fontana")) "la" else "il"} $primo${nome.drop(primo!!.length)}", 4)
                    nome != null -> Descrizione(nome, if (statua) "la statua di $nome" else "il monumento $nome", 4)
                    else -> Descrizione(if (statua) "Statua" else "Monumento", if (statua) "una statua" else "un monumento", if (statua) 3 else 2)
                }
            }
            am == "place_of_worship" -> if (nome == null) Descrizione("Chiesa", "una chiesa", 4) else {
                val primo = nome.substringBefore(" ").lowercase()
                Descrizione(nome, if (primo in setOf("chiesa", "basilica", "parrocchia", "cappella")) "la $primo${nome.drop(primo.length)}" else nome, 4)
            }
            am == "bank" && marchio != null -> Descrizione(marchio, "la banca $marchio", 2)
            am == "hospital" -> Descrizione(nome ?: "Ospedale", nome?.let { "l'ospedale $it" } ?: "l'ospedale", 3)
            (am == "school" || am == "university") && nome != null ->
                if (nome.length <= 25) Descrizione(nome, nome, 2) else Descrizione("Scuola", if (am == "school") "la scuola" else "l'università", 2)
            (am == "cinema" || am == "theatre") && nome != null -> Descrizione(nome, "il ${if (am == "cinema") "cinema" else "teatro"} $nome", 2)
            am == "post_office" -> Descrizione("Poste", "l'ufficio postale", 2)
            am == "townhall" -> Descrizione("Municipio", "il municipio", 4)
            t["historic"] == "castle" -> Descrizione(nome ?: "Castello", nome?.let { "il $it".replace("il Castello", "il castello") } ?: "il castello", 4)
            t["railway"] == "tram_stop" -> Descrizione(nome?.let { "Tram $it" } ?: "Tram", "la fermata del tram", 2)
            am == "library" -> Descrizione("Biblioteca", "la biblioteca", 2)
            am == "police" -> Descrizione(if (t["operator"]?.contains("arabinier") == true) "Carabinieri" else "Polizia",
                if (t["operator"]?.contains("arabinier") == true) "la caserma dei carabinieri" else "la polizia", 2)
            am == "fire_station" -> Descrizione("Vigili del fuoco", "la caserma dei vigili del fuoco", 2)
            am == "marketplace" -> Descrizione("Mercato", "il mercato", 2)
            am == "fountain" -> Descrizione("Fontana", "la fontana", 2)
            (am == "cafe" || am == "bar" || am == "pub") && nome != null -> Descrizione(nome, "il bar $nome", 1)
            am == "restaurant" && nome != null -> Descrizione(nome, "il ristorante $nome", 1)
            am == "ice_cream" && nome != null -> Descrizione(nome, "la gelateria $nome", 1)
            t["highway"] == "bus_stop" -> Descrizione("Fermata bus", "la fermata dell'autobus", 1)
            t["shop"] != null && marchio != null -> Descrizione(marchio, marchio, 1)
            else -> null
        }
    }

    /**
     * Aggiunge al percorso i nomi delle vie e i riferimenti visibili (e le tue note).
     * Se OpenStreetMap non risponde, dà errore (il percorso resta com'era).
     */
    /**
     * Hai sbagliato strada: un percorso nuovo e semplice (poche svolte) dalla tua posizione.
     * Se c'è un punto di rientro, passa da lì: così ti riporta sulla strada memorizzata, più avanti.
     */
    suspend fun rientra(ctx: Context, qui: List<Double>, rientro: List<Double>?, p: Percorso, sc: Scelte): Percorso =
        withContext(Dispatchers.IO) {
            val g = chiedi(ctx, qui, p.arrivo.punto, 0, sc, via = rientro)
            prepara(g, Luogo(qui, "La mia posizione"), p.arrivo, "${p.id}-r${System.currentTimeMillis()}", sc.aPiedi)
        }

    suspend fun arricchisci(p: Percorso, note: List<Pair<List<Double>, String>> = emptyList()): Percorso = withContext(Dispatchers.Default) {
        val d = p.dati; val c = d.coordinate
        val prog = progressivo(c)
        // Se OpenStreetMap non risponde: errore, così nessuno salva il percorso senza nomi sopra quello buono.
        val elementi = chiediOsm(c) ?: throw RuntimeException("OpenStreetMap non risponde")
        val vie = elementi.filter { it.geometria != null && it.tags.containsKey("highway") }
        val lin = elementi.filter { it.geometria != null && !it.tags.containsKey("highway") }
        val rif = elementi.filter { it.punto != null } + note.map { (pt, testo) -> Elemento(mapOf("mmaps_nota" to testo), pt, null, "nota-$testo") }

        // Nomi delle vie: partenza e un punto circa 25 m dopo ogni svolta.
        val inizi = listOf(0.0) + d.svolte.map { it.km }
        val nomi = inizi.mapIndexed { n, inizio ->
            val fine = if (n < d.svolte.size) d.svolte[n].km else prog.last()
            val m = inizio + minOf(25.0, maxOf(3.0, (fine - inizio) / 2))
            scegliVia(puntoA(c, prog, m), puntoA(c, prog, m - 5), puntoA(c, prog, m + 5), vie)
        }

        val usati = mutableSetOf<String>()
        val svolte = d.svolte.mapIndexed { i, s ->
            var migliore: Pair<Descrizione, List<Double>>? = null; var voto = Double.NEGATIVE_INFINITY
            var semaforo: List<Double>? = null; var dSem = Double.MAX_VALUE
            var piazza: String? = null; var dPiazza = Double.MAX_VALUE
            for (r in rif) {
                val dist = metriTra(s.punto, r.punto!!)
                if (r.tags["highway"] == "traffic_signals") { if (dist <= 25 && dist < dSem) { semaforo = r.punto; dSem = dist }; continue }
                if (r.tags["place"] == "square") { val n = r.tags["name"]; if (n != null && dist <= 40 && dist < dPiazza) { piazza = n; dPiazza = dist }; continue }
                // Entro 50 metri; se non c'è niente (fuori città succede), fino a 80 metri.
                if (dist > 80) continue
                val desc = descrivi(r.tags) ?: continue
                if (desc.etichetta in usati) continue
                if (dist > 50 && desc.priorita < 2) continue
                val v = desc.priorita * 100 - dist - (if (dist > 50) 250 else 0)
                if (v > voto) { voto = v; migliore = desc to r.punto }
            }
            val riferimento = migliore?.let { (desc, pt) ->
                usati += desc.etichetta
                // Da che lato, mentre arrivi alla svolta (ultimi 20 metri).
                val mLon = cos(Math.toRadians(s.punto[1]))
                val prima = puntoA(c, prog, s.km - 20)
                var dir = listOf((s.punto[0] - prima[0]) * mLon, s.punto[1] - prima[1])
                if (hypot(dir[0], dir[1]) < 1e-9) { val poi = puntoA(c, prog, s.km + 20); dir = listOf((poi[0] - s.punto[0]) * mLon, poi[1] - s.punto[1]) }
                val verso = listOf((pt[0] - s.punto[0]) * mLon, pt[1] - s.punto[1])
                val lato = if (dir[0] * verso[1] - dir[1] * verso[0] > 0) "sinistra" else "destra"
                Riferimento(desc.etichetta, desc.frase, lato, pt, desc.personale)
            }
            s.copy(
                via = nomi.getOrNull(i + 1), riferimento = riferimento, piazza = piazza,
                semaforo = semaforo?.let { pt -> buildJsonObject { putJsonArray("punto") { add(pt[0]); add(pt[1]) }; put("d", dSem) } },
            )
        }
        val lungo = calcolaLungo(c, prog, svolte, nomi.firstOrNull(), vie, rif, usati, lin)
        p.copy(dati = d.copy(svolte = svolte, viaPartenza = nomi.firstOrNull(), lungo = lungo, lungoVersione = LUNGO_VERSIONE))
    }

    /**
     * Per i percorsi arrivati dal sito: aggiunge solo gli incroci e i riferimenti lungo i rettilinei.
     * Le svolte e i loro riferimenti (scelti sul sito, con le tue note) restano come sono.
     */
    suspend fun completaLungo(p: Percorso): Percorso = withContext(Dispatchers.Default) {
        val d = p.dati; val c = d.coordinate
        val elementi = chiediOsm(c) ?: return@withContext p
        val vie = elementi.filter { it.geometria != null && it.tags.containsKey("highway") }
        val lin = elementi.filter { it.geometria != null && !it.tags.containsKey("highway") }
        val rif = elementi.filter { it.punto != null }
        val usati = d.svolte.mapNotNull { it.riferimento?.etichetta }.toMutableSet()
        p.copy(dati = d.copy(lungo = calcolaLungo(c, progressivo(c), d.svolte, d.viaPartenza, vie, rif, usati, lin), lungoVersione = LUNGO_VERSIONE))
    }

    /** Le vie che attraversi e i riferimenti che vedi lungo i rettilinei (lontano dalle svolte). */
    private fun calcolaLungo(
        c: List<List<Double>>, prog: DoubleArray, svolte: List<Svolta>, viaPartenza: String?,
        vie: List<Elemento>, rif: List<Elemento>, usati: Set<String>, lineari: List<Elemento> = emptyList(),
    ): List<Tappa> {
        if (c.size < 2) return emptyList()
        val o = c.first()
        val linea = c.map { inMetri(it, o) }
        val totale = prog.last()
        val kmSvolte = svolte.map { it.km }
        fun vicinoSvolta(km: Double, m: Double) = kmSvolte.any { kotlin.math.abs(it - km) < m }
        // La via su cui sei a quel punto (quella da non dire come "incrocio").
        fun viaA(km: Double): String? {
            var v = viaPartenza
            for (s in svolte) { if (s.km <= km) v = s.via ?: v else break }
            return v
        }
        fun pulito(n: String) = n.lowercase().trim()
        val tappe = mutableListOf<Tappa>()

        // 1. Incroci: dove una via con il nome taglia la tua linea.
        val incroci = mutableListOf<Pair<Double, String>>()
        for (via in vie) {
            val nome = via.tags["name"] ?: continue
            val hw = via.tags["highway"] ?: continue
            if (hw in setOf("footway", "path", "cycleway", "steps", "service", "track", "corridor", "platform")) continue
            val g = via.geometria!!.map { inMetri(it, o) }
            for (j in 1 until g.size) {
                val a = g[j - 1]; val b = g[j]
                val minX = minOf(a[0], b[0]) - 1; val maxX = maxOf(a[0], b[0]) + 1
                val minY = minOf(a[1], b[1]) - 1; val maxY = maxOf(a[1], b[1]) + 1
                for (i in 1 until linea.size) {
                    val p = linea[i - 1]; val q = linea[i]
                    if (maxOf(p[0], q[0]) < minX || minOf(p[0], q[0]) > maxX || maxOf(p[1], q[1]) < minY || minOf(p[1], q[1]) > maxY) continue
                    val t = taglio(p, q, a, b) ?: continue
                    incroci += (prog[i - 1] + t * (prog[i] - prog[i - 1])) to nome
                }
            }
        }
        for ((km, nome) in incroci.sortedBy { it.first }) {
            if (km < 25 || km > totale - 25 || vicinoSvolta(km, 30.0)) continue
            val qui = viaA(km)
            if (qui != null && pulito(qui) == pulito(nome)) continue
            if (tappe.any { it.tipo == "incrocio" && pulito(it.testo) == pulito(nome) && km - it.km < 250 }) continue
            tappe += Tappa(km, "incrocio", Frasi.scritta(nome))
        }

        // 2. Riferimenti lungo la strada (non quelli già usati alle svolte).
        val visti = usati.toMutableSet()
        val candidati = rif.mapNotNull { r ->
            val desc = descrivi(r.tags) ?: return@mapNotNull null
            if (desc.etichetta in visti) return@mapNotNull null
            val pt = inMetri(r.punto!!, o)
            var migliore = Double.MAX_VALUE; var km = 0.0; var lato = "destra"
            for (i in 1 until linea.size) {
                val p = linea[i - 1]; val q = linea[i]
                val dx = q[0] - p[0]; val dy = q[1] - p[1]; val l2 = dx * dx + dy * dy
                val t = if (l2 == 0.0) 0.0 else (((pt[0] - p[0]) * dx + (pt[1] - p[1]) * dy) / l2).coerceIn(0.0, 1.0)
                val d = hypot(p[0] + t * dx - pt[0], p[1] + t * dy - pt[1])
                if (d < migliore) {
                    migliore = d; km = prog[i - 1] + t * (prog[i] - prog[i - 1])
                    lato = if (dx * (pt[1] - p[1]) - dy * (pt[0] - p[0]) > 0) "sinistra" else "destra"
                }
            }
            if (migliore > 40 || km < 30 || km > totale - 30 || vicinoSvolta(km, 40.0)) return@mapNotNull null
            Triple(desc, km, lato)
        }.sortedWith(compareByDescending<Triple<Descrizione, Double, String>> { it.first.priorita }.thenBy { it.second })
        for ((desc, km, lato) in candidati) {
            if (desc.etichetta in visti) continue
            // Al massimo un riferimento ogni 60 metri: teniamo il più visibile.
            if (tappe.any { it.tipo == "riferimento" && kotlin.math.abs(it.km - km) < 60 }) continue
            visti += desc.etichetta
            tappe += Tappa(km, "riferimento", desc.frase, lato, desc.priorita)
        }
        // 3. Alle svolte: l'incrocio grande (3 vie con nome diverso o più) e la strada grande in cui entri.
        val grandi = setOf("trunk", "primary", "secondary")
        for (s in svolte) {
            val sp = inMetri(s.punto, o)
            val vicine = mutableSetOf<String>()
            var grande: String? = null
            for (via in vie) {
                val nome = via.tags["name"] ?: continue
                val hw = via.tags["highway"] ?: continue
                if (hw in setOf("footway", "path", "cycleway", "steps", "service", "track", "corridor", "platform")) continue
                val g = via.geometria!!.map { inMetri(it, o) }
                var dist = Double.MAX_VALUE
                for (j in 1 until g.size) {
                    val a = g[j - 1]; val b = g[j]
                    val dx = b[0] - a[0]; val dy = b[1] - a[1]; val l2 = dx * dx + dy * dy
                    val t = if (l2 == 0.0) 0.0 else (((sp[0] - a[0]) * dx + (sp[1] - a[1]) * dy) / l2).coerceIn(0.0, 1.0)
                    dist = minOf(dist, hypot(a[0] + t * dx - sp[0], a[1] + t * dy - sp[1]))
                }
                if (dist > 20) continue
                vicine += pulito(nome)
                if (hw.removeSuffix("_link") in grandi && s.via != null && pulito(s.via) == pulito(nome)) grande = nome
            }
            if (vicine.size >= 3) tappe += Tappa(s.km, "nodo", "grande incrocio")
            // Svolta da una strada grande o veloce (statale, più corsie): in bici si resta sempre a destra.
            // A sinistra: "Mantieni la destra fino all'incrocio. Lì fermati e gira a sinistra."
            // A destra: "Mantieni la destra. Al prossimo incrocio gira a destra."
            val a = s.angolo ?: 0.0
            if (!s.rotonda && kotlin.math.abs(a) >= 25 && stradaPericolosa(c, prog, s.km, vie, o))
                tappe += Tappa(s.km, if (a < 0) "indiretta" else "destra-grande", "strada grande")
            // Solo se è davvero una strada nuova (non quella su cui sei già).
            val prima = viaA(s.km - 1)
            if (grande != null && (prima == null || pulito(prima) != pulito(grande))) tappe += Tappa(s.km, "grande", Frasi.scritta(grande))
        }

        // 4. Acqua, parchi e ferrovia: quello che costeggi per un bel pezzo, e l'acqua che attraversi (sul ponte).
        for ((testo, gruppo) in lineari.groupBy { nomeLineare(it.tags) }) {
            if (testo == null) continue
            val acqua = gruppo.first().tags.containsKey("waterway")
            val parco = gruppo.first().tags["leisure"] == "park"
            val linee = gruppo.map { w -> w.geometria!!.map { inMetri(it, o) } }
            // Attraversi l'acqua: dove la tua linea taglia il fiume o il canale.
            if (acqua) for (g in linee) for (j in 1 until g.size) for (i in 1 until linea.size) {
                val t = taglio(linea[i - 1], linea[i], g[j - 1], g[j]) ?: continue
                val km = prog[i - 1] + t * (prog[i] - prog[i - 1])
                if (km < 25 || km > totale - 25 || vicinoSvolta(km, 30.0)) continue
                if (tappe.any { it.tipo == "attraversa" && it.testo == testo && kotlin.math.abs(it.km - km) < 100 }) continue
                tappe += Tappa(km, "attraversa", testo, priorita = 4)
            }
            // Costeggi: per almeno 150 metri resti vicino (entro 40 m; il bordo del parco entro 30 m).
            val vicino = if (parco) 30.0 else 40.0
            var inizio: Double? = null; var lati = 0
            fun chiudi(fine: Double) {
                val da = inizio ?: return
                if (fine - da >= 150) tappe += Tappa(da, "costeggia", testo, if (lati > 0) "sinistra" else "destra", 4, fine)
                inizio = null; lati = 0
            }
            var km = 0.0
            while (km <= totale) {
                val qui = inMetri(puntoA(c, prog, km), o)
                val avanti = inMetri(puntoA(c, prog, km + 5), o); val dietro = inMetri(puntoA(c, prog, km - 5), o)
                val dir = listOf(avanti[0] - dietro[0], avanti[1] - dietro[1])
                var dist = Double.MAX_VALUE; var lato = 0
                for (g in linee) for (j in 1 until g.size) {
                    val a = g[j - 1]; val b = g[j]
                    val dx = b[0] - a[0]; val dy = b[1] - a[1]; val l2 = dx * dx + dy * dy
                    val t = if (l2 == 0.0) 0.0 else (((qui[0] - a[0]) * dx + (qui[1] - a[1]) * dy) / l2).coerceIn(0.0, 1.0)
                    val px = a[0] + t * dx; val py = a[1] + t * dy
                    val d = hypot(px - qui[0], py - qui[1])
                    if (d < dist) { dist = d; lato = if (dir[0] * (py - qui[1]) - dir[1] * (px - qui[0]) > 0) 1 else -1 }
                }
                if (dist <= vicino) { if (inizio == null) inizio = km; lati += lato } else chiudi(km)
                km += 10.0
            }
            chiudi(totale)
        }
        return tappe.sortedBy { it.km }
    }

    /**
     * La strada su cui arrivi alla svolta (circa 25 metri prima) è grande o veloce?
     * Statali e superstrade, strade principali, limite di 60 km/h o più, 2 corsie o più per senso di marcia.
     */
    private fun stradaPericolosa(c: List<List<Double>>, prog: DoubleArray, km: Double, vie: List<Elemento>, o: List<Double>): Boolean {
        val qui = inMetri(puntoA(c, prog, km - 25), o)
        var migliore: Map<String, String>? = null; var dMin = 15.0
        for (via in vie) {
            val hw = via.tags["highway"] ?: continue
            if (hw in setOf("footway", "path", "cycleway", "steps", "service", "track", "corridor", "platform", "pedestrian")) continue
            val g = via.geometria!!.map { inMetri(it, o) }
            for (j in 1 until g.size) {
                val a = g[j - 1]; val b = g[j]
                val dx = b[0] - a[0]; val dy = b[1] - a[1]; val l2 = dx * dx + dy * dy
                val t = if (l2 == 0.0) 0.0 else (((qui[0] - a[0]) * dx + (qui[1] - a[1]) * dy) / l2).coerceIn(0.0, 1.0)
                val d = hypot(a[0] + t * dx - qui[0], a[1] + t * dy - qui[1])
                if (d < dMin) { dMin = d; migliore = via.tags }
            }
        }
        return pericolosa(migliore ?: return false)
    }

    fun pericolosa(t: Map<String, String>): Boolean {
        val hw = (t["highway"] ?: return false).removeSuffix("_link")
        if (hw in setOf("motorway", "trunk", "primary") || t["motorroad"] == "yes") return true
        val limite = t["maxspeed"]?.takeWhile { it.isDigit() }?.toIntOrNull() ?: 0
        if (limite >= 60) return true
        val corsie = t["lanes"]?.toIntOrNull() ?: 0
        val avanti = t["lanes:forward"]?.toIntOrNull() ?: 0
        val sensoUnico = t["oneway"] in setOf("yes", "true", "1", "-1")
        return avanti >= 2 || (sensoUnico && corsie >= 2) || (!sensoUnico && corsie >= 4)
    }

    /** "il Naviglio Grande", "il fiume Lambro", "il parco Sempione", "la ferrovia"; null se non si vede (in galleria). */
    private fun nomeLineare(t: Map<String, String>): String? {
        if (t["tunnel"].let { it != null && it != "no" } || t["covered"] == "yes") return null
        val n = t["name"]?.trim()
        val primo = n?.substringBefore(" ")?.lowercase()
        return when {
            t["railway"] == "rail" -> if (t["service"] != null || t["usage"] == "industrial") null else "la ferrovia"
            t["waterway"] != null && n != null -> when (primo) {
                "naviglio" -> "il $n"
                "canale", "fiume", "torrente", "roggia", "cavo" -> "il $primo${n.drop(primo.length)}"
                else -> if (t["waterway"] == "river") "il fiume $n" else "il canale $n"
            }
            t["leisure"] == "park" && n != null -> when (primo) {
                "parco", "giardino" -> "il $primo${n.drop(primo.length)}"
                "giardini" -> "i giardini${n.drop(primo.length)}"
                else -> "il parco $n"
            }
            else -> null
        }
    }

    /** Dove il segmento p-q taglia il segmento a-b: la posizione lungo p-q (0..1), oppure null. */
    private fun taglio(p: List<Double>, q: List<Double>, a: List<Double>, b: List<Double>): Double? {
        val rx = q[0] - p[0]; val ry = q[1] - p[1]; val sx = b[0] - a[0]; val sy = b[1] - a[1]
        val den = rx * sy - ry * sx
        if (kotlin.math.abs(den) < 1e-9) return null
        val t = ((a[0] - p[0]) * sy - (a[1] - p[1]) * sx) / den
        val u = ((a[0] - p[0]) * ry - (a[1] - p[1]) * rx) / den
        return if (t in 0.0..1.0 && u in 0.0..1.0) t else null
    }

    @Suppress("unused") private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull
}
