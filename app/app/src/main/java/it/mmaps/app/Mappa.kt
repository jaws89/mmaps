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

    /**
     * Le altre vie ben visibili, per orientarsi: nella mappa "positron" sono quasi bianche su grigio chiaro.
     * Le facciamo grigie con il bordo più scuro, e i nomi delle vie più scuri. Il percorso arancione resta sopra.
     */
    fun vieVisibili(style: Style) {
        fun linea(id: String, colore: String) = style.getLayerAs<LineLayer>(id)?.setProperties(lineColor(colore))
        linea("highway_minor", "#FFFFFF")
        linea("highway_path", "#D3D1C7")
        linea("highway_major_casing", "#A9A79F")
        linea("highway_motorway_casing", "#A9A79F")
        linea("highway_motorway_bridge_casing", "#A9A79F")
        // Un bordo grigio anche per le vie piccole (le più numerose in città).
        val piccole = style.getLayerAs<LineLayer>("highway_minor")
        if (piccole != null && style.getLayer("mmaps_vie_bordo") == null) {
            val bordo = LineLayer("mmaps_vie_bordo", piccole.sourceId).withSourceLayer(piccole.sourceLayer)
            bordo.setFilter(piccole.filter ?: Expression.literal(true))
            bordo.setMinZoom(piccole.minZoom)
            bordo.setProperties(
                lineColor("#B4B2A9"), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
                lineWidth(Expression.interpolate(Expression.exponential(1.55f), Expression.zoom(),
                    Expression.stop(13, 3f), Expression.stop(20, 24f))))
            style.addLayerBelow(bordo, "highway_minor")
        }
        listOf("highway-name-minor", "highway-name-major", "highway-name-path").forEach { id ->
            style.getLayerAs<SymbolLayer>(id)?.setProperties(textColor("#3F3E3A"), textHaloColor("#FFFFFF"), textHaloWidth(2f))
        }
        style.getLayer("background")?.setProperties(backgroundColor("#ECEBE6"))
    }

    /** Ridisegna da capo (percorso nuovo, oppure arrivati nomi e riferimenti). */
    fun ridisegna(style: Style, p: Percorso) {
        listOf("riferimenti-nome", "svolte-numero", "svolte-cerchio", "percorso-linea", "percorso-bordo").forEach { style.removeLayer(it) }
        listOf("riferimenti", "svolte", "percorso").forEach { style.removeSource(it) }
        disegna(style, p)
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

    /**
     * Le 3 proposte sulla stessa mappa: quella scelta in arancione, le altre in grigio.
     * Si può chiamare più volte (quando cambi scelta).
     */
    fun mostraAlternative(style: Style, lista: List<Percorso>, scelta: Int) {
        fun linea(p: Percorso) = Feature.fromGeometry(LineString.fromLngLats(p.dati.coordinate.map { Point.fromLngLat(it[0], it[1]) }))
        val altre = FeatureCollection.fromFeatures(lista.filterIndexed { i, _ -> i != scelta }.map { linea(it) })
        val scelto = FeatureCollection.fromFeatures(listOfNotNull(lista.getOrNull(scelta)?.let { linea(it) }))
        val fonteAltre = style.getSourceAs<GeoJsonSource>("alternative")
        if (fonteAltre == null) {
            style.addSource(GeoJsonSource("alternative", altre))
            style.addSource(GeoJsonSource("scelto", scelto))
            style.addLayer(LineLayer("alternative-linea", "alternative").withProperties(
                lineColor("#8A8F96"), lineWidth(5f), lineOpacity(0.8f),
                lineJoin(Property.LINE_JOIN_ROUND), lineCap(Property.LINE_CAP_ROUND)))
            style.addLayer(LineLayer("scelto-bordo", "scelto").withProperties(
                lineColor(NERO), lineWidth(10f), lineOpacity(0.6f),
                lineJoin(Property.LINE_JOIN_ROUND), lineCap(Property.LINE_CAP_ROUND)))
            style.addLayer(LineLayer("scelto-linea", "scelto").withProperties(
                lineColor(ARANCIONE), lineWidth(6f),
                lineJoin(Property.LINE_JOIN_ROUND), lineCap(Property.LINE_CAP_ROUND)))
        } else {
            fonteAltre.setGeoJson(altre)
            style.getSourceAs<GeoJsonSource>("scelto")?.setGeoJson(scelto)
        }
    }

    fun inquadra(map: MapLibreMap, p: Percorso) {
        map.moveCamera(CameraUpdateFactory.newLatLngBounds(limiti(p, 0.0), 60))
    }

    /** La mia posizione come freccia (serve il permesso della posizione). */
    @SuppressLint("MissingPermission")
    fun mostraPosizione(ctx: Context, map: MapLibreMap, style: Style, segui: Boolean, gpsDelNavigatore: Boolean = false) {
        val lc = map.locationComponent
        if (!lc.isLocationComponentActivated) {
            // In navigazione la posizione arriva dal GPS del navigatore (vedi posizione()):
            // così mappa, freccia e indicazioni si muovono insieme.
            // La mia posizione: una freccia arancione grande che punta dove vado, con l'alone.
            val aspetto = org.maplibre.android.location.LocationComponentOptions.builder(ctx)
                .gpsDrawable(R.drawable.freccia_posizione)
                .foregroundDrawable(R.drawable.freccia_posizione)
                .bearingDrawable(R.drawable.freccia_posizione)
                .accuracyColor(Color.parseColor(ARANCIONE)).accuracyAlpha(0.15f)
                .pulseEnabled(true).pulseColor(Color.parseColor(ARANCIONE))
                .elevation(0f)
                .build()
            lc.activateLocationComponent(
                LocationComponentActivationOptions.builder(ctx, style)
                    .locationComponentOptions(aspetto)
                    .useDefaultLocationEngine(!gpsDelNavigatore).build())
        }
        lc.isLocationComponentEnabled = true
        lc.renderMode = RenderMode.GPS
        // Attenzione all'ordine: uno spostamento della mappa DOPO "segui il GPS" lo spegne.
        if (segui) map.moveCamera(CameraUpdateFactory.zoomTo(zoomGuida))
        lc.cameraMode = if (segui) CameraMode.TRACKING_GPS else CameraMode.NONE
        if (segui) inBasso(map)
    }

    // --- In navigazione la freccia sta sempre nello stesso punto: in basso al centro, a circa 2/3 dello schermo.
    // La mappa si sposta e gira sotto la freccia (la strada davanti a te è sempre verso l'alto).

    /** L'ultima volta che hai toccato la mappa con le dita. */
    @Volatile var ultimoTocco = 0L
    private var zoomGuida = 17.0

    /** La freccia a 2/3 dall'alto: lo spazio sopra (un terzo dell'altezza) resta vuoto. */
    private fun inBasso(map: MapLibreMap) = runCatching {
        map.locationComponent.paddingWhileTracking(doubleArrayOf(0.0, map.height / 3.0, 0.0, 0.0), 0)
    }

    /** "Centra": la mappa torna a seguirti (dopo che l'hai spostata o girata con le dita). */
    fun centra(map: MapLibreMap) {
        runCatching {
            map.moveCamera(CameraUpdateFactory.zoomTo(zoomGuida))
            map.locationComponent.cameraMode = CameraMode.TRACKING_GPS
            inBasso(map)
        }
    }

    /**
     * Controllo ogni secondo: se la mappa non ti segue più (l'hai toccata, l'app è tornata dal background…)
     * e non la tocchi da 5 secondi, torna da sola a seguirti.
     */
    fun riprendi(map: MapLibreMap) {
        runCatching {
            val lc = map.locationComponent
            if (!lc.isLocationComponentActivated || lc.lastKnownLocation == null) return
            if (lc.cameraMode != CameraMode.TRACKING_GPS) {
                if (System.currentTimeMillis() - ultimoTocco > 5000) centra(map)
            } else {
                // La mappa ha cambiato misura (per esempio quando torni nell'app): la freccia resta a 2/3.
                val sopra = map.cameraPosition.padding?.getOrNull(1) ?: 0.0
                if (kotlin.math.abs(sopra - map.height / 3.0) > 10) inBasso(map)
            }
        }
    }

    /** Lo zoom si sistema da solo: più vicino prima di una svolta, più lontano sui rettilinei lunghi. */
    fun zoomPerSvolta(map: MapLibreMap, metri: Double?) {
        val z = when {
            metri == null -> 17.0
            metri < 150 -> 17.5
            metri > 800 -> 16.0
            else -> 17.0
        }
        if (z == zoomGuida) return
        zoomGuida = z
        runCatching { if (map.locationComponent.cameraMode == CameraMode.TRACKING_GPS) map.locationComponent.zoomWhileTracking(z, 1500) }
    }

    /** Una nuova posizione GPS dal navigatore: la freccia e la mappa la seguono. */
    fun posizione(map: MapLibreMap, pos: android.location.Location) {
        runCatching { map.locationComponent.forceLocationUpdate(pos) }
            .onFailure { android.util.Log.w("MMaps", "posizione sulla mappa: ${it.message}") }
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

/**
 * La mappa di Milano e dintorni (Milano, Sesto, Cinisello, Monza, Rho, San Donato…)
 * salvata sul telefono una volta sola, con il Wi-Fi. Poi funziona anche senza internet.
 * Le mappe di OpenFreeMap arrivano fino al livello 14: oltre, il telefono le ingrandisce da solo.
 */
object MappaMilano {
    private const val NOME = "milano-v1"
    private val ZONA = LatLngBounds.Builder()
        .include(LatLng(45.30, 8.85)).include(LatLng(45.68, 9.45)).build()

    /** null = non ancora partita; 0..1 = a che punto è; 1 = pronta. */
    val avanzamento = kotlinx.coroutines.flow.MutableStateFlow<Float?>(null)

    private fun conWifi(ctx: Context): Boolean {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun segui(regione: OfflineRegion) {
        regione.setObserver(object : OfflineRegion.OfflineRegionObserver {
            override fun onStatusChanged(status: OfflineRegionStatus) {
                if (status.isComplete) {
                    regione.setDownloadState(OfflineRegion.STATE_INACTIVE)
                    avanzamento.value = 1f
                } else if (status.requiredResourceCount > 0) {
                    avanzamento.value = (status.completedResourceCount.toFloat() / status.requiredResourceCount).coerceAtMost(0.99f)
                }
            }
            override fun onError(error: OfflineRegionError) {
                android.util.Log.w("MMaps", "mappa di Milano: ${error.message}")
            }
            override fun mapboxTileCountLimitExceeded(limit: Long) {
                android.util.Log.w("MMaps", "mappa di Milano: troppi pezzi ($limit)")
            }
        })
        regione.setDownloadState(OfflineRegion.STATE_ACTIVE)
    }

    /** All'apertura dell'app: se manca (o è a metà) e c'è il Wi-Fi, la scarica in sottofondo. */
    fun preparaSeServe(ctx: Context) {
        if (avanzamento.value != null) return
        val gestore = OfflineManager.getInstance(ctx)
        gestore.listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
            override fun onList(offlineRegions: Array<OfflineRegion>?) {
                val esistente = offlineRegions?.firstOrNull { String(it.metadata) == NOME }
                if (esistente != null) {
                    esistente.getStatus(object : OfflineRegion.OfflineRegionStatusCallback {
                        override fun onStatus(status: OfflineRegionStatus?) {
                            if (status?.isComplete == true) avanzamento.value = 1f
                            else if (conWifi(ctx)) segui(esistente)
                        }
                        override fun onError(error: String?) {}
                    })
                    return
                }
                if (!conWifi(ctx)) return
                avanzamento.value = 0f
                val definizione = OfflineTilePyramidRegionDefinition(
                    Mappa.STILE, ZONA, 9.0, 14.0, ctx.resources.displayMetrics.density)
                gestore.createOfflineRegion(definizione, NOME.toByteArray(), object : OfflineManager.CreateOfflineRegionCallback {
                    override fun onCreate(offlineRegion: OfflineRegion) = segui(offlineRegion)
                    override fun onError(error: String) { avanzamento.value = null }
                })
            }
            override fun onError(error: String) {}
        })
    }
}

/** La mappa dentro una schermata. pronta(map, style) quando ha caricato lo stile. */
@Composable
fun VistaMappa(modifier: Modifier = Modifier, persa: () -> Unit = {}, pronta: (MapLibreMap, Style) -> Unit) {
    val ctx = LocalContext.current
    val ciclo = LocalLifecycleOwner.current.lifecycle
    val vista = remember {
        MapView(ctx).apply {
            onCreate(null)
            getMapAsync { map ->
                // La mappa si gira con due dita. Se è girata, compare la bussola: un tocco e torna con il nord in alto.
                map.uiSettings.isRotateGesturesEnabled = true
                map.uiSettings.isCompassEnabled = true
                map.uiSettings.setCompassFadeFacingNorth(true)
                map.uiSettings.compassGravity = android.view.Gravity.TOP or android.view.Gravity.END
                val m = (16 * ctx.resources.displayMetrics.density).toInt()
                map.uiSettings.setCompassMargins(0, m, m, 0)
                // Ricordiamo quando tocchi la mappa: dopo 5 secondi, in navigazione, torna a seguirti.
                map.addOnMoveListener(object : MapLibreMap.OnMoveListener {
                    override fun onMoveBegin(d: org.maplibre.android.gestures.MoveGestureDetector) { Mappa.ultimoTocco = System.currentTimeMillis() }
                    override fun onMove(d: org.maplibre.android.gestures.MoveGestureDetector) { Mappa.ultimoTocco = System.currentTimeMillis() }
                    override fun onMoveEnd(d: org.maplibre.android.gestures.MoveGestureDetector) { Mappa.ultimoTocco = System.currentTimeMillis() }
                })
                map.addOnScaleListener(object : MapLibreMap.OnScaleListener {
                    override fun onScaleBegin(d: org.maplibre.android.gestures.StandardScaleGestureDetector) { Mappa.ultimoTocco = System.currentTimeMillis() }
                    override fun onScale(d: org.maplibre.android.gestures.StandardScaleGestureDetector) { Mappa.ultimoTocco = System.currentTimeMillis() }
                    override fun onScaleEnd(d: org.maplibre.android.gestures.StandardScaleGestureDetector) { Mappa.ultimoTocco = System.currentTimeMillis() }
                })
                map.addOnRotateListener(object : MapLibreMap.OnRotateListener {
                    override fun onRotateBegin(d: org.maplibre.android.gestures.RotateGestureDetector) { Mappa.ultimoTocco = System.currentTimeMillis() }
                    override fun onRotate(d: org.maplibre.android.gestures.RotateGestureDetector) { Mappa.ultimoTocco = System.currentTimeMillis() }
                    override fun onRotateEnd(d: org.maplibre.android.gestures.RotateGestureDetector) { Mappa.ultimoTocco = System.currentTimeMillis() }
                })
                map.setStyle(Style.Builder().fromUri(Mappa.STILE)) { style ->
                    runCatching { Mappa.vieVisibili(style) }
                    pronta(map, style)
                }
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
            persa() // la mappa sparisce: chi la usa deve dimenticare il vecchio stile
            vista.onDestroy()
        }
    }
    AndroidView(factory = { vista }, modifier = modifier)
}
