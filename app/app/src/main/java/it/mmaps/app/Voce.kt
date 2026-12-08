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
    /**
     * Le voci: Serena (donna) e Ugo (uomo).
     * Dentro l'app c'è solo Serena "leggera", di riserva.
     * Le versioni "piene" (meno robotiche) si scaricano una volta sola col Wi-Fi: vedi ScaricaVoci.
     */
    val VOCI = listOf(
        VoceInfo("serena", "Serena", "donna"),
        VoceInfo("ugo", "Ugo", "uomo"),
    )
    private const val PREFERENZE = "mmaps"
    private const val CHIAVE_VOCE = "voce"

    private var tts: OfflineTts? = null
    private var ttsChiave: String? = null
    private val lucchetto = Mutex() // una frase alla volta: sherpa-onnx non ama due lavori insieme
    private var traccia: AudioTrack? = null

    /** La cartella della voce piena scaricata. */
    fun cartellaPiena(ctx: Context, id: String) = File(ctx.filesDir, "voci/$id")
    fun piena(ctx: Context, id: String) = File(cartellaPiena(ctx, id), "modello.onnx").exists()

    /** Si può usare adesso? Serena sempre (c'è quella leggera), Ugo solo dopo averla scaricata. */
    fun pronta(ctx: Context, id: String) = id == "serena" || piena(ctx, id)

    fun voluta(ctx: Context): String =
        ctx.getSharedPreferences(PREFERENZE, 0).getString(CHIAVE_VOCE, "serena")!!.let { v ->
            if (VOCI.any { it.id == v }) v else "serena"
        }

    /** La voce che parla davvero: quella scelta, se è pronta; altrimenti Serena. */
    fun scelta(ctx: Context): String = voluta(ctx).let { if (pronta(ctx, it)) it else "serena" }

    /** Nome per i file audio: cambia quando arriva la voce piena, così le frasi si rifanno meglio. */
    fun chiave(ctx: Context, id: String = scelta(ctx)) = if (piena(ctx, id)) "$id-piena" else id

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
        val k = chiave(ctx, id)
        if (tts != null && ttsChiave == k) return tts!!
        tts?.release()
        val regole = copiaRegole(ctx)
        val dir = cartellaPiena(ctx, id)
        val scaricata = piena(ctx, id)
        val config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(
                    // Voce piena: dal file scaricato. Altrimenti Serena leggera, dentro l'app.
                    model = if (scaricata) File(dir, "modello.onnx").absolutePath else "voci/serena/modello.onnx",
                    tokens = if (scaricata) File(dir, "tokens.txt").absolutePath else "voci/serena/tokens.txt",
                    dataDir = regole.absolutePath,
                ),
                numThreads = 2,
                debug = false,
            ),
        )
        tts = if (scaricata) OfflineTts(config = config) else OfflineTts(assetManager = ctx.assets, config = config)
        ttsChiave = k
        return tts!!
    }

    /** Prepara una frase e la salva come file audio (se non c'è già). */
    /**
     * La voce scandisce: un po' più lenta del normale e con una pausa tra una frase e l'altra.
     * calma = true (all'arrivo): ancora più piano e con pause più lunghe, per rassicurare.
     */
    suspend fun prepara(ctx: Context, testo: String, file: File, voce: String = scelta(ctx), calma: Boolean = false) =
        withContext(Dispatchers.Default) {
            if (file.exists() && file.length() > 44) return@withContext
            lucchetto.withLock {
                val m = motore(ctx, voce)
                val velocita = if (calma) 0.85f else 0.92f
                val pausa = if (calma) 0.75 else 0.4 // secondi tra una frase e l'altra
                val frasi = testo.split(Regex("(?<=[.!?])\\s+")).filter { it.isNotBlank() }
                var frequenza = 22050
                val pezzi = mutableListOf<FloatArray>()
                for ((i, f) in frasi.withIndex()) {
                    val audio = m.generate(text = f, sid = 0, speed = velocita)
                    frequenza = audio.sampleRate
                    if (i > 0) pezzi += FloatArray((pausa * frequenza).toInt())
                    pezzi += audio.samples
                }
                val tutto = FloatArray(pezzi.sumOf { it.size })
                var k = 0
                for (pz in pezzi) { pz.copyInto(tutto, k); k += pz.size }
                scriviAudio(file, tutto, frequenza)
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

    private val attributi = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    /**
     * La musica (Spotify o altro) si abbassa: non va in pausa, si abbassa e basta.
     * Si chiama appena prima di parlare; lasciaMusica() appena la voce ha finito.
     */
    fun abbassaMusica(ctx: Context): AudioFocusRequest {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val fuoco = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributi)
            .setWillPauseWhenDucked(false)
            .build()
        am.requestAudioFocus(fuoco)
        return fuoco
    }

    /** La musica torna subito al volume normale. */
    fun lasciaMusica(ctx: Context, fuoco: AudioFocusRequest) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        runCatching { am.abandonAudioFocusRequest(fuoco) }
    }

    /**
     * Suona un file audio preparato prima. Aspetta la fine.
     * abbassa = true: abbassa la musica solo mentre parla (false: l'ha già abbassata chi chiama).
     */
    suspend fun suona(ctx: Context, file: File, abbassa: Boolean = true) {
        val (campioni, frequenza) = withContext(Dispatchers.IO) { leggiAudio(file) }
        val fuoco = if (abbassa) abbassaMusica(ctx) else null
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
            fuoco?.let { lasciaMusica(ctx, it) }
        }
    }

    fun ferma() {
        traccia?.let { runCatching { it.stop() }; it.release() }
        traccia = null
    }

    /** Per il pulsante "Prova". */
    suspend fun prova(ctx: Context) {
        val file = File(ctx.cacheDir, "prova-${chiave(ctx)}.pcm")
        prepara(ctx, "Tra trecento metri, al semaforo, dove c'è la farmacia sulla destra, gira a destra in via della Moscova.", file)
        suona(ctx, file)
    }
}

/**
 * Scarica le voci piene (Serena e Ugo, circa 63 MB l'una) una volta sola, solo col Wi-Fi.
 * Stanno nelle "release" del progetto su GitHub, come l'app.
 */
object ScaricaVoci {
    private const val INDIRIZZO = "https://github.com/jaws89/mmaps/releases/download/voci-1"

    /** Per ogni voce: null = da scaricare, 0..1 = a che punto, 1 = pronta. */
    val stato = kotlinx.coroutines.flow.MutableStateFlow<Map<String, Float?>>(emptyMap())
    private var partito = false

    private fun conWifi(ctx: Context): Boolean {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    suspend fun preparaSeServe(ctx: Context) = withContext(Dispatchers.IO) {
        stato.value = Voce.VOCI.associate { it.id to (if (Voce.piena(ctx, it.id)) 1f else null) }
        if (partito || !conWifi(ctx)) return@withContext
        partito = true
        // Prima quella che hai scelto.
        val ordine = Voce.VOCI.map { it.id }.sortedBy { if (it == Voce.voluta(ctx)) 0 else 1 }
        for (id in ordine) {
            if (Voce.piena(ctx, id)) continue
            runCatching { scarica(ctx, id) }
                .onFailure { android.util.Log.w("MMaps", "voce $id: ${it.message}"); stato.value = stato.value + (id to null) }
        }
        partito = false
    }

    private fun scarica(ctx: Context, id: String) {
        val dir = Voce.cartellaPiena(ctx, id).apply { mkdirs() }
        File(dir, "tokens.txt").writeText(Ricerca.scarica("$INDIRIZZO/$id-tokens.txt", attesa = 30000))
        val parziale = File(dir, "modello.onnx.parziale")
        val c = java.net.URL("$INDIRIZZO/$id-modello.onnx").openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 30000; c.readTimeout = 60000
        val totale = c.contentLengthLong.takeIf { it > 0 } ?: 63_500_000L
        c.inputStream.use { i ->
            parziale.outputStream().use { o ->
                val buf = ByteArray(64 * 1024)
                var fatti = 0L
                var ultimo = 0f
                while (true) {
                    val n = i.read(buf)
                    if (n < 0) break
                    o.write(buf, 0, n)
                    fatti += n
                    val parte = (fatti.toFloat() / totale).coerceAtMost(0.99f)
                    if (parte - ultimo > 0.01f) { ultimo = parte; stato.value = stato.value + (id to parte) }
                }
            }
        }
        // Solo a file completo diventa la voce vera.
        parziale.renameTo(File(dir, "modello.onnx"))
        stato.value = stato.value + (id to 1f)
    }
}
