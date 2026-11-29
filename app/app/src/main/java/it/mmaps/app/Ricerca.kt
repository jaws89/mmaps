package it.mmaps.app

// MMaps – la ricerca degli indirizzi nell'app: stesse regole del sito (mappa.js).
//   - prima i tuoi preferiti ("Casa"), poi Milano, poi i comuni vicini;
//   - prima gli indirizzi con il civico, poi le vie, poi negozi e luoghi;
//   - niente fermate di bus e tram (confondono).
// Usa Photon, basato su OpenStreetMap, gratuito.

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.coroutines.resume
import kotlin.math.cos
import kotlin.math.hypot

/** Un luogo trovato: titolo grande, dettaglio piccolo sotto (comune o indirizzo). */
data class LuogoTrovato(
    val punto: List<Double>,   // [lon, lat]
    val titolo: String,
    val dettaglio: String,
    val nome: String = titolo, // cosa scrivere nel campo dopo la scelta
    val comune: String = "",
    val ordine: Int = 1,
)

@Serializable
data class Preferito(val id: String, val nome: String, val punto: List<Double>, val indirizzo: String? = null)

object Ricerca {
    private val MILANO = listOf(9.19, 45.464)
    private const val ZONA_MILANO = "8.7,45.2,9.6,45.8"
    private val DA_SALTARE = setOf("bus_stop", "platform", "stop_position", "tram_stop", "stop")

    private fun distanzaDaMilano(p: List<Double>) =
        hypot((p[0] - MILANO[0]) * 78000, (p[1] - MILANO[1]) * 111000)

    /** Testo → richiesta web → testo della risposta. */
    fun scarica(indirizzo: String, corpo: String? = null, tipo: String = "application/x-www-form-urlencoded", attesa: Int = 15000): String {
        val c = URL(indirizzo).openConnection() as HttpURLConnection
        c.connectTimeout = attesa
        c.readTimeout = attesa
        c.setRequestProperty("User-Agent", "MMaps/0.5 (navigatore per bici)")
        if (corpo != null) {
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", tipo)
            c.outputStream.use { it.write(corpo.toByteArray()) }
        }
        val codice = c.responseCode
        val testo = (if (codice in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.readText() ?: ""
        if (codice !in 200..299) throw RuntimeException("http $codice: ${testo.take(200)}")
        return testo
    }

    fun codifica(s: String): String = URLEncoder.encode(s, "UTF-8")

    /** Fino a 6 luoghi per il testo scritto, con i preferiti in cima. */
    suspend fun suggerisci(testo: String, preferiti: List<Preferito>): List<LuogoTrovato> = withContext(Dispatchers.IO) {
        val t = testo.trim()
        val miei = preferiti.filter { it.nome.lowercase().startsWith(t.lowercase()) }
            .map { LuogoTrovato(it.punto, it.nome, it.indirizzo ?: "Preferito", it.nome, ordine = -1) }
        if (t.length < 3) return@withContext miei

        val url = "https://photon.komoot.io/api/?q=${codifica(t)}&lat=${MILANO[1]}&lon=${MILANO[0]}&bbox=$ZONA_MILANO&limit=12"
        val dati = runCatching { json.parseToJsonElement(scarica(url, attesa = 8000)).jsonObject }.getOrNull()
            ?: return@withContext miei
        val visti = mutableSetOf<String>()
        val luoghi = mutableListOf<LuogoTrovato>()
        for (f in dati["features"]?.jsonArray ?: emptyList()) {
            val p = f.jsonObject["properties"]?.jsonObject ?: continue
            fun s(k: String) = p[k]?.jsonPrimitive?.contentOrNull
            if (s("osm_value") in DA_SALTARE) continue
            val coord = f.jsonObject["geometry"]!!.jsonObject["coordinates"]!!.jsonArray.map { it.jsonPrimitive.double }
            val strada = s("street"); val civico = s("housenumber"); val nome = s("name"); val tipo = s("type")
            val indirizzo = strada?.let { if (civico != null) "$it $civico" else it }
            val comune = s("city") ?: s("town") ?: s("village") ?: s("county") ?: ""
            val candidati = mutableListOf<LuogoTrovato>()
            when {
                tipo == "house" && nome == null && indirizzo != null ->
                    candidati += LuogoTrovato(coord, indirizzo, comune, indirizzo, comune, 0)
                nome != null -> {
                    val ordine = if (tipo == "street") 1 else 2
                    val dettaglio = if (indirizzo != null && tipo == "house") "$indirizzo, $comune" else comune
                    // Un negozio con il civico: offriamo anche l'indirizzo da solo.
                    if (ordine == 2 && strada != null && civico != null) {
                        candidati += LuogoTrovato(coord, "$strada $civico", comune, "$strada $civico", comune, 0)
                    }
                    candidati += LuogoTrovato(coord, nome, dettaglio, nome, comune, ordine)
                }
            }
            for (c in candidati) {
                if (visti.add((c.titolo + "|" + c.dettaglio).lowercase())) luoghi += c
            }
        }
        val milano = luoghi.filter { it.comune == "Milano" }.sortedBy { it.ordine }
        val altri = luoghi.filter { it.comune != "Milano" }
            .sortedWith(compareBy({ it.ordine }, { distanzaDaMilano(it.punto) }))
        (miei + milano + altri).take(6)
    }

    /** Dove sono adesso (GPS). null se non si trova in pochi secondi. */
    @SuppressLint("MissingPermission")
    suspend fun posizioneAttuale(ctx: Context): List<Double>? {
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        // Prima l'ultima posizione nota (istantanea), se è recente.
        val ultima = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
        if (ultima != null && System.currentTimeMillis() - ultima.time < 2 * 60 * 1000) {
            return listOf(ultima.longitude, ultima.latitude)
        }
        val nuova: Location? = withTimeoutOrNull(12000) {
            suspendCancellableCoroutine { cont ->
                val annulla = CancellationSignal()
                cont.invokeOnCancellation { annulla.cancel() }
                val fornitore = if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) LocationManager.GPS_PROVIDER
                    else LocationManager.NETWORK_PROVIDER
                if (Build.VERSION.SDK_INT >= 30) {
                    lm.getCurrentLocation(fornitore, annulla, ctx.mainExecutor) { cont.resume(it) }
                } else {
                    @Suppress("DEPRECATION")
                    lm.requestSingleUpdate(fornitore, { cont.resume(it) }, android.os.Looper.getMainLooper())
                }
            }
        }
        return (nuova ?: ultima)?.let { listOf(it.longitude, it.latitude) }
    }

    /** Il nome della via dove sei (per scriverlo nel campo "Da"). */
    suspend fun nomeDelPunto(punto: List<Double>): String? = withContext(Dispatchers.IO) {
        runCatching {
            val url = "https://photon.komoot.io/reverse?lon=${punto[0]}&lat=${punto[1]}&limit=1"
            val f = json.parseToJsonElement(scarica(url, attesa = 6000)).jsonObject["features"]!!.jsonArray.first().jsonObject
            val p = f["properties"]!!.jsonObject
            fun s(k: String) = p[k]?.jsonPrimitive?.contentOrNull
            val strada = s("street") ?: s("name")
            val civico = s("housenumber")
            strada?.let { if (civico != null) "$it $civico" else it }
        }.getOrNull()
    }

    @Suppress("unused")
    private fun JsonObject.testo(k: String) = this[k]?.jsonPrimitive?.contentOrNull
    @Suppress("unused")
    private fun mLon(lat: Double) = 111320.0 * cos(Math.toRadians(lat))
}
