package it.mmaps.app

// MMaps – il collegamento al database (Supabase), lo stesso del sito.

import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.OtpType
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.OTP
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.serialization.Serializable

object Database {
    // Indirizzo del progetto e chiave PUBBLICA (la stessa del sito).
    // Le protezioni del database fanno vedere a ognuno solo le sue righe.
    private const val INDIRIZZO = "https://exdwnfjdolonydyqhcmr.supabase.co"
    private const val CHIAVE_PUBBLICA = "sb_publishable_ste2i-YXJCmkhYCBVI2pkQ_lf5JKfAN"

    val client = createSupabaseClient(INDIRIZZO, CHIAVE_PUBBLICA) {
        install(Auth) {
            // Il link nell'email riapre l'app: mmaps://login
            scheme = "mmaps"
            host = "login"
        }
        install(Postgrest)
    }

    /** Manda l'email con il link per entrare. Il link riapre l'app. */
    suspend fun mandaLink(email: String) {
        client.auth.signInWith(OTP, redirectUrl = "mmaps://login") {
            this.email = email
        }
    }

    /** Entra con il codice di 6 cifre dell'email (se il link non apre l'app). */
    suspend fun entraConCodice(email: String, codice: String) {
        client.auth.verifyEmailOtp(type = OtpType.Email.EMAIL, email = email, token = codice)
    }

    suspend fun esci() = client.auth.signOut()

    /** Gli ultimi percorsi mandati dal sito. */
    suspend fun percorsiRecenti(): List<PercorsoBreve> =
        client.from("percorsi").select(Columns.list("id", "nome", "creato", "svolte", "lunghezza")) {
            order("creato", Order.DESCENDING)
            limit(10)
        }.decodeList()

    /** Un percorso completo, con la linea, le svolte e i riferimenti. */
    suspend fun percorso(id: String): Percorso =
        client.from("percorsi").select {
            filter { eq("id", id) }
        }.decodeSingle()

    @Serializable
    private data class Dispositivo(val token: String)

    /** Salva il "numero" Firebase di questo telefono, per ricevere le notifiche. */
    suspend fun salvaDispositivo(token: String) {
        client.from("dispositivi").upsert(Dispositivo(token)) {
            onConflict = "token"
        }
    }
}
