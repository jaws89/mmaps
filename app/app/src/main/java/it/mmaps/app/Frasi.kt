package it.mmaps.app

// MMaps – le frasi che la voce dice in bici e a piedi.
// Stesse regole del sito (svolte.js), ma pensate per il navigatore:
//   a circa 300 metri: "Tra 300 metri, al semaforo, dove c'è la metro Palestro sulla sinistra, gira a sinistra in corso Venezia."
//   a circa 50 metri:  "Ora gira a sinistra in corso Venezia."

/** Una frase da dire quando arrivi a "km" metri dall'inizio del percorso. */
data class Annuncio(
    val chiave: String,     // nome unico, anche per il file audio
    val km: Double,
    val testo: String,
    val svolta: Int? = null, // a quale svolta si riferisce (per lo schermo)
    val calma: Boolean = false, // detta più piano, con pause lunghe (all'arrivo)
)

object Frasi {
    /** I nomi dei tuoi indirizzi salvati ("Casa", "Ufficio"): li ricorda il telefono, così funziona anche senza internet. */
    @Volatile var nomiSalvati: Set<String> = emptySet()

    fun caricaNomiSalvati(ctx: android.content.Context) {
        nomiSalvati = ctx.getSharedPreferences("mmaps", 0).getStringSet("nomi_salvati", emptySet())!!.toSet()
    }

    fun salvaNomiSalvati(ctx: android.content.Context, nomi: Collection<String>) {
        nomiSalvati = nomi.toSet()
        ctx.getSharedPreferences("mmaps", 0).edit().putStringSet("nomi_salvati", nomi.toSet()).apply()
    }

    /**
     * La frase dell'arrivo, detta con gioia e cambiata ogni volta.
     * Indirizzo salvato: dice il suo nome. Altrimenti: "a destinazione".
     * Per lo stesso percorso, nello stesso giorno, la frase resta uguale (così l'audio preparato prima va bene).
     */
    fun fraseArrivo(nome: String?, seme: Int = 0): String {
        val n = nome?.trim().orEmpty()
        val salvato = n.isNotEmpty() && nomiSalvati.any { it.trim().equals(n, ignoreCase = true) }
        val x = maiuscola(n)
        val scelte = when {
            salvato && n.equals("casa", ignoreCase = true) -> listOf(
                "Perfetto. Sei arrivato a casa. Sano e salvo. Adesso puoi riposarti.",
                "Evviva! Eccoti a casa. È andato tutto bene. Bravo.",
                "Ce l'hai fatta. Sei a casa. Tranquillo, sei arrivato sano e salvo.",
                "Bentornato a casa. Bel giro, davvero. Adesso goditi un po' di riposo.",
                "Ed eccoci. Casa dolce casa. Anche oggi è andata alla grande.",
                "Finalmente a casa. Tutto liscio, come previsto. Te lo sei meritato.",
            )
            salvato -> listOf(
                "Perfetto. Sei arrivato: $x. Sano e salvo. Bel lavoro.",
                "Evviva! Eccoti qui: $x. È andato tutto bene.",
                "Ce l'hai fatta. Sei arrivato: $x. Tranquillo, tutto liscio.",
                "Ci siamo. $x. Sei arrivato sano e salvo. Bravo.",
                "Ed eccoci: $x. Missione compiuta. Bel giro.",
            )
            else -> listOf(
                "Perfetto. Sei arrivato a destinazione. Sano e salvo. Ottimo lavoro.",
                "Ce l'hai fatta. Sei arrivato. È andato tutto bene.",
                "Eccoci qua. Destinazione raggiunta. Tranquillo, sei arrivato.",
                "Evviva! Sei arrivato. E senza perderti. Bravo.",
                "Ci siamo. Sei proprio arrivato. Bel giro, davvero.",
                "Missione compiuta. Sei arrivato a destinazione. Sano e salvo.",
            )
        }
        return scelte[Math.floorMod(seme, scelte.size)]
    }

    /** All'arrivo, dopo una pausa: quanta strada hai fatto e in quanto tempo. */
    fun conti(aPiedi: Boolean, metriFatti: Double, minuti: Int): String {
        val strada = if (metriFatti < 1000) "${maxOf(10, (Math.round(metriFatti / 10) * 10).toInt())} metri"
            else "${String.format(java.util.Locale.ITALIAN, "%.1f", metriFatti / 1000).removeSuffix(",0")} chilometri"
        val tempo = if (minuti == 1) "un minuto" else "$minuti minuti"
        return "${if (aPiedi) "Hai camminato" else "Hai pedalato"} per $strada. Ci hai messo $tempo."
    }

    // Distanze degli avvisi in bici: circa 400 m, 100 m e al momento della svolta (25 m prima, il tempo di dirlo).
    const val LONTANO = 400.0
    const val MEDIO = 100.0
    const val VICINO = 25.0

    // Le cose da dire lungo un rettilineo (le altre tappe servono alle svolte).
    private val TIPI_LUNGO = setOf("incrocio", "riferimento", "costeggia", "attraversa")

    private val TIPI_DI_VIA = setOf(
        "via", "viale", "corso", "piazza", "piazzale", "piazzetta", "largo", "vicolo",
        "strada", "galleria", "ponte", "alzaia", "ripa", "bastioni", "passaggio",
        "cavalcavia", "sottopasso", "rotonda", "stradone", "ciclabile", "pista",
    )

    /** "Via dei Partigiani" → "via dei Partigiani", per dire "gira in via dei Partigiani". */
    fun scritta(nome: String): String {
        val primo = nome.substringBefore(" ")
        return if (primo.lowercase() in TIPI_DI_VIA) primo.lowercase() + nome.drop(primo.length) else nome
    }

    private fun maiuscola(t: String) = t.replaceFirstChar { it.uppercase() }

    fun metri(m: Double): String =
        if (m < 1000) "${maxOf(10, (Math.round(m / 10) * 10).toInt())} metri"
        else "${String.format(java.util.Locale.ITALIAN, "%.1f", m / 1000)} chilometri"

    /** "gira a sinistra in corso Venezia" (il nome solo se la via cambia). */
    fun azione(s: Svolta, viaPrima: String?, grande: String? = null): String {
        val nuovaVia = s.via != null && s.via != viaPrima
        val inVia = if (nuovaVia) " in ${scritta(s.via!!)}" else ""
        // Percorsi salvati prima della 0.9.9 (e quelli del sito): mai "tieni la sinistra" (Codice della strada).
        val testo = when (s.testo) {
            "tieni la sinistra" -> "al bivio segui la strada a sinistra"
            "tieni la destra" -> "al bivio segui la strada a destra"
            else -> s.testo
        }
        val gira = testo + inVia
        return when (grande) {
            "indiretta" -> "mantieni la destra fino all'incrocio. Lì fermati e gira a sinistra$inVia"
            "destra-grande" -> "mantieni la destra. Al prossimo incrocio gira a destra$inVia"
            else -> gira
        }
    }

    /**
     * In bici, la svolta parte da una strada grande o veloce (statale, più corsie)?
     * "indiretta" (a sinistra), "destra-grande" (a destra), altrimenti null.
     */
    fun stradaGrande(p: Percorso, s: Svolta): String? =
        if (p.dati.aPiedi == true) null
        else (p.dati.lungo ?: emptyList()).firstOrNull { it.tipo in TIPI_GRANDE && kotlin.math.abs(it.km - s.km) < 1 }?.tipo

    private val TIPI_GRANDE = setOf("indiretta", "destra-grande")

    /** "in piazza Cavour, al semaforo" */
    fun luogo(s: Svolta): List<String> = buildList {
        s.piazza?.let { add("in ${scritta(it)}") }
        if (s.semaforo != null) add("all'incrocio con il semaforo")
    }

    /** "la metro Palestro sulla sinistra" */
    fun riferimento(s: Svolta): String? = s.riferimento?.let { r ->
        if (r.lato != null) "${r.frase} sulla ${r.lato}" else r.frase
    }

    /** "via Padova", "via Padova e via Arquà", "via Padova, via Arquà e viale Monza" */
    private fun elenco(nomi: List<String>): String =
        if (nomi.size <= 1) nomi.joinToString() else nomi.dropLast(1).joinToString(", ") + " e " + nomi.last()

    /** Tutte le frasi del percorso, in ordine di strada. */
    fun annunci(p: Percorso): List<Annuncio> {
        val d = p.dati
        val piedi = d.aPiedi == true
        // Bici: avvisi a circa 300 e 50 metri. A piedi: a circa 50 e 15 metri.
        val lontano = if (piedi) 50.0 else LONTANO
        val vicinoM = if (piedi) 15.0 else VICINO
        val margine = if (piedi) 30.0 else 100.0
        // Spazio minimo tra due frasi lungo il rettilineo (a piedi vai piano, in bici più veloce).
        val spazio = if (piedi) 40.0 else 150.0
        val lista = mutableListOf<Annuncio>()
        var viaPrima = d.viaPartenza
        val totale = d.lunghezza.takeIf { it > 0 } ?: p.lunghezza.toDouble()
        val tappe = d.lungo ?: emptyList()

        val costeggiDetti = mutableSetOf<Tappa>()

        /** Le frasi lungo un rettilineo, tra "da" e "a" (metri dall'inizio). */
        fun rettilineo(chiave: String, da: Double, a: Double, via: String?, ultimo: Boolean = false,
                       spalle: String? = null, fondo: String? = null) {
            // Un tratto lungo l'acqua (o un parco) che è cominciato prima della svolta vale anche qui, se non l'abbiamo già detto.
            val dentro = tappe.filter {
                it.tipo in TIPI_LUNGO && it.km < a &&
                    (it.km > da || (it.tipo == "costeggia" && (it.fine ?: it.km) > da + 60 && it !in costeggiDetti))
            }
            // Appena inizia il tratto: quanto è lungo e che vie attraversi.
            val lungo = a - da
            val incroci = dentro.filter { it.tipo == "incrocio" }.map { it.testo }.distinct()
            val dritto = lungo > (if (piedi) 120.0 else 400.0)
            if (dritto) {
                val frase = buildString {
                    // Quello che hai appena passato, per capire che sei sulla strada giusta.
                    spalle?.let { append("Bene. ${maiuscola(it)} ora è alle tue spalle. ") }
                    append("Adesso sempre dritto, per ${metri(lungo)}")
                    if (via != null && da > 0) append(", su ${scritta(via)}")
                    append(".")
                    if (incroci.isNotEmpty()) append(" Incontrerai ${elenco(incroci.take(3))}.")
                    fondo?.let { append(" In fondo trovi una strada grande: $it.") }
                }
                lista += Annuncio("$chiave-dritto", da + (if (da > 0) 20.0 else 0.0), frase)
            } else if (spalle != null && lungo > lontano + margine + (if (piedi) 30.0 else 80.0)) {
                lista += Annuncio("$chiave-spalle", da + (if (piedi) 15.0 else 30.0), "Bene. ${maiuscola(spalle)} ora è alle tue spalle.")
            }
            // Durante il tratto: acqua, parchi, ferrovia, vie da attraversare e riferimenti da vedere.
            // Prima si scelgono le cose più importanti (l'acqua, i luoghi che non cambiano), poi le altre,
            // lasciando sempre un po' di spazio tra una frase e l'altra.
            val primoMomento = da + (if (piedi) 20.0 else 40.0)
            // Prima della svolta lasciamo spazio ai suoi avvisi; nell'ultimo tratto si arriva fino all'arrivo.
            val limite = if (ultimo) a else a - lontano - margine / 2
            class Candidato(val n: Int, val t: Tappa, val presto: Double, val tardi: Double, val peso: Int)
            val candidati = dentro.withIndex().mapNotNull { (n, t) ->
                if (!piedi && t.tipo == "riferimento" && t.priorita < 2) return@mapNotNull null
                val presto = when (t.tipo) {
                    "costeggia" -> maxOf(t.km, da) + 10
                    "incrocio", "attraversa" -> t.km - (if (piedi) 25.0 else 80.0)
                    else -> t.km - (if (piedi) 35.0 else 120.0)
                }
                // Se serve, una frase può slittare un po' più tardi (sempre prima di arrivarci).
                val tardi = when (t.tipo) {
                    "costeggia" -> minOf(presto + 100, t.fine ?: (presto + 100))
                    "attraversa" -> t.km - 10
                    "incrocio" -> t.km - (if (piedi) 10.0 else 40.0)
                    else -> t.km - (if (piedi) 15.0 else 50.0)
                }
                val peso = when (t.tipo) { "costeggia", "attraversa" -> 5; "incrocio" -> if (piedi) 3 else 2; else -> t.priorita }
                Candidato(n, t, presto, tardi, peso)
            }
            val scelti = mutableListOf<Pair<Double, Candidato>>()
            for (c in candidati.sortedWith(compareByDescending<Candidato> { it.peso }.thenBy { it.t.km })) {
                // La stessa cosa (per esempio "la fermata del tram") una volta sola per tratto.
                if (scelti.any { it.second.t.testo == c.t.testo }) continue
                var q = maxOf(c.presto, primoMomento)
                val fine = minOf(maxOf(c.tardi, c.presto), limite)
                while (q <= fine) {
                    val vicino = scelti.firstOrNull { kotlin.math.abs(it.first - q) < spazio } ?: break
                    q = vicino.first + spazio
                }
                if (q <= fine) scelti += q to c
            }
            for ((quando, c) in scelti) {
                val t = c.t
                val frase = when {
                    t.tipo == "costeggia" && (t.testo.startsWith("il parco") || t.testo.startsWith("il giardino") || t.testo.startsWith("i giardini")) ->
                        "Sulla ${t.lato} hai ${t.testo}."
                    t.tipo == "costeggia" -> "Ora costeggi ${t.testo}, sulla ${t.lato}."
                    t.tipo == "attraversa" -> "Attraversi ${t.testo}, sul ponte."
                    t.tipo == "incrocio" && piedi -> "Attraversa ${t.testo}. Poi sempre dritto."
                    t.tipo == "incrocio" -> "Passi ${t.testo}. Continua dritto."
                    else -> "Sei sulla strada giusta: tra poco vedrai ${t.testo}" + (t.lato?.let { " sulla $it" } ?: "") + "."
                }
                lista += Annuncio("$chiave-lungo-${c.n}", quando, frase)
                if (t.tipo == "costeggia") costeggiDetti += t
            }
        }

        // Partenza
        val inizio = if (d.viaPartenza != null) "Si parte da ${scritta(d.viaPartenza)}. Buon viaggio!" else "Si parte. Buon viaggio!"
        lista += Annuncio("inizio", 0.0, inizio)

        d.svolte.forEachIndexed { i, s ->
            val viaTratto = viaPrima
            val viaPrimaSvolta = viaPrima
            if (s.via != null) viaPrima = s.via
            // L'incrocio grande (3 vie o più) e la strada grande in cui entri: li calcola il telefono (tappe).
            val grandeIncrocio = tappe.any { it.tipo == "nodo" && kotlin.math.abs(it.km - s.km) < 1 }
            val luogo = when {
                !grandeIncrocio -> luogo(s)
                s.semaforo != null -> luogo(s).map { if (it == "all'incrocio con il semaforo") "al semaforo del grande incrocio" else it }
                else -> luogo(s) + "al grande incrocio"
            }
            val rif = riferimento(s)
            val grande = stradaGrande(p, s)
            val azione = azione(s, viaPrimaSvolta, grande)
            val inizioTratto = if (i == 0) 0.0 else d.svolte[i - 1].km
            rettilineo("tratto-$i", inizioTratto, s.km, viaTratto,
                spalle = d.svolte.getOrNull(i - 1)?.riferimento?.frase,
                fondo = tappe.firstOrNull { it.tipo == "grande" && kotlin.math.abs(it.km - s.km) < 1 }?.testo)

            // Che incrocio è: piazza, semaforo, grande incrocio. Se non sappiamo niente, almeno "all'incrocio".
            val svoltaVera = s.testo.startsWith("gira") || s.testo.startsWith("fai una svolta") || s.testo.startsWith("esci")
            val dove = luogo.ifEmpty { if (svoltaVera && grande == null) listOf("all'incrocio") else emptyList() }.joinToString(", ")
            // Quello che VEDRAI: "Sulla destra vedrai il distributore Eni."
            val vedrai = s.riferimento?.let { r -> if (r.lato != null) "Sulla ${r.lato} vedrai ${r.frase}." else "Vedrai ${r.frase}." }
            fun tra(m: Double) = "Tra ${metri(m)}" + (if (dove.isNotEmpty()) ", $dove" else "") + ", $azione."
            val tratto = s.km - inizioTratto
            var detta = false

            // 1. Lontano (in bici 400 metri, a piedi 50): dove, cosa fare e cosa vedrai.
            if (tratto > lontano + margine) {
                lista += Annuncio("svolta-$i-lontano", s.km - lontano, tra(lontano) + (vedrai?.let { " $it" } ?: ""), i)
                detta = true
            }
            // 2. A 100 metri (solo in bici): di nuovo, più corto. Se è il primo avviso, completo.
            if (!piedi && tratto > MEDIO + 40) {
                val frase = if (detta) "Tra ${metri(MEDIO)}, $azione" + (if (grande == null && s.riferimento != null) ", dove c'è ${s.riferimento.frase}" else "") + "."
                    else tra(MEDIO) + (vedrai?.let { " $it" } ?: "")
                lista += Annuncio("svolta-$i-medio", s.km - MEDIO, frase, i)
                detta = true
            }
            // 3. Al momento della svolta: corto ("Ora gira a destra."), il nome della via l'hai già sentito.
            val vicino = if (detta) when (grande) {
                "indiretta" -> "Ora fermati e gira a sinistra."
                "destra-grande" -> "Ora gira a destra."
                else -> "Ora ${azione(s, s.via)}."
            } else {
                // Tratto corto: è l'unico avviso, quindi completo. "Ora, all'incrocio, gira a sinistra in viale Gorizia. Sulla sinistra vedrai…"
                (if (dove.isNotEmpty()) "Ora, $dove, $azione." else "Ora $azione.") + (vedrai?.let { " $it" } ?: "")
            }
            lista += Annuncio("svolta-$i-vicino", maxOf(inizioTratto, s.km - vicinoM), vicino, i)
        }
        // L'ultimo tratto, fino all'arrivo.
        rettilineo("tratto-fine", d.svolte.lastOrNull()?.km ?: 0.0, totale - 30, viaPrima, ultimo = true,
            spalle = d.svolte.lastOrNull()?.riferimento?.frase)

        lista += Annuncio("arrivo", maxOf(0.0, totale - 30), fraseArrivo(p.arrivo.nome, p.id.hashCode() + java.time.LocalDate.now().toEpochDay().toInt()), calma = true)
        return lista.sortedBy { it.km }
    }
}
