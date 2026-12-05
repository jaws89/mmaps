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
        8 to "tieni la sinistra", 9 to "tieni la destra",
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

    private fun prepara(g: Grezzo, da: Luogo, a: Luogo, id: String): Percorso {
        val prog = progressivo(g.coordinate)
        val svolte = mutableListOf<Svolta>()
        var ultimo = 0.0
        var numero = 0
        for (v in g.indicazioni) {
            val h = v.jsonArray
            val codice = h[1].jsonPrimitive.int
            if (codice in IGNORA) continue
            val i = minOf(h[0].jsonPrimitive.int, g.coordinate.size - 1)
            val rotonda = codice in ROTONDA
            val angolo = h.getOrNull(4)?.jsonPrimitive?.doubleOrNull ?: 0.0
            val testo = if (rotonda) {
                val uscita = h[2].jsonPrimitive.int
                "alla rotonda prendi la ${ORDINALI.getOrElse(uscita - 1) { "numero $uscita" }} uscita"
            } else TESTI[codice] ?: if (angolo < 0) "gira a sinistra" else "gira a destra"
            val leggera = codice in LEGGERE
            svolte += Svolta(
                punto = g.coordinate[i], km = prog[i], testo = testo, dopo = prog[i] - ultimo,
                angolo = if (rotonda) null else angolo, rotonda = rotonda, leggera = leggera,
                numero = if (leggera) null else ++numero,
            )
            ultimo = prog[i]
        }
        val totale = prog.lastOrNull() ?: 0.0
        return Percorso(
            id = id, nome = a.nome ?: "Percorso", creato = Instant.now().toString(),
            svolte = numero, lunghezza = Math.round(g.lunghezza).toInt(), partenza = da, arrivo = a,
            dati = DatiPercorso(
                coordinate = g.coordinate, svolte = svolte, viaPartenza = null,
                finale = totale - ultimo, contate = numero, leggere = svolte.size - numero, lunghezza = g.lunghezza,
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
                val p = prepara(g, da, a, "telefono-$base-$n")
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

    /** Chiede a OpenStreetMap vie e riferimenti lungo la linea. Prova 3 server insieme: vince il primo. */
    private suspend fun chiediOsm(coord: List<List<Double>>): List<Elemento>? = coroutineScope {
        val l = lineaSemplice(coord)
        val cerca = listOf(
            """nwr(around:50,$l)[shop~"^(supermarket|car|convenience|department_store|mall)$"];""",
            """nwr(around:50,$l)[amenity~"^(fuel|fast_food|pharmacy|bank|hospital|place_of_worship|cinema|theatre|school|university|post_office)$"];""",
            """nwr(around:50,$l)[historic~"^(memorial|monument|statue)$"];""",
            """nwr(around:50,$l)[tourism=artwork];""",
            """nwr(around:50,$l)[railway~"^(subway_entrance|station|level_crossing)$"];""",
            """node(around:20,$l)[highway=traffic_signals];""",
            """nwr(around:40,$l)[place=square];""",
        ).joinToString("")
        val domanda = "[out:json][timeout:30];way(around:25,$l)[highway][name]->.vie;.vie out tags geom;($cerca)->.rif;.rif out tags center;"
        val corpo = "data=" + Ricerca.codifica(domanda)
        val arrivi = Channel<String?>(OVERPASS.size)
        val lavori = OVERPASS.map { url -> launch(Dispatchers.IO) { arrivi.send(runCatching { Ricerca.scarica(url, corpo, attesa = 25000) }.getOrNull()) } }
        var testo: String? = null
        repeat(OVERPASS.size) { if (testo == null) testo = arrivi.receive() }
        lavori.forEach { it.cancel() }
        val t = testo ?: return@coroutineScope null
        val elementi = runCatching { json.parseToJsonElement(t).jsonObject["elements"]!!.jsonArray }.getOrNull() ?: return@coroutineScope null
        elementi.map { e ->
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

    /** Dai dati di OpenStreetMap a etichetta, frase e priorità (le regole del CLAUDE.md). */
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
                Descrizione(nome?.let { "M $it" } ?: "Metro", nome?.let { "la metro $it" } ?: "l'ingresso della metro", 3)
            t["railway"] == "station" -> Descrizione(nome ?: "Stazione", nome?.let { "la stazione $it" } ?: "la stazione", 3)
            t["railway"] == "level_crossing" -> Descrizione("Passaggio a livello", "il passaggio a livello", 3)
            t["historic"] != null || t["tourism"] == "artwork" -> {
                val statua = t["artwork_type"] == "statue" || t["memorial"] == "statue" || t["historic"] == "statue"
                val primo = nome?.substringBefore(" ")?.lowercase()
                when {
                    nome != null && primo in setOf("monumento", "statua", "busto", "lapide", "fontana") ->
                        Descrizione(nome, "${if (primo in setOf("statua", "lapide", "fontana")) "la" else "il"} $primo${nome.drop(primo!!.length)}", 3)
                    nome != null -> Descrizione(nome, if (statua) "la statua di $nome" else "il monumento $nome", 3)
                    else -> Descrizione(if (statua) "Statua" else "Monumento", if (statua) "una statua" else "un monumento", if (statua) 3 else 2)
                }
            }
            am == "place_of_worship" -> if (nome == null) Descrizione("Chiesa", "una chiesa", 3) else {
                val primo = nome.substringBefore(" ").lowercase()
                Descrizione(nome, if (primo in setOf("chiesa", "basilica", "parrocchia", "cappella")) "la $primo${nome.drop(primo.length)}" else nome, 3)
            }
            am == "bank" && marchio != null -> Descrizione(marchio, "la banca $marchio", 2)
            am == "hospital" -> Descrizione(nome ?: "Ospedale", nome?.let { "l'ospedale $it" } ?: "l'ospedale", 2)
            (am == "school" || am == "university") && nome != null -> Descrizione(nome, nome, 2)
            (am == "cinema" || am == "theatre") && nome != null -> Descrizione(nome, "il ${if (am == "cinema") "cinema" else "teatro"} $nome", 2)
            am == "post_office" -> Descrizione("Poste", "l'ufficio postale", 2)
            t["shop"] != null && marchio != null -> Descrizione(marchio, marchio, 1)
            else -> null
        }
    }

    /**
     * Aggiunge al percorso i nomi delle vie e i riferimenti visibili (e le tue note).
     * Se OpenStreetMap non risponde, restituisce il percorso com'era.
     */
    /**
     * Hai sbagliato strada: un percorso nuovo e semplice (poche svolte) dalla tua posizione.
     * Se c'è un punto di rientro, passa da lì: così ti riporta sulla strada memorizzata, più avanti.
     */
    suspend fun rientra(ctx: Context, qui: List<Double>, rientro: List<Double>?, p: Percorso, sc: Scelte): Percorso =
        withContext(Dispatchers.IO) {
            val g = chiedi(ctx, qui, p.arrivo.punto, 0, sc, via = rientro)
            prepara(g, Luogo(qui, "La mia posizione"), p.arrivo, "${p.id}-r${System.currentTimeMillis()}")
        }

    suspend fun arricchisci(p: Percorso, note: List<Pair<List<Double>, String>> = emptyList()): Percorso = withContext(Dispatchers.Default) {
        val d = p.dati; val c = d.coordinate
        val prog = progressivo(c)
        val elementi = chiediOsm(c) ?: return@withContext p
        val vie = elementi.filter { it.geometria != null && it.tags.containsKey("highway") }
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
                if (dist > 50) continue
                val desc = descrivi(r.tags) ?: continue
                if (desc.etichetta in usati) continue
                val v = desc.priorita * 100 - dist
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
        p.copy(dati = d.copy(svolte = svolte, viaPartenza = nomi.firstOrNull()))
    }

    @Suppress("unused") private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull
}
