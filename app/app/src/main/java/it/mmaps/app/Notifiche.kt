package it.mmaps.app

// MMaps – le notifiche: "Nuovo percorso: Corso Buenos Aires 33".
// Il sito, dopo "Manda al telefono", chiede a un piccolo programma su Supabase di avvisare Firebase,
// e Firebase sveglia il telefono (anche con l'app chiusa, senza consumare batteria).

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

object Notifiche {
    const val CANALE = "percorsi"
    const val EXTRA_PERCORSO = "percorso_id"

    fun creaCanale(ctx: Context) {
        val canale = NotificationChannel(CANALE, "Percorsi nuovi", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Quando mandi un percorso dal sito"
        }
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(canale)
    }

    /** Dopo l'accesso: dice al database "manda le notifiche a questo telefono". */
    suspend fun registraTelefono() {
        runCatching {
            val token = FirebaseMessaging.getInstance().token.await()
            Database.salvaDispositivo(token)
        }
    }

    fun mostra(ctx: Context, percorsoId: String, nome: String) {
        val apri = Intent(ctx, MainActivity::class.java).apply {
            putExtra(EXTRA_PERCORSO, percorsoId)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(ctx, percorsoId.hashCode(), apri,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, CANALE)
            .setSmallIcon(R.drawable.ic_notifica)
            .setContentTitle("Nuovo percorso")
            .setContentText(nome)
            .setColor(0xFFD4430C.toInt())
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(percorsoId.hashCode(), n) }
    }
}

class ServizioNotifiche : FirebaseMessagingService() {
    override fun onMessageReceived(messaggio: RemoteMessage) {
        val id = messaggio.data["percorso_id"] ?: return
        val nome = messaggio.data["nome"] ?: "Percorso"
        Notifiche.mostra(this, id, nome)
    }

    override fun onNewToken(token: String) {
        CoroutineScope(Dispatchers.IO).launch { runCatching { Database.salvaDispositivo(token) } }
    }
}
