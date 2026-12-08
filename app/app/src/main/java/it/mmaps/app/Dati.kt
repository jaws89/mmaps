package it.mmaps.app

// MMaps – i dati di un percorso, come li salva il sito nel database (tabella "percorsi").

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

val json = Json {
    ignoreUnknownKeys = true // il sito può aggiungere campi nuovi: li ignoriamo
    explicitNulls = false
    coerceInputValues = true
}

/** Una riga della barra "Percorsi recenti". */
@Serializable
data class PercorsoBreve(
    val id: String,
    val nome: String,
    val creato: String,
    val svolte: Int,
    val lunghezza: Int,
)

/** Il percorso completo, scaricato dal database e salvato sul telefono. */
@Serializable
data class Percorso(
    val id: String,
    val nome: String,
    val creato: String,
    val svolte: Int,
    val lunghezza: Int,
    val partenza: Luogo,
    val arrivo: Luogo,
    val dati: DatiPercorso,
)

@Serializable
data class Luogo(val punto: List<Double>, val nome: String? = null)

@Serializable
data class DatiPercorso(
    val coordinate: List<List<Double>>, // [lon, lat]
    val svolte: List<Svolta>,
    val viaPartenza: String? = null,
    val finale: Double = 0.0,
    val contate: Int = 0,
    val leggere: Int = 0,
    val lunghezza: Double = 0.0,
    val aPiedi: Boolean? = null,        // null = percorso vecchio o dal sito: vale la scelta del telefono
    val lungo: List<Tappa>? = null,     // incroci e riferimenti lungo i rettilinei
    val lungoVersione: Int? = null,     // 2 = con le svolte indirette (Codice della strada in bici)
) {
    /** "lungo" è aggiornato (altrimenti si ricalcola quando apri il percorso). */
    val lungoAggiornato get() = lungo != null && (lungoVersione ?: 1) >= LUNGO_VERSIONE
}

const val LUNGO_VERSIONE = 2

/** Una cosa che incontri lungo un rettilineo: una via da attraversare o un riferimento. */
@Serializable
data class Tappa(
    val km: Double,                  // metri dall'inizio del percorso
    val tipo: String,                // "incrocio", "riferimento", "nodo" (grande incrocio), "grande" (strada grande), "costeggia" (acqua, parco, ferrovia), "attraversa" (acqua)
    val testo: String,               // "via Padova" oppure "il distributore Eni"
    val lato: String? = null,        // "destra" / "sinistra" (solo riferimenti)
    val priorita: Int = 0,
    val fine: Double? = null,        // dove finisce (solo "costeggia")
)

@Serializable
data class Svolta(
    val punto: List<Double>,
    val km: Double,          // metri dall'inizio del percorso
    val testo: String,       // "gira a sinistra"
    val dopo: Double,        // metri dalla svolta precedente
    val angolo: Double? = null,
    val rotonda: Boolean = false,
    val leggera: Boolean = false,
    val numero: Int? = null,
    val via: String? = null,
    val riferimento: Riferimento? = null,
    val semaforo: JsonElement? = null,
    val piazza: String? = null,
)

@Serializable
data class Riferimento(
    val etichetta: String,
    val frase: String,
    val lato: String? = null,
    val punto: List<Double>? = null,
    val personale: Boolean = false,
)
