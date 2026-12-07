package it.mmaps.app

// MMaps – i percorsi salvati SUL TELEFONO, per usarli in bici senza internet.
// Per ogni percorso: il file del percorso, le frasi già pronte come audio, la mappa offline.

import android.content.Context
import java.io.File

object Archivio {
    private fun cartella(ctx: Context) = File(ctx.filesDir, "percorsi").apply { mkdirs() }
    private fun cartella(ctx: Context, id: String) = File(cartella(ctx), id)
    // Il nome del file contiene la versione della voce (v2: più lenta, con pause) e un "riassunto" del testo: se la frase cambia
    // (per esempio arrivano i nomi delle vie), si prepara un audio nuovo.
    private fun fileAudio(ctx: Context, id: String, voce: String, chiave: String, testo: String) =
        File(cartella(ctx, id), "audio/$voce/$chiave-v2-${Integer.toHexString(testo.hashCode())}.pcm")

    /** Salva sul telefono un percorso calcolato dall'app (o aggiornato con nomi e riferimenti). */
    fun salva(ctx: Context, p: Percorso) {
        val dir = cartella(ctx, p.id).apply { mkdirs() }
        File(dir, "percorso.json").writeText(json.encodeToString(Percorso.serializer(), p))
    }

    /** Il percorso già sul telefono, oppure null. */
    fun carica(ctx: Context, id: String): Percorso? {
        val f = File(cartella(ctx, id), "percorso.json")
        if (!f.exists()) return null
        return runCatching { json.decodeFromString<Percorso>(f.readText()) }.getOrNull()
    }

    /** Tutti i percorsi sul telefono, dal più nuovo. */
    fun locali(ctx: Context): List<Percorso> =
        (cartella(ctx).listFiles() ?: emptyArray())
            .mapNotNull { carica(ctx, it.name) }
            .sortedByDescending { it.creato }

    fun audio(ctx: Context, p: Percorso, a: Annuncio, voce: String = Voce.chiave(ctx)) =
        fileAudio(ctx, p.id, voce, a.chiave, a.testo)

    /** Le frasi audio di questo percorso sono tutte pronte, per la voce scelta? */
    fun pronto(ctx: Context, p: Percorso): Boolean =
        Frasi.annunci(p).all { audio(ctx, p, it).exists() }

    /**
     * Scarica il percorso dal database e prepara tutto per la bici.
     * avanzamento(testo, parte 0..1) per dire a che punto siamo.
     */
    suspend fun scarica(ctx: Context, id: String, avanzamento: (String, Float) -> Unit): Percorso {
        avanzamento("Scarico il percorso…", 0f)
        val p = carica(ctx, id) ?: Database.percorso(id).also { nuovo ->
            val dir = cartella(ctx, id).apply { mkdirs() }
            File(dir, "percorso.json").writeText(json.encodeToString(Percorso.serializer(), nuovo))
        }
        // La voce NON si prepara qui: si prepara mentre parti, frase per frase (vedi Navigatore).
        return p
    }

    /** Prepara le frasi audio (anche quando cambi voce). */
    suspend fun preparaVoce(ctx: Context, p: Percorso, avanzamento: (String, Float) -> Unit) {
        val annunci = Frasi.annunci(p)
        annunci.forEachIndexed { i, a ->
            avanzamento("Preparo la voce: frase ${i + 1} di ${annunci.size}", (i + 1f) / annunci.size)
            Voce.prepara(ctx, a.testo, audio(ctx, p, a), calma = a.calma)
        }
    }

    fun cancella(ctx: Context, id: String) {
        cartella(ctx, id).deleteRecursively()
    }
}
