package it.mmaps.app

// MMaps – la voce del navigatore sul telefono: voci Piper con sherpa-onnx, senza internet.
//
// Il telefono (Samsung A12) non è veloce: per questo le frasi di un percorso
// si preparano TUTTE quando lo scarichi, e si salvano come file audio.
// In bici la voce parla subito, senza aspettare.

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import kotlin.coroutines.resume

data class VoceInfo(val id: String, val nome: String, val descrizione: String)

object Voce {
    /** Le voci dentro l'app (cartella assets/voci). Per ora solo Serena, per tenere l'app leggera.
     *  Paola (cartella app/voci-extra) tornerà come voce da scaricare. */
    val VOCI = listOf(
        VoceInfo("serena", "Serena", "donna"),
    )
    private const val PREFERENZE = "mmaps"
    private const val CHIAVE_VOCE = "voce"

    private var tts: OfflineTts? = null
    private var ttsVoce: String? = null
    private val lucchetto = Mutex() // una frase alla volta: sherpa-onnx non ama due lavori insieme
    private var traccia: AudioTrack? = null

    fun scelta(ctx: Context): String {
        val salvata = ctx.getSharedPreferences(PREFERENZE, 0).getString(CHIAVE_VOCE, "serena")
        // Una voce che non c'è più nell'app (per esempio Paola nella versione leggera): torna Serena.
        return if (VOCI.any { it.id == salvata }) salvata!! else "serena"
    }

    fun scegli(ctx: Context, id: String) =
        ctx.getSharedPreferences(PREFERENZE, 0).edit().putString(CHIAVE_VOCE, id).apply()

    // --- Le regole di pronuncia (espeak-ng-data) vanno copiate fuori dall'app una volta ---
    private fun copiaRegole(ctx: Context): File {
        val dest = File(ctx.filesDir, "espeak-ng-data")
        val segno = File(dest, ".copiato-v1")
        if (segno.exists()) return dest
        fun copia(percorso: String, verso: File) {
            val figli = ctx.assets.list(percorso) ?: emptyArray()
            if (figli.isEmpty()) {
                verso.parentFile?.mkdirs()
                ctx.assets.open(percorso).use { i -> verso.outputStream().use { o -> i.copyTo(o) } }
            } else {
                verso.mkdirs()
                figli.forEach { copia("$percorso/$it", File(verso, it)) }
            }
        }
        copia("espeak-ng-data", dest)
        segno.writeText("ok")
        return dest
    }

    private fun motore(ctx: Context, id: String): OfflineTts {
        if (tts != null && ttsVoce == id) return tts!!
        tts?.release()
        val regole = copiaRegole(ctx)
        val config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(
                    model = "voci/$id/modello.onnx",
                    tokens = "voci/$id/tokens.txt",
                    dataDir = regole.absolutePath,
                ),
                numThreads = 2,
                debug = false,
            ),
        )
        tts = OfflineTts(assetManager = ctx.assets, config = config)
        ttsVoce = id
        return tts!!
    }

    /** Prepara una frase e la salva come file audio (se non c'è già). */
    suspend fun prepara(ctx: Context, testo: String, file: File, voce: String = scelta(ctx)) =
        withContext(Dispatchers.Default) {
            if (file.exists() && file.length() > 44) return@withContext
            lucchetto.withLock {
                val audio = motore(ctx, voce).generate(text = testo, sid = 0, speed = 1.0f)
                scriviAudio(file, audio.samples, audio.sampleRate)
            }
        }

    // File audio semplice: frequenza (int) + numero di campioni (int) + campioni (short).
    private fun scriviAudio(file: File, campioni: FloatArray, frequenza: Int) {
        file.parentFile?.mkdirs()
        DataOutputStream(file.outputStream().buffered()).use { o ->
            o.writeInt(frequenza)
            o.writeInt(campioni.size)
            for (c in campioni) o.writeShort((c.coerceIn(-1f, 1f) * 32767).toInt())
        }
    }

    private fun leggiAudio(file: File): Pair<ShortArray, Int> =
        DataInputStream(file.inputStream().buffered()).use { i ->
            val frequenza = i.readInt()
            val n = i.readInt()
            ShortArray(n) { i.readShort() } to frequenza
        }

    /** Suona un file audio preparato prima. Abbassa la musica mentre parla. Aspetta la fine. */
    suspend fun suona(ctx: Context, file: File) {
        val (campioni, frequenza) = withContext(Dispatchers.IO) { leggiAudio(file) }
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val attributi = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val fuoco = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributi).build()
        am.requestAudioFocus(fuoco)
        try {
            ferma()
            val t = AudioTrack.Builder()
                .setAudioAttributes(attributi)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(frequenza)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(campioni.size * 2)
                .build()
            traccia = t
            t.write(campioni, 0, campioni.size)
            suspendCancellableCoroutine { cont ->
                t.notificationMarkerPosition = campioni.size
                t.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
                    override fun onMarkerReached(track: AudioTrack) { if (cont.isActive) cont.resume(Unit) }
                    override fun onPeriodicNotification(track: AudioTrack) {}
                })
                cont.invokeOnCancellation { ferma() }
                t.play()
            }
        } finally {
            ferma()
            am.abandonAudioFocusRequest(fuoco)
        }
    }

    fun ferma() {
        traccia?.let { runCatching { it.stop() }; it.release() }
        traccia = null
    }

    /** Per il pulsante "Prova". */
    suspend fun prova(ctx: Context) {
        val file = File(ctx.cacheDir, "prova-${scelta(ctx)}.pcm")
        prepara(ctx, "Tra trecento metri, al semaforo, dove c'è la farmacia sulla destra, gira a destra in via della Moscova.", file)
        suona(ctx, file)
    }
}
