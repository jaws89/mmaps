package it.mmaps.app

// MMaps – l'avvio dell'app e il passaggio tra le schermate.

import android.app.Application
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.handleDeeplinks
import io.github.jan.supabase.auth.status.SessionStatus
import org.maplibre.android.MapLibre

class AppMMaps : Application() {
    override fun onCreate() {
        super.onCreate()
        // Se l'app si chiude per un errore, salviamo il testo: alla prossima apertura lo mostriamo.
        val prima = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { filo, errore ->
            runCatching { java.io.File(filesDir, ERRORE).writeText(errore.stackTraceToString().take(4000)) }
            prima?.uncaughtException(filo, errore)
        }
        MapLibre.getInstance(this)
        Notifiche.creaCanale(this)
    }
    companion object { const val ERRORE = "ultimo-errore.txt" }
}

class MainActivity : ComponentActivity() {
    /** Il percorso da aprire (dalla notifica o toccato nella home). */
    private val aperto = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Frasi.caricaNomiSalvati(this)
        leggi(intent)
        // L'app era stata chiusa mentre navighi: riapriamo la navigazione.
        if (aperto.value == null) Guida.idAperto?.takeIf { Guida.attivo.value != null }?.let { aperto.value = it }
        setContent {
            TemaMMaps {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.safeDrawingPadding()) {
                        UltimoErrore()
                        val sessione by Database.client.auth.sessionStatus.collectAsState()
                        val id by aperto
                        // Modalità prova: solo nella versione per sviluppatori (mai nell'app che installi tu).
                        val prova = (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0 &&
                            intent.getBooleanExtra("prova", false)
                        if (prova && id != null) {
                            SchermataPercorso(id!!, indietro = { aperto.value = null })
                            return@Box
                        }
                        if (prova && intent.getBooleanExtra("home", false)) {
                            SchermataHome(apri = { aperto.value = it })
                            return@Box
                        }
                        when (sessione) {
                            is SessionStatus.Initializing -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                                CircularProgressIndicator()
                            }
                            is SessionStatus.Authenticated -> {
                                val corrente = id
                                if (corrente == null) {
                                    SchermataHome(apri = { aperto.value = it })
                                } else {
                                    BackHandler { aperto.value = null }
                                    SchermataPercorso(corrente, indietro = { aperto.value = null })
                                }
                            }
                            else -> SchermataAccesso()
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        leggi(intent)
    }

    private fun leggi(intent: Intent) {
        // Il link dell'email (mmaps://login…) ci fa entrare.
        Database.client.handleDeeplinks(intent)
        // La notifica "Nuovo percorso" apre quel percorso.
        intent.getStringExtra(Notifiche.EXTRA_PERCORSO)?.let { aperto.value = it }
    }
}

/** Se l'ultima volta l'app si è chiusa per un errore: mostra il testo, da copiare e mandare. */
@Composable
private fun UltimoErrore() {
    val ctx = LocalContext.current
    val file = remember { java.io.File(ctx.filesDir, AppMMaps.ERRORE) }
    val testo = remember { mutableStateOf(if (file.exists()) file.readText() else null) }
    val appunti = LocalClipboardManager.current
    val t = testo.value ?: return
    AlertDialog(
        onDismissRequest = { file.delete(); testo.value = null },
        title = { Text("L'app si era chiusa per un errore") },
        text = { Text("Tocca \"Copia\" e incolla il testo nella chat con Claude.\n\n" + t.take(600)) },
        confirmButton = { TextButton({ appunti.setText(AnnotatedString(t)); file.delete(); testo.value = null }) { Text("Copia") } },
        dismissButton = { TextButton({ file.delete(); testo.value = null }) { Text("Chiudi") } },
    )
}
