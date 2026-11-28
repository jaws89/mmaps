package it.mmaps.app

// MMaps – la mappa (MapLibre con OpenStreetMap), anche senza internet.

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionError
import org.maplibre.android.offline.OfflineRegionStatus
import org.maplibre.android.offline.OfflineTilePyramidRegionDefinition
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

object Mappa {
    const val STILE = "https://tiles.openfreemap.org/styles/positron"
    private const val ARANCIONE = "#FF5A1F"
    private const val NERO = "#111418"

    private fun limiti(p: Percorso, margine: Double = 0.003): LatLngBounds {
        val c = p.dati.coordinate
        return LatLngBounds.Builder()
            .include(LatLng(c.minOf { it[1] } - margine, c.minOf { it[0] } - margine))
            .include(LatLng(c.maxOf { it[1] } + margine, c.maxOf { it[0] } + margine))
            .build()
    }

    /** Disegna percorso, svolte numerate e riferimenti. */
    fun disegna(style: Style, p: Percorso) {
        val linea = LineString.fromLngLats(p.dati.coordinate.map { Point.fromLngLat(it[0], it[1]) })
        style.addSource(GeoJsonSource("percorso", Feature.fromGeometry(linea)))
        style.addLayer(LineLayer("percorso-bordo", "percorso").withProperties(
            lineColor(NERO), lineWidth(10f), lineOpacity(0.6f),
            lineJoin(Property.LINE_JOIN_ROUND), lineCap(Property.LINE_CAP_ROUND)))
        style.addLayer(LineLayer("percorso-linea", "percorso").withProperties(
            lineColor(ARANCIONE), lineWidth(6f),
            lineJoin(Property.LINE_JOIN_ROUND), lineCap(Property.LINE_CAP_ROUND)))

        // Svolte vere, con il numero
        val svolte = p.dati.svolte.filter { !it.leggera && it.numero != null }.map { s ->
            Feature.fromGeometry(Point.fromLngLat(s.punto[0], s.punto[1])).apply {
                addStringProperty("numero", s.numero.toString())
            }
        }
        style.addSource(GeoJsonSource("svolte", FeatureCollection.fromFeatures(svolte)))
        style.addLayer(CircleLayer("svolte-cerchio", "svolte").withProperties(
            circleRadius(13f), circleColor("#FFFFFF"), circleStrokeColor(ARANCIONE), circleStrokeWidth(3f)))
        style.addLayer(SymbolLayer("svolte-numero", "svolte").withProperties(
            textField(Expression.get("numero")), textFont(arrayOf("Noto Sans Bold")), textSize(14f),
            textColor(NERO), textAllowOverlap(true), textIgnorePlacement(true)))

        // Riferimenti (Eni, Esselunga, statue…): etichetta bianca; le note personali scure.
        val rif = p.dati.svolte.mapNotNull { s ->
            val r = s.riferimento ?: return@mapNotNull null
            val pt = r.punto ?: return@mapNotNull null
            Feature.fromGeometry(Point.fromLngLat(pt[0], pt[1])).apply {
                addStringProperty("nome", r.etichetta)
                addBooleanProperty("personale", r.personale)
            }
        }
        style.addSource(GeoJsonSource("riferimenti", FeatureCollection.fromFeatures(rif)))
        style.addLayer(SymbolLayer("riferimenti-nome", "riferimenti").withProperties(
            textField(Expression.get("nome")), textFont(arrayOf("Noto Sans Bold")), textSize(14f),
            textColor(Expression.switchCase(Expression.get("personale"), Expression.color(Color.WHITE), Expression.color(Color.parseColor(NERO)))),
            textHaloColor(Expression.switchCase(Expression.get("personale"), Expression.color(Color.parseColor(NERO)), Expression.color(Color.WHITE))),
            textHaloWidth(3f), textOffset(arrayOf(0f, -1.2f)), textAllowOverlap(false)))
    }

    fun inquadra(map: MapLibreMap, p: Percorso) {
        map.moveCamera(CameraUpdateFactory.newLatLngBounds(limiti(p, 0.0), 60))
    }

    /** La mia posizione come freccia (serve il permesso della posizione). */
    @SuppressLint("MissingPermission")
    fun mostraPosizione(ctx: Context, map: MapLibreMap, style: Style, segui: Boolean) {
        val lc = map.locationComponent
        if (!lc.isLocationComponentActivated) {
            lc.activateLocationComponent(LocationComponentActivationOptions.builder(ctx, style).build())
        }
        lc.isLocationComponentEnabled = true
        lc.renderMode = RenderMode.GPS
        lc.cameraMode = if (segui) CameraMode.TRACKING_GPS else CameraMode.NONE
        if (segui) map.animateCamera(CameraUpdateFactory.zoomTo(17.0))
    }

    /**
     * Scarica la mappa intorno al percorso, per usarla senza internet.
     * avanzamento(parte 0..1); fine() quando ha finito (o se c'è già).
     */
    fun scaricaOffline(ctx: Context, p: Percorso, avanzamento: (Float) -> Unit, fine: () -> Unit) {
        val gestore = OfflineManager.getInstance(ctx)
        val definizione = OfflineTilePyramidRegionDefinition(
            STILE, limiti(p), 12.0, 16.0, ctx.resources.displayMetrics.density)
        gestore.createOfflineRegion(definizione, p.id.toByteArray(), object : OfflineManager.CreateOfflineRegionCallback {
            override fun onCreate(offlineRegion: OfflineRegion) {
                offlineRegion.setObserver(object : OfflineRegion.OfflineRegionObserver {
                    override fun onStatusChanged(status: OfflineRegionStatus) {
                        if (status.requiredResourceCount > 0) {
                            avanzamento(status.completedResourceCount.toFloat() / status.requiredResourceCount)
                        }
                        if (status.isComplete) {
                            offlineRegion.setDownloadState(OfflineRegion.STATE_INACTIVE)
                            fine()
                        }
                    }
                    override fun onError(error: OfflineRegionError) {}
                    override fun mapboxTileCountLimitExceeded(limit: Long) { fine() }
                })
                offlineRegion.setDownloadState(OfflineRegion.STATE_ACTIVE)
            }
            override fun onError(error: String) { fine() }
        })
    }
}

/** La mappa dentro una schermata. pronta(map, style) quando ha caricato lo stile. */
@Composable
fun VistaMappa(modifier: Modifier = Modifier, pronta: (MapLibreMap, Style) -> Unit) {
    val ctx = LocalContext.current
    val ciclo = LocalLifecycleOwner.current.lifecycle
    val vista = remember {
        MapView(ctx).apply {
            onCreate(null)
            getMapAsync { map ->
                map.uiSettings.isRotateGesturesEnabled = false
                map.uiSettings.isCompassEnabled = false
                map.setStyle(Style.Builder().fromUri(Mappa.STILE)) { style -> pronta(map, style) }
            }
        }
    }
    DisposableEffect(ciclo) {
        val osservatore = LifecycleEventObserver { _, evento ->
            when (evento) {
                Lifecycle.Event.ON_START -> vista.onStart()
                Lifecycle.Event.ON_RESUME -> vista.onResume()
                Lifecycle.Event.ON_PAUSE -> vista.onPause()
                Lifecycle.Event.ON_STOP -> vista.onStop()
                else -> {}
            }
        }
        ciclo.addObserver(osservatore)
        onDispose {
            ciclo.removeObserver(osservatore)
            vista.onDestroy()
        }
    }
    AndroidView(factory = { vista }, modifier = modifier)
}
