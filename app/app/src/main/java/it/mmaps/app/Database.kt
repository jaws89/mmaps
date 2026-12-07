package it.mmaps.app

// MMaps – il collegamento al database (Supabase), lo stesso del sito.

import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.FlowType
import io.github.jan.supabase.auth.OtpType
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.OTP
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.serialization.Serializable

object Database {
    // Indirizzo del progetto e chiave PUBBLICA (la stessa del sito).
    // Le protezioni del database fanno vedere a ognuno solo le sue righe.
    private const val INDIRIZZO = "https://exdwnfjdolonydyqhcmr.supabase.co"
    private const val CHIAVE_PUBBLICA = "sb_publishable_ste2i-YXJCmkhYCBVI2pkQ_lf5JKfAN"
    private const val PAGINA_APRI_APP = "https://jaws89.github.io/mmaps/apri-app.html"

    val client = createSupabaseClient(INDIRIZZO, CHIAVE_PUBBLICA) {
        install(Auth) {
            // Il link nell'email apre la pagina "Apri l'app" del sito, che riapre l'app: mmaps://login?code=…
            scheme = "mmaps"
            host = "login"
            // "PKCE": il link porta un codice, che solo questa app può trasformare in accesso.
            flowType = FlowType.PKCE
        }
        install(Postgrest)
    }

    /** Manda l'email con il link per entrare. Il link riapre l'app. */
    suspend fun mandaLink(email: String) {
        // Android non apre un'app da solo quando un link "rimbalza": per questo il link
        // passa da una pagina con il pulsante "Apri l'app" (sito/apri-app.html).
        client.auth.signInWith(OTP, redirectUrl = PAGINA_APRI_APP) {
            this.email = email
        }
    }

    /** Entra con il codice di 6 cifre dell'email (se il link non apre l'app). */
    suspend fun entraConCodice(email: String, codice: String) {
        client.auth.verifyEmailOtp(type = OtpType.Email.EMAIL, email = email, token = codice)
    }

    suspend fun esci() = client.auth.signOut()

    /** Cancella l'account e tutti i dati nel database (funzione elimina_utente), poi quelli sul telefono. */
    suspend fun eliminaUtente(ctx: android.content.Context) {
        client.postgrest.rpc("elimina_utente")
        java.io.File(ctx.filesDir, "percorsi").deleteRecursively()
        runCatching { client.auth.signOut(io.github.jan.supabase.auth.SignOutScope.LOCAL) }
    }

    /** Gli ultimi percorsi mandati dal sito. */
    suspend fun percorsiRecenti(): List<PercorsoBreve> =
        client.from("percorsi").select(Columns.list("id", "nome", "creato", "svolte", "lunghezza")) {
            order("creato", Order.DESCENDING)
            limit(10)
        }.decodeList()

    /** Elimina un percorso dal database: sparisce anche dal sito. */
    suspend fun eliminaPercorso(id: String) {
        client.from("percorsi").delete { filter { eq("id", id) } }
    }

    /** Un percorso completo, con la linea, le svolte e i riferimenti. */
    suspend fun percorso(id: String): Percorso =
        client.from("percorsi").select {
            filter { eq("id", id) }
        }.decodeSingle()

    /** I tuoi preferiti ("Casa"), per la ricerca nell'app. */
    suspend fun preferiti(): List<Preferito> =
        client.from("preferiti").select(Columns.list("id", "nome", "punto", "indirizzo")).decodeList()

    @Serializable
    private data class NuovoPreferito(val nome: String, val punto: List<Double>, val indirizzo: String?)

    /** Salva un preferito ("Casa"). Un nome già usato viene sostituito, come sul sito. */
    suspend fun aggiungiPreferito(nome: String, punto: List<Double>, indirizzo: String?): Preferito {
        client.from("preferiti").delete { filter { ilike("nome", nome) } }
        return client.from("preferiti")
            .insert(NuovoPreferito(nome, punto, indirizzo?.take(120))) { select(Columns.list("id", "nome", "punto", "indirizzo")) }
            .decodeSingle()
    }

    suspend fun togliPreferito(id: String) {
        client.from("preferiti").delete { filter { eq("id", id) } }
    }

    @Serializable
    data class Nota(val testo: String, val punto: List<Double>, val id: String = "")

    /** Le tue note ("il cancello rosso"): valgono come riferimenti. */
    suspend fun note(): List<Nota> = client.from("note").select(Columns.list("id", "testo", "punto")).decodeList()

    @Serializable
    private data class NuovaNota(val testo: String, val punto: List<Double>)

    suspend fun aggiungiNota(testo: String, punto: List<Double>): Nota =
        client.from("note").insert(NuovaNota(testo.take(40), punto)) { select(Columns.list("id", "testo", "punto")) }.decodeSingle()

    suspend fun togliNota(id: String) {
        client.from("note").delete { filter { eq("id", id) } }
    }

    @Serializable
    private data class Dispositivo(val token: String)

    /** Salva il "numero" Firebase di questo telefono, per ricevere le notifiche. */
    suspend fun salvaDispositivo(token: String) {
        client.from("dispositivi").upsert(Dispositivo(token)) {
            onConflict = "token"
        }
    }
}
