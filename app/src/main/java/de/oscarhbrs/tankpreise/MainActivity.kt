package de.oscarhbrs.tankpreise

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import java.util.Calendar
import kotlin.math.max

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var favorites: Favorites
    private lateinit var iconFactory: MarkerIconFactory
    private lateinit var cache: StationCache
    private val api = TankerkoenigApi()

    private lateinit var mapView: MapView
    private var map: MapLibreMap? = null
    private var style: Style? = null
    private val addedImages = HashSet<String>()

    private lateinit var fuelGroup: MaterialButtonToggleGroup
    private lateinit var openChip: Chip
    private lateinit var statusText: TextView
    private lateinit var progress: LinearProgressIndicator
    private lateinit var card: MaterialCardView
    private lateinit var cardTitle: TextView
    private lateinit var cardSubtitle: TextView
    private lateinit var cardStatus: TextView
    private lateinit var cardFavorite: ImageButton
    private lateinit var priceViews: Map<Fuel, TextView>

    private val stations = LinkedHashMap<String, Station>()
    private val loadedAreas = mutableListOf<LoadedArea>()
    private var loadJob: Job? = null
    private var waitJob: Job? = null
    private var selected: Station? = null
    private var fuel = Fuel.E5
    private var onlyOpen = false
    private var lastError: String? = null
    private var centerOnLocationWhenReady = false

    private val locationPermission =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            if (result.values.any { it }) {
                enableLocation(centerNow = true)
            } else {
                toast("Ohne Standort kannst du die Karte trotzdem frei verschieben.")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapLibre.getInstance(applicationContext)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)

        prefs = Prefs(this)
        favorites = Favorites(this)
        iconFactory = MarkerIconFactory(resources)
        cache = StationCache(this)
        restoreCache()
        fuel = prefs.fuel
        onlyOpen = prefs.onlyOpen

        bindViews()
        setupInsets()
        setupControls()

        mapView = findViewById(R.id.map)
        mapView.onCreate(savedInstanceState)
        mapView.getMapAsync { m -> setupMap(m) }

        if (prefs.apiKey.isBlank()) showApiKeyDialog()

        if (hasLocationPermission()) {
            centerOnLocationWhenReady = !prefs.hasSavedCamera
        } else if (!prefs.hasSavedCamera) {
            requestLocationPermission()
        }
    }

    override fun onStart() {
        super.onStart()
        mapView.onStart()
    }

    override fun onResume() {
        super.onResume()
        mapView.onResume()
    }

    override fun onPause() {
        super.onPause()
        mapView.onPause()
        val cam = map?.cameraPosition
        val target = cam?.target
        if (cam != null && target != null) prefs.saveCamera(target.latitude, target.longitude, cam.zoom)
    }

    override fun onStop() {
        super.onStop()
        mapView.onStop()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        mapView.onLowMemory()
    }

    override fun onDestroy() {
        super.onDestroy()
        mapView.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        mapView.onSaveInstanceState(outState)
    }

    // ---------------------------------------------------------------- Setup

    private fun bindViews() {
        fuelGroup = findViewById(R.id.fuel_group)
        openChip = findViewById(R.id.chip_open)
        statusText = findViewById(R.id.status_text)
        progress = findViewById(R.id.progress)
        card = findViewById(R.id.station_card)
        cardTitle = findViewById(R.id.card_title)
        cardSubtitle = findViewById(R.id.card_subtitle)
        cardStatus = findViewById(R.id.card_status)
        cardFavorite = findViewById(R.id.btn_favorite)
        priceViews = mapOf(
            Fuel.E5 to findViewById(R.id.price_e5),
            Fuel.E10 to findViewById(R.id.price_e10),
            Fuel.DIESEL to findViewById(R.id.price_diesel)
        )
    }

    private fun setupInsets() {
        val top = findViewById<View>(R.id.top_container)
        val bottom = findViewById<View>(R.id.bottom_container)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            top.updatePadding(left = bars.left, top = bars.top, right = bars.right)
            bottom.updatePadding(left = bars.left, right = bars.right, bottom = bars.bottom)
            insets
        }
    }

    private fun isDarkMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun setupMap(m: MapLibreMap) {
        map = m
        m.uiSettings.isLogoEnabled = false
        m.uiSettings.isAttributionEnabled = false
        m.uiSettings.isRotateGesturesEnabled = false
        m.uiSettings.isTiltGesturesEnabled = false
        m.uiSettings.isCompassEnabled = false
        m.setMinZoomPreference(4.0)
        m.setMaxZoomPreference(19.0)

        m.cameraPosition = CameraPosition.Builder()
            .target(LatLng(prefs.cameraLat, prefs.cameraLng))
            .zoom(prefs.cameraZoom)
            .build()

        m.addOnCameraIdleListener { onCameraIdle() }
        m.addOnMapClickListener { point -> onMapClick(point) }

        val styleUrl = if (isDarkMode()) STYLE_DARK else STYLE_LIGHT
        m.setStyle(Style.Builder().fromUri(styleUrl)) { loaded ->
            style = loaded
            addedImages.clear()
            loaded.addSource(GeoJsonSource(SOURCE_ID))
            loaded.addLayer(
                SymbolLayer(LAYER_ID, SOURCE_ID).withProperties(
                    PropertyFactory.iconImage(Expression.get("icon")),
                    PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
                    PropertyFactory.iconAllowOverlap(true),
                    PropertyFactory.iconIgnorePlacement(true),
                    PropertyFactory.symbolSortKey(Expression.get("sort"))
                )
            )
            if (hasLocationPermission()) enableLocation(centerNow = centerOnLocationWhenReady)
            onCameraIdle()
        }
    }

    private fun setupControls() {
        fuelGroup.check(
            when (fuel) {
                Fuel.E5 -> R.id.btn_e5
                Fuel.E10 -> R.id.btn_e10
                Fuel.DIESEL -> R.id.btn_diesel
            }
        )
        fuelGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            fuel = when (checkedId) {
                R.id.btn_e10 -> Fuel.E10
                R.id.btn_diesel -> Fuel.DIESEL
                else -> Fuel.E5
            }
            prefs.fuel = fuel
            val current = selected
            if (current != null) showCard(current) else refreshMarkers()
        }

        openChip.isChecked = onlyOpen
        openChip.setOnCheckedChangeListener { _, checked ->
            onlyOpen = checked
            prefs.onlyOpen = checked
            refreshMarkers()
        }

        findViewById<ImageButton>(R.id.btn_key).setOnClickListener { showApiKeyDialog() }
        findViewById<ImageButton>(R.id.btn_refresh).setOnClickListener {
            loadedAreas.clear()
            maybeLoad(force = true)
        }
        findViewById<FloatingActionButton>(R.id.fab_location).setOnClickListener {
            if (hasLocationPermission()) enableLocation(centerNow = true) else requestLocationPermission()
        }
        findViewById<FloatingActionButton>(R.id.fab_list).setOnClickListener { showListSheet() }
        findViewById<ImageButton>(R.id.btn_close_card).setOnClickListener { hideCard() }

        cardFavorite.setOnClickListener {
            val s = selected ?: return@setOnClickListener
            val nowFavorite = favorites.toggle(s)
            toast(if (nowFavorite) "Zu Favoriten hinzugefügt" else "Aus Favoriten entfernt")
            updateFavoriteButton(s)
            refreshMarkers()
        }
        findViewById<MaterialButton>(R.id.btn_route).setOnClickListener {
            selected?.let { startNavigation(it) }
        }
    }

    // ---------------------------------------------------------------- Laden

    private fun onCameraIdle() {
        refreshMarkers()
        maybeLoad()
    }

    private fun currentZoom(): Double = map?.cameraPosition?.zoom ?: 0.0

    /** Gecachte Daten sind 10 Minuten gültig – und nach 12 Uhr nicht mehr, wenn sie von vorher stammen. */
    private fun isFresh(area: LoadedArea, now: Long): Boolean {
        if (now - area.time > CACHE_MS) return false
        val noon = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 12)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        return !(area.time < noon && now >= noon)
    }

    private fun restoreCache() {
        val (cachedStations, cachedAreas) = cache.load()
        val now = System.currentTimeMillis()
        val fresh = cachedAreas.filter { isFresh(it, now) }
        loadedAreas.addAll(fresh)
        // Nur Tankstellen behalten, deren Preise noch aktuell sind
        cachedStations.filter { s ->
            fresh.any { a -> LatLng(a.lat, a.lng).distanceTo(LatLng(s.lat, s.lng)) / 1000.0 <= a.radiusKm + 0.5 }
        }.forEach { stations[it.id] = it }
    }

    private fun maybeLoad(force: Boolean = false) {
        val m = map ?: return
        val key = prefs.apiKey
        if (key.isBlank()) {
            statusText.text = "Kein API-Key – tippe oben auf den Schlüssel"
            return
        }
        if (currentZoom() < MIN_LOAD_ZOOM) return
        if (loadJob?.isActive == true) return // läuft schon, danach wird neu geprüft

        val center = m.cameraPosition.target ?: return
        val bounds = m.projection.visibleRegion.latLngBounds
        val neededKm = (center.distanceTo(LatLng(bounds.latitudeNorth, bounds.longitudeEast)) / 1000.0)
            .coerceAtMost(MAX_RADIUS_KM)

        val now = System.currentTimeMillis()
        loadedAreas.removeAll { !isFresh(it, now) }
        val covered = loadedAreas.any {
            LatLng(it.lat, it.lng).distanceTo(center) / 1000.0 + neededKm <= it.radiusKm + 0.05
        }
        if (covered && !force) return

        // Höchstens eine Abfrage pro Minute (Vorgabe von Tankerkönig)
        val wait = prefs.lastRequestTime + MIN_REQUEST_INTERVAL_MS - now
        if (wait > 0) {
            waitJob?.cancel()
            statusText.text = "Nächste Abfrage in ${(wait + 999) / 1000} s …"
            waitJob = lifecycleScope.launch {
                delay(wait)
                maybeLoad(force)
            }
            return
        }
        waitJob?.cancel()
        prefs.lastRequestTime = now

        // Immer den vollen Umkreis von 25 km laden, damit Verschieben in der Nähe nichts neu abfragt
        loadJob = lifecycleScope.launch {
            progress.isVisible = true
            var success = false
            try {
                val result = api.list(center.latitude, center.longitude, MAX_RADIUS_KM, key)
                result.forEach { stations[it.id] = it }
                loadedAreas.add(LoadedArea(center.latitude, center.longitude, MAX_RADIUS_KM, System.currentTimeMillis()))
                lastError = null
                success = true
                val snapshotStations = stations.values.toList()
                val snapshotAreas = loadedAreas.toList()
                withContext(Dispatchers.IO) { cache.save(snapshotStations, snapshotAreas) }
                refreshMarkers()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e.message ?: "Keine Verbindung"
                statusText.text = "Fehler: $lastError"
            } finally {
                progress.isVisible = false
            }
            // Falls die Karte inzwischen woandershin verschoben wurde
            if (success) mapView.post { maybeLoad() }
        }
    }

    private fun visibleStations(): List<Station> {
        val m = map ?: return emptyList()
        val bounds = m.projection.visibleRegion.latLngBounds
        return stations.values.filter {
            bounds.contains(LatLng(it.lat, it.lng)) && (!onlyOpen || it.isOpen)
        }
    }

    // ---------------------------------------------------------------- Karte

    private fun refreshMarkers() {
        val loadedStyle = style ?: return
        val visible = visibleStations()
        val prices = visible.filter { it.isOpen }.mapNotNull { it.price(fuel) }
        val min = prices.minOrNull()
        val max = prices.maxOrNull()

        // Günstige (und die ausgewählte) Tankstelle sollen oben liegen
        val shown = visible
            .sortedBy { it.price(fuel) ?: Double.MAX_VALUE }
            .take(MAX_MARKERS)

        val features = ArrayList<Feature>(shown.size)
        shown.forEachIndexed { index, s ->
            val p = s.price(fuel)
            val color = if (p == null || !s.isOpen || min == null || max == null) {
                PriceColors.GREY
            } else {
                PriceColors.color(p, min, max)
            }
            val isSelected = s.id == selected?.id
            val (imageName, bitmap) = iconFactory.get(Format.price(p), color, favorites.isFavorite(s.id), isSelected)
            if (addedImages.add(imageName)) loadedStyle.addImage(imageName, bitmap)

            val feature = Feature.fromGeometry(Point.fromLngLat(s.lng, s.lat))
            feature.addStringProperty("id", s.id)
            feature.addStringProperty("icon", imageName)
            feature.addNumberProperty("sort", if (isSelected) 100_000 else shown.size - index)
            features.add(feature)
        }
        loadedStyle.getSourceAs<GeoJsonSource>(SOURCE_ID)?.setGeoJson(FeatureCollection.fromFeatures(features))

        statusText.text = when {
            prefs.apiKey.isBlank() -> "Kein API-Key – tippe oben auf den Schlüssel"
            visible.isEmpty() && currentZoom() < MIN_LOAD_ZOOM -> "Reinzoomen, um Preise zu laden"
            visible.isEmpty() && lastError != null -> "Fehler: $lastError"
            visible.isEmpty() -> "Keine Tankstellen im Ausschnitt"
            min != null && max != null ->
                "${visible.size} Tankstellen · ${Format.price(min)} – ${Format.price(max)} €"
            else -> "${visible.size} Tankstellen · keine ${fuel.label}-Preise"
        }
    }

    private fun onMapClick(point: LatLng): Boolean {
        val m = map ?: return false
        val screen = m.projection.toScreenLocation(point)
        val slop = 8f * resources.displayMetrics.density
        val hits = m.queryRenderedFeatures(
            RectF(screen.x - slop, screen.y - slop, screen.x + slop, screen.y + slop),
            LAYER_ID
        )
        val id = hits.firstOrNull()?.getStringProperty("id")
        val station = id?.let { stations[it] }
        if (station != null) showCard(station) else hideCard()
        return true
    }

    // ---------------------------------------------------------------- Detailkarte

    private fun showCard(s: Station) {
        selected = s
        cardTitle.text = s.title
        val showName = s.brand.isNotBlank() && s.name.isNotBlank() && !s.name.equals(s.brand, ignoreCase = true)
        cardSubtitle.text = if (showName) "${s.name.prettify()}\n${s.address}" else s.address

        for ((f, view) in priceViews) {
            view.text = "${f.label}\n${Format.price(s.price(f))}"
            val active = f == fuel
            view.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            view.alpha = if (active) 1f else 0.55f
        }

        val distance = myLocation()?.let { Format.distance(it.distanceTo(LatLng(s.lat, s.lng))) }
        cardStatus.text = listOfNotNull(
            if (s.isOpen) "Geöffnet" else "Geschlossen",
            distance?.let { "$it entfernt" }
        ).joinToString(" · ")
        cardStatus.setTextColor(
            ContextCompat.getColor(this, if (s.isOpen) R.color.open_green else R.color.closed_red)
        )

        updateFavoriteButton(s)
        card.isVisible = true
        refreshMarkers()
    }

    private fun hideCard() {
        if (selected == null && !card.isVisible) return
        selected = null
        card.isVisible = false
        refreshMarkers()
    }

    private fun updateFavoriteButton(s: Station) {
        val fav = favorites.isFavorite(s.id)
        cardFavorite.setImageResource(if (fav) R.drawable.ic_star else R.drawable.ic_star_border)
        val normal = MaterialColors.getColor(cardFavorite, com.google.android.material.R.attr.colorOnSurfaceVariant)
        cardFavorite.imageTintList = ColorStateList.valueOf(if (fav) PriceColors.GOLD else normal)
    }

    private fun startNavigation(s: Station) {
        // Startet direkt die Navigation in Google Maps, sonst Routenplanung im Browser/anderer App
        val nav = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=${s.lat},${s.lng}&mode=d"))
            .setPackage("com.google.android.apps.maps")
        try {
            startActivity(nav)
        } catch (e: ActivityNotFoundException) {
            val web = Uri.parse("https://www.google.com/maps/dir/?api=1&destination=${s.lat},${s.lng}&travelmode=driving")
            try {
                startActivity(Intent(Intent.ACTION_VIEW, web))
            } catch (e2: ActivityNotFoundException) {
                toast("Keine Karten-App gefunden")
            }
        }
    }

    // ---------------------------------------------------------------- Liste

    private fun showListSheet() {
        val dialog = BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.sheet_list, null)
        val title = view.findViewById<TextView>(R.id.list_title)
        val toggle = view.findViewById<MaterialButtonToggleGroup>(R.id.list_toggle)
        val empty = view.findViewById<TextView>(R.id.list_empty)
        val recycler = view.findViewById<RecyclerView>(R.id.list_recycler)

        title.text = "${fuel.label} – sortiert nach Preis"
        val adapter = StationAdapter(fuel, { favorites.isFavorite(it) }) { s ->
            dialog.dismiss()
            if (!stations.containsKey(s.id)) stations[s.id] = s
            map?.animateCamera(
                CameraUpdateFactory.newLatLngZoom(LatLng(s.lat, s.lng), max(currentZoom(), 14.0)), 600
            )
            showCard(s)
        }
        recycler.layoutManager = LinearLayoutManager(this)
        recycler.adapter = adapter

        val byPrice = compareBy<Station>({ it.price(fuel) == null }, { !it.isOpen }, { it.price(fuel) })

        fun showNearby() {
            val list = visibleStations().filter { it.price(fuel) != null }.sortedWith(byPrice)
            adapter.submit(list, currentOrigin())
            empty.text = "Keine Tankstellen mit Preis im Kartenausschnitt."
            empty.isVisible = list.isEmpty()
        }

        fun showFavorites() {
            val favs = favorites.all()
            if (favs.isEmpty()) {
                adapter.submit(emptyList(), null)
                empty.text = "Noch keine Favoriten.\nTipp auf eine Tankstelle und dann auf den Stern."
                empty.isVisible = true
                return
            }
            empty.isVisible = false
            adapter.submit(favs.map { stations[it.id] ?: it }.sortedWith(byPrice), currentOrigin())

            val key = prefs.apiKey
            if (key.isBlank()) return
            lifecycleScope.launch {
                try {
                    val prices = api.prices(favs.map { it.id }, key)
                    val updated = favs.map { f ->
                        val p = prices[f.id]
                        if (p != null) {
                            (stations[f.id] ?: f).copy(isOpen = p.isOpen, e5 = p.e5, e10 = p.e10, diesel = p.diesel)
                        } else {
                            stations[f.id] ?: f
                        }
                    }
                    updated.forEach { stations[it.id] = it }
                    if (dialog.isShowing && toggle.checkedButtonId == R.id.list_favorites) {
                        adapter.submit(updated.sortedWith(byPrice), currentOrigin())
                    }
                    refreshMarkers()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    toast("Favoriten-Preise: ${e.message}")
                }
            }
        }

        toggle.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            if (checkedId == R.id.list_favorites) showFavorites() else showNearby()
        }
        toggle.check(R.id.list_nearby)

        dialog.setContentView(view)
        dialog.show()
    }

    private fun currentOrigin(): LatLng? = myLocation() ?: map?.cameraPosition?.target

    // ---------------------------------------------------------------- API-Key

    private fun showApiKeyDialog() {
        val input = EditText(this).apply {
            setText(prefs.apiKey)
            hint = "00000000-0000-0000-0000-000000000000"
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        }
        val pad = (22 * resources.displayMetrics.density).toInt()
        val container = FrameLayout(this).apply {
            setPadding(pad, 0, pad, 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Tankerkönig API-Key")
            .setMessage(R.string.api_key_message)
            .setView(container)
            .setPositiveButton("Speichern") { _, _ ->
                prefs.apiKey = input.text.toString().trim()
                stations.clear()
                loadedAreas.clear()
                lastError = null
                refreshMarkers()
                maybeLoad(force = true)
            }
            .setNeutralButton("Key anfordern") { _, _ ->
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(KEY_URL)))
                } catch (e: ActivityNotFoundException) {
                    toast(KEY_URL)
                }
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    // ---------------------------------------------------------------- Standort

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun requestLocationPermission() {
        locationPermission.launch(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        )
    }

    private fun myLocation(): LatLng? {
        val m = map ?: return null
        val lc = m.locationComponent
        if (!lc.isLocationComponentActivated) return null
        val loc = try {
            lc.lastKnownLocation
        } catch (e: SecurityException) {
            null
        } ?: return null
        return LatLng(loc.latitude, loc.longitude)
    }

    @SuppressLint("MissingPermission")
    private fun enableLocation(centerNow: Boolean) {
        val m = map
        val loadedStyle = style
        if (m == null || loadedStyle == null) {
            // Karte noch nicht fertig geladen – wird im Style-Callback nachgeholt
            centerOnLocationWhenReady = centerOnLocationWhenReady || centerNow
            return
        }
        val lc = m.locationComponent
        if (!lc.isLocationComponentActivated) {
            lc.activateLocationComponent(
                LocationComponentActivationOptions.builder(this, loadedStyle)
                    .useDefaultLocationEngine(true)
                    .build()
            )
        }
        lc.isLocationComponentEnabled = true
        lc.renderMode = RenderMode.NORMAL
        if (centerNow) {
            centerOnLocationWhenReady = false
            // Folgt dem Standort, bis man die Karte selbst verschiebt
            lc.cameraMode = CameraMode.TRACKING
            lc.zoomWhileTracking(max(currentZoom(), 13.5))
            if (lc.lastKnownLocation == null) toast("Standort wird gesucht …")
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    companion object {
        private const val MIN_LOAD_ZOOM = 9.0
        private const val MAX_RADIUS_KM = 25.0
        private const val CACHE_MS = 10 * 60 * 1000L
        private const val MIN_REQUEST_INTERVAL_MS = 60 * 1000L
        private const val MAX_MARKERS = 400
        private const val KEY_URL = "https://onboarding.tankerkoenig.de"
        private const val SOURCE_ID = "stations"
        private const val LAYER_ID = "stations-layer"
        private const val STYLE_LIGHT = "https://tiles.openfreemap.org/styles/positron"
        private const val STYLE_DARK = "https://tiles.openfreemap.org/styles/dark"
    }
}
