package it.mmaps.app

// MMaps – i percorsi salvati SUL TELEFONO, per usarli in bici senza internet.
// Per ogni percorso: il file del percorso, le frasi già pronte come audio, la mappa offline.

import android.content.Context
import java.io.File

object Archivio {
    private fun cartella(ctx: Context) = File(ctx.filesDir, "percorsi").apply { mkdirs() }
    private fun cartella(ctx: Context, id: String) = File(cartella(ctx), id)
    private fun fileAudio(ctx: Context, id: String, voce: String, chiave: String) =
        File(cartella(ctx, id), "audio/$voce/$chiave.pcm")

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

    fun audio(ctx: Context, p: Percorso, a: Annuncio, voce: String = Voce.scelta(ctx)) =
        fileAudio(ctx, p.id, voce, a.chiave)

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
        preparaVoce(ctx, p, avanzamento)
        return p
    }

    /** Prepara le frasi audio (anche quando cambi voce). */
    suspend fun preparaVoce(ctx: Context, p: Percorso, avanzamento: (String, Float) -> Unit) {
        val annunci = Frasi.annunci(p)
        annunci.forEachIndexed { i, a ->
            avanzamento("Preparo la voce: frase ${i + 1} di ${annunci.size}", (i + 1f) / annunci.size)
            Voce.prepara(ctx, a.testo, audio(ctx, p, a))
        }
    }

    fun cancella(ctx: Context, id: String) {
        cartella(ctx, id).deleteRecursively()
    }
}
