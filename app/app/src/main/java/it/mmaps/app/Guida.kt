package it.mmaps.app

// MMaps – la navigazione che continua anche con lo schermo spento o con un'altra app aperta.
//
// Android ferma il GPS delle app che non si vedono. Per questo, mentre navighi, MMaps tiene acceso
// un "servizio in primo piano": nelle notifiche vedi la prossima svolta e il pulsante "Ferma".
// Il servizio si ferma da solo all'arrivo, oppure con "Ferma": dopo non consuma batteria.

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin

/** Il navigatore acceso (uno solo), che vive fuori dalle schermate. */
object Guida {
    val attivo = MutableStateFlow<Navigatore?>(null)
    /** Il percorso che stai navigando (quello aperto dalla lista, anche se poi hai cambiato strada). */
    @Volatile var idAperto: String? = null

    fun parti(ctx: Context, id: String, p: Percorso): Navigatore {
        attivo.value?.ferma()
        val app = ctx.applicationContext
        val n = Navigatore(app, p)
        idAperto = id
        attivo.value = n
        n.parti()
        runCatching { app.startForegroundService(Intent(app, ServizioGuida::class.java)) }
            .onFailure { android.util.Log.w("MMaps", "servizio guida: ${it.message}") }
        return n
    }

    fun ferma(ctx: Context) {
        attivo.value?.ferma()
        attivo.value = null
        idAperto = null
        ctx.applicationContext.stopService(Intent(ctx.applicationContext, ServizioGuida::class.java))
    }

    /**
     * Samsung chiude le app per risparmiare batteria, anche durante la navigazione.
     * La prima volta chiediamo di lasciare MMaps "senza restrizioni" (una finestra di Android: si dice sì o no).
     */
    @SuppressLint("BatteryLife")
    fun chiediBatteria(attivita: Activity) {
        val pm = attivita.getSystemService(PowerManager::class.java)
        if (pm.isIgnoringBatteryOptimizations(attivita.packageName)) return
        val pref = attivita.getSharedPreferences("mmaps", 0)
        if (pref.getBoolean("chiesto_batteria", false)) return
        pref.edit().putBoolean("chiesto_batteria", true).apply()
        runCatching {
            attivita.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${attivita.packageName}")))
        }
    }
}

class ServizioGuida : Service() {
    private val ambito = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var sveglia: PowerManager.WakeLock? = null
    private var ultimoTesto: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val canale = NotificationChannel(CANALE, "Navigazione", NotificationManager.IMPORTANCE_LOW).apply {
            description = "La prossima svolta, mentre navighi"
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(canale)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == FERMA) {
            Guida.ferma(this)
            return START_NOT_STICKY
        }
        val tipo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        val avvio = runCatching { ServiceCompat.startForeground(this, ID, notifica("Navigazione in corso", null, null), tipo) }
        if (avvio.isFailure) {
            // Senza il permesso della posizione Android non lo lascia partire: la navigazione resta solo con lo schermo acceso.
            android.util.Log.w("MMaps", "primo piano: ${avvio.exceptionOrNull()?.message}")
            stopSelf()
            return START_NOT_STICKY
        }
        // Il telefono non si addormenta del tutto mentre navighi (al massimo 8 ore).
        if (sveglia == null) sveglia = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MMaps:guida").apply { acquire(8 * 60 * 60 * 1000L) }
        segui()
        return START_NOT_STICKY
    }

    /** Aggiorna la notifica con la prossima svolta. All'arrivo, il servizio si spegne da solo. */
    private fun segui() {
        ambito.coroutineContext[kotlinx.coroutines.Job]?.children?.forEach { it.cancel() }
        val nav = Guida.attivo.value ?: run { stopSelf(); return }
        ambito.launch {
            combine(nav.stato, nav.percorsoAttuale) { s, p -> s to p }.collect { (s, p) ->
                if (s.arrivato) {
                    aggiornaNotifica("Sei arrivato", null, null)
                    delay(30_000) // la voce dice ancora quanta strada hai fatto
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return@collect
                }
                val i = s.prossima
                val sv = i?.let { p.dati.svolte.getOrNull(it) }
                when {
                    !s.gpsTrovato -> aggiornaNotifica("Cerco il GPS…", null, null)
                    s.fuoriPercorso -> aggiornaNotifica("Sei fuori dal percorso", "Torna sulla strada arancione.", null)
                    sv == null -> aggiornaNotifica("Quasi arrivato", null, null)
                    else -> {
                        val viaPrima = if (i == 0) p.dati.viaPartenza else p.dati.svolte.subList(0, i).lastOrNull { it.via != null }?.via
                        val grande = Frasi.stradaGrande(p, sv)
                        val metri = Frasi.metri((Math.round((s.distanzaSvolta ?: 0.0) / 10) * 10).toDouble())
                            .replace(" metri", " m").replace(" chilometri", " km")
                        val azione = Frasi.azione(sv, viaPrima, grande).replaceFirstChar { it.uppercase() }
                        aggiornaNotifica("$metri · $azione", Frasi.riferimento(sv)?.replaceFirstChar { it.uppercase() },
                            sv.angolo, sv.rotonda)
                    }
                }
            }
        }
    }

    private fun aggiornaNotifica(titolo: String, testo: String?, angolo: Double?, rotonda: Boolean = false) {
        val chiave = "$titolo|$testo|$angolo|$rotonda"
        if (chiave == ultimoTesto) return
        ultimoTesto = chiave
        runCatching {
            getSystemService(NotificationManager::class.java).notify(ID, notifica(titolo, testo, angolo, rotonda))
        }
    }

    private fun notifica(titolo: String, testo: String?, angolo: Double?, rotonda: Boolean = false): Notification {
        // Un tocco riapre la navigazione.
        val apri = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            Guida.idAperto?.let { putExtra(Notifiche.EXTRA_PERCORSO, it) }
        }
        val tocco = PendingIntent.getActivity(this, 1, apri, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val ferma = PendingIntent.getService(this, 2, Intent(this, ServizioGuida::class.java).setAction(FERMA), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CANALE)
            .setSmallIcon(R.drawable.ic_notifica)
            .setContentTitle(titolo)
            .apply { if (testo != null) setContentText(testo) }
            .apply { if (angolo != null || rotonda) setLargeIcon(freccia(angolo, rotonda)) }
            .setContentIntent(tocco)
            .addAction(0, "Ferma", ferma)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC) // si vede anche sullo schermo bloccato
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    /** La freccia della svolta (come quella sullo schermo), arancione su sfondo scuro. */
    private fun freccia(angolo: Double?, rotonda: Boolean): Bitmap {
        val w = 192f; val h = 192f
        val b = Bitmap.createBitmap(w.toInt(), h.toInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val sfondo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF111418.toInt() }
        c.drawRoundRect(0f, 0f, w, h, 40f, 40f, sfondo)
        val tratto = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFF5A1F.toInt(); style = Paint.Style.STROKE; strokeWidth = w * 0.11f
            strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        if (rotonda || angolo == null) {
            c.drawCircle(w / 2, h * 0.42f, w * 0.2f, tratto)
            c.drawLine(w / 2, h * 0.92f, w / 2, h * 0.62f, tratto)
            return b
        }
        val a = Math.toRadians(angolo.coerceIn(-170.0, 170.0))
        val sx = w / 2; val sy = h * 0.52f; val lung = w * 0.33f
        val tx = sx + (sin(a) * lung).toFloat(); val ty = sy - (cos(a) * lung).toFloat()
        c.drawPath(Path().apply { moveTo(sx, h * 0.88f); lineTo(sx, sy); lineTo(tx, ty) }, tratto)
        val dx = sin(a).toFloat(); val dy = -cos(a).toFloat()
        val px = -dy; val py = dx; val pu = w * 0.15f
        val pieno = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFF5A1F.toInt() }
        c.drawPath(Path().apply {
            moveTo(tx + dx * pu, ty + dy * pu); lineTo(tx + px * pu, ty + py * pu); lineTo(tx - px * pu, ty - py * pu); close()
        }, pieno)
        return b
    }

    override fun onDestroy() {
        ambito.cancel()
        sveglia?.let { if (it.isHeld) it.release() }
        sveglia = null
        super.onDestroy()
    }

    companion object {
        const val CANALE = "guida"
        const val ID = 42
        const val FERMA = "it.mmaps.app.FERMA"
    }
}
