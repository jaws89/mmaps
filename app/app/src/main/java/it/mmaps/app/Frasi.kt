package it.mmaps.app

// MMaps – le frasi che la voce dice in bici.
// Stesse regole del sito (svolte.js), ma pensate per il navigatore:
//   a circa 300 metri: "Tra 300 metri, al semaforo, dove c'è la metro Palestro sulla sinistra, gira a sinistra in corso Venezia."
//   a circa 50 metri:  "Ora gira a sinistra in corso Venezia."

/** Una frase da dire quando arrivi a "km" metri dall'inizio del percorso. */
data class Annuncio(
    val chiave: String,     // nome unico, anche per il file audio
    val km: Double,
    val testo: String,
    val svolta: Int? = null, // a quale svolta si riferisce (per lo schermo)
)

object Frasi {
    // Distanze degli avvisi in bici (CLAUDE.md): circa 300 m e 50 m prima della svolta.
    const val LONTANO = 300.0
    const val VICINO = 50.0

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
    fun azione(s: Svolta, viaPrima: String?): String {
        val nuovaVia = s.via != null && s.via != viaPrima
        return s.testo + if (nuovaVia) " in ${scritta(s.via!!)}" else ""
    }

    /** "in piazza Cavour, al semaforo" */
    fun luogo(s: Svolta): List<String> = buildList {
        s.piazza?.let { add("in ${scritta(it)}") }
        if (s.semaforo != null) add("al semaforo")
    }

    /** "la metro Palestro sulla sinistra" */
    fun riferimento(s: Svolta): String? = s.riferimento?.let { r ->
        if (r.lato != null) "${r.frase} sulla ${r.lato}" else r.frase
    }

    /** Tutte le frasi del percorso, in ordine. */
    fun annunci(p: Percorso): List<Annuncio> {
        val d = p.dati
        val lista = mutableListOf<Annuncio>()
        var viaPrima = d.viaPartenza
        val prima = d.svolte.firstOrNull()

        // Partenza
        val inizio = buildString {
            append(if (d.viaPartenza != null) "Parti da ${scritta(d.viaPartenza)}." else "Si parte.")
            if (prima != null && prima.dopo > LONTANO + 100) append(" Prosegui dritto per ${metri(prima.dopo)}.")
        }
        lista += Annuncio("inizio", 0.0, inizio)

        d.svolte.forEachIndexed { i, s ->
            val azione = azione(s, viaPrima)
            if (s.via != null) viaPrima = s.via
            val luogo = luogo(s)
            val rif = riferimento(s)
            val inizioTratto = if (i == 0) 0.0 else d.svolte[i - 1].km

            // Avviso lontano: solo se il tratto è abbastanza lungo.
            if (s.km - inizioTratto > LONTANO + 100) {
                val pezzi = mutableListOf("Tra ${metri(LONTANO)}")
                pezzi += luogo
                rif?.let { pezzi += "dove c'è $it" }
                lista += Annuncio("svolta-$i-lontano", s.km - LONTANO, "${pezzi.joinToString(", ")}, $azione.", i)
            }
            // Avviso vicino: "Ora gira a sinistra in corso Venezia."
            val vicino = buildString {
                append("Ora ")
                append(azione)
                if (luogo.isNotEmpty() && s.km - inizioTratto <= LONTANO + 100) append(", ${luogo.joinToString(", ")}")
                if (rif != null && s.km - inizioTratto <= LONTANO + 100) append(", dove c'è $rif")
                append(".")
            }
            lista += Annuncio("svolta-$i-vicino", maxOf(inizioTratto, s.km - VICINO), vicino, i)
        }

        val totale = d.lunghezza.takeIf { it > 0 } ?: p.lunghezza.toDouble()
        lista += Annuncio("arrivo", maxOf(0.0, totale - 30), "Sei arrivato. ${maiuscola(p.arrivo.nome ?: "")}".trim())
        return lista
    }
}
