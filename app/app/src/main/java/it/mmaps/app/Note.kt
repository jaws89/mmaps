package it.mmaps.app

// MMaps – le mie note sulla mappa: tieni premuto un punto e scrivi un nome ("Agenzia tal dei tali").
// Sono le stesse del sito e valgono come riferimenti personali nelle indicazioni.

import android.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

@Composable
fun SchermataNote(posizione: List<Double>?, chiudi: () -> Unit) {
    val ambito = rememberCoroutineScope()
    var note by remember { mutableStateOf<List<Database.Nota>>(emptyList()) }
    var mappa by remember { mutableStateOf<Pair<MapLibreMap, Style>?>(null) }
    var nuovoPunto by remember { mutableStateOf<List<Double>?>(null) }
    var daTogliere by remember { mutableStateOf<Database.Nota?>(null) }
    var testo by remember { mutableStateOf("") }
    var messaggio by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        runCatching { note = Database.note() }.onFailure { messaggio = "Non riesco a leggere le note. Controlla internet." }
    }
    // Le note sulla mappa: etichette scure, come sul sito.
    LaunchedEffect(mappa, note) {
        val (_, s) = mappa ?: return@LaunchedEffect
        if (!s.isFullyLoaded) return@LaunchedEffect
        val fc = FeatureCollection.fromFeatures(note.map { n ->
            Feature.fromGeometry(Point.fromLngLat(n.punto[0], n.punto[1])).apply {
                addStringProperty("nome", n.testo); addStringProperty("id", n.id)
            }
        })
        val fonte = s.getSourceAs<GeoJsonSource>("mie-note")
        if (fonte == null) {
            s.addSource(GeoJsonSource("mie-note", fc))
            s.addLayer(SymbolLayer("mie-note-nome", "mie-note").withProperties(
                textField(Expression.get("nome")), textFont(arrayOf("Noto Sans Bold")), textSize(16f),
                textColor(Color.WHITE), textHaloColor(Color.parseColor("#111418")), textHaloWidth(4f),
                textAllowOverlap(true)))
        } else fonte.setGeoJson(fc)
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
        Text("Le mie note", Modifier.padding(16.dp), style = MaterialTheme.typography.headlineSmall)
        Text(messaggio ?: "Tieni premuto un punto della mappa per aggiungere una nota. Tocca una nota per toglierla.",
            Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyLarge)
        VistaMappa(Modifier.fillMaxWidth().weight(1f).padding(top = 8.dp), persa = { mappa = null }) { m, s ->
            val centro = posizione ?: listOf(9.19, 45.464)
            m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(centro[1], centro[0]), 15.0))
            m.addOnMapLongClickListener { p -> testo = ""; nuovoPunto = listOf(p.longitude, p.latitude); true }
            m.addOnMapClickListener { p ->
                val f = m.queryRenderedFeatures(m.projection.toScreenLocation(p), "mie-note-nome").firstOrNull()
                val id = f?.getStringProperty("id")
                daTogliere = note.firstOrNull { it.id == id }
                daTogliere != null
            }
            mappa = m to s
        }
        PulsantePrincipale("Chiudi", Modifier.fillMaxWidth().padding(16.dp)) { chiudi() }
    }

    nuovoPunto?.let { punto ->
        AlertDialog(
            onDismissRequest = { nuovoPunto = null },
            title = { Text("Nuova nota") },
            text = {
                OutlinedTextField(testo, { testo = it.take(40) }, singleLine = true,
                    label = { Text("Per esempio: il cancello rosso") }, shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().mostraTastiera())
            },
            confirmButton = {
                TextButton({
                    val t = testo.trim()
                    if (t.isNotEmpty()) ambito.launch {
                        runCatching { Database.aggiungiNota(t, punto) }
                            .onSuccess { note = note + it; messaggio = null }
                            .onFailure { messaggio = "Non riesco a salvare la nota. Controlla internet e riprova." }
                    }
                    nuovoPunto = null
                }) { Text("Salva") }
            },
            dismissButton = { TextButton({ nuovoPunto = null }) { Text("Annulla") } },
        )
    }
    daTogliere?.let { n ->
        AlertDialog(
            onDismissRequest = { daTogliere = null },
            title = { Text("Togliere \"${n.testo}\"?") },
            confirmButton = {
                TextButton({
                    ambito.launch {
                        runCatching { Database.togliNota(n.id) }
                            .onSuccess { note = note - n }
                            .onFailure { messaggio = "Non riesco a togliere la nota. Controlla internet." }
                    }
                    daTogliere = null
                }) { Text("Togli") }
            },
            dismissButton = { TextButton({ daTogliere = null }) { Text("Annulla") } },
        )
    }
}
