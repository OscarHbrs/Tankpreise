package de.oscarhbrs.tankpreise

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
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
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.osmdroid.config.Configuration
import org.osmdroid.events.DelayedMapListener
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.FolderOverlay
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay
import kotlin.math.max

class MainActivity : AppCompatActivity() {

    private data class LoadedArea(val center: GeoPoint, val radiusKm: Double, val time: Long)

    private lateinit var prefs: Prefs
    private lateinit var favorites: Favorites
    private lateinit var iconFactory: MarkerIconFactory
    private val api = TankerkoenigApi()

    private lateinit var map: MapView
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

    private val markerFolder = FolderOverlay()
    private var locationOverlay: MyLocationNewOverlay? = null

    private val stations = LinkedHashMap<String, Station>()
    private val loadedAreas = mutableListOf<LoadedArea>()
    private var loadJob: Job? = null
    private var selected: Station? = null
    private var fuel = Fuel.E5
    private var onlyOpen = false
    private var lastError: String? = null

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
        Configuration.getInstance().apply {
            load(applicationContext, getSharedPreferences("osmdroid", MODE_PRIVATE))
            userAgentValue = packageName
        }
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)

        prefs = Prefs(this)
        favorites = Favorites(this)
        iconFactory = MarkerIconFactory(resources)
        fuel = prefs.fuel
        onlyOpen = prefs.onlyOpen

        bindViews()
        setupInsets()
        setupMap()
        setupControls()

        if (prefs.apiKey.isBlank()) showApiKeyDialog()

        if (hasLocationPermission()) {
            enableLocation(centerNow = !prefs.hasSavedCamera)
        } else if (!prefs.hasSavedCamera) {
            requestLocationPermission()
        }
    }

    override fun onResume() {
        super.onResume()
        map.onResume()
        if (hasLocationPermission()) locationOverlay?.enableMyLocation()
    }

    override fun onPause() {
        super.onPause()
        map.onPause()
        locationOverlay?.disableMyLocation()
        val c = map.mapCenter
        prefs.saveCamera(c.latitude, c.longitude, map.zoomLevelDouble)
    }

    // ---------------------------------------------------------------- Setup

    private fun bindViews() {
        map = findViewById(R.id.map)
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

    private fun setupMap() {
        map.setTileSource(TileSourceFactory.MAPNIK)
        map.setMultiTouchControls(true)
        map.setTilesScaledToDpi(true)
        map.zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
        map.setMinZoomLevel(5.0)
        map.setMaxZoomLevel(19.0)

        // Tippen auf freie Kartenfläche schließt die Detailkarte
        map.overlays.add(MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint?): Boolean {
                hideCard()
                return true
            }

            override fun longPressHelper(p: GeoPoint?): Boolean = false
        }))
        map.overlays.add(markerFolder)

        map.controller.setZoom(prefs.cameraZoom)
        map.controller.setCenter(GeoPoint(prefs.cameraLat, prefs.cameraLng))

        map.addMapListener(DelayedMapListener(object : MapListener {
            override fun onScroll(event: ScrollEvent?): Boolean {
                onCameraIdle()
                return false
            }

            override fun onZoom(event: ZoomEvent?): Boolean {
                onCameraIdle()
                return false
            }
        }, 600))

        map.addOnFirstLayoutListener { _, _, _, _, _ -> onCameraIdle() }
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

    private fun maybeLoad(force: Boolean = false) {
        val key = prefs.apiKey
        if (key.isBlank()) {
            statusText.text = "Kein API-Key – tippe oben auf den Schlüssel"
            return
        }
        if (map.zoomLevelDouble < MIN_LOAD_ZOOM) return

        val c = map.mapCenter
        val center = GeoPoint(c.latitude, c.longitude)
        val bb = map.boundingBox
        val neededKm = center.distanceToAsDouble(GeoPoint(bb.latNorth, bb.lonEast)) / 1000.0
        val radius = neededKm.coerceIn(1.0, MAX_RADIUS_KM)

        val now = SystemClock.elapsedRealtime()
        loadedAreas.removeAll { now - it.time > CACHE_MS }
        val alreadyLoaded = loadedAreas.any {
            it.center.distanceToAsDouble(center) / 1000.0 + radius <= it.radiusKm + 0.05
        }
        if (alreadyLoaded && !force) return

        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            progress.isVisible = true
            try {
                val result = api.list(center.latitude, center.longitude, radius, key)
                result.forEach { stations[it.id] = it }
                loadedAreas.add(LoadedArea(center, radius, SystemClock.elapsedRealtime()))
                lastError = null
                refreshMarkers()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e.message ?: "Keine Verbindung"
                statusText.text = "Fehler: $lastError"
            } finally {
                if (isActive) progress.isVisible = false
            }
        }
    }

    private fun visibleStations(): List<Station> {
        val bb = map.boundingBox
        return stations.values.filter { bb.contains(it.lat, it.lng) && (!onlyOpen || it.isOpen) }
    }

    // ---------------------------------------------------------------- Karte

    private fun refreshMarkers() {
        val visible = visibleStations()
        val prices = visible.filter { it.isOpen }.mapNotNull { it.price(fuel) }
        val min = prices.minOrNull()
        val max = prices.maxOrNull()

        markerFolder.items.clear()

        // Teure zuerst zeichnen, damit günstige (und die ausgewählte) obenauf liegen
        val shown = visible
            .sortedBy { it.price(fuel) ?: Double.MAX_VALUE }
            .take(MAX_MARKERS)
            .reversed()
            .sortedBy { it.id == selected?.id }

        for (s in shown) {
            val p = s.price(fuel)
            val color = if (p == null || !s.isOpen || min == null || max == null) {
                PriceColors.GREY
            } else {
                PriceColors.color(p, min, max)
            }
            val marker = Marker(map)
            marker.position = GeoPoint(s.lat, s.lng)
            marker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            marker.icon = iconFactory.create(
                Format.price(p), color, favorites.isFavorite(s.id), s.id == selected?.id
            )
            marker.setOnMarkerClickListener { _, _ ->
                showCard(s)
                true
            }
            markerFolder.add(marker)
        }
        map.invalidate()

        statusText.text = when {
            prefs.apiKey.isBlank() -> "Kein API-Key – tippe oben auf den Schlüssel"
            visible.isEmpty() && map.zoomLevelDouble < MIN_LOAD_ZOOM -> "Reinzoomen, um Preise zu laden"
            visible.isEmpty() && lastError != null -> "Fehler: $lastError"
            visible.isEmpty() -> "Keine Tankstellen im Ausschnitt"
            min != null && max != null ->
                "${visible.size} Tankstellen · ${Format.price(min)} – ${Format.price(max)} €"
            else -> "${visible.size} Tankstellen · keine ${fuel.label}-Preise"
        }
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

        val myLocation = locationOverlay?.myLocation
        val distance = myLocation?.let {
            Format.distance(GeoPoint(it.latitude, it.longitude).distanceToAsDouble(GeoPoint(s.lat, s.lng)))
        }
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
        cardFavorite.imageTintList = ColorStateList.valueOf(if (fav) PriceColors.GOLD else ICON_GREY)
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
            map.controller.animateTo(GeoPoint(s.lat, s.lng), max(map.zoomLevelDouble, 14.0), 600L)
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

    private fun currentOrigin(): GeoPoint {
        locationOverlay?.myLocation?.let { return GeoPoint(it.latitude, it.longitude) }
        val c = map.mapCenter
        return GeoPoint(c.latitude, c.longitude)
    }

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

    @SuppressLint("MissingPermission")
    private fun enableLocation(centerNow: Boolean) {
        val overlay = locationOverlay ?: MyLocationNewOverlay(GpsMyLocationProvider(this), map).also {
            locationOverlay = it
            map.overlays.add(it)
        }
        overlay.enableMyLocation()
        if (!centerNow) return

        val loc = overlay.myLocation
        if (loc != null) {
            map.controller.animateTo(loc, max(map.zoomLevelDouble, 13.0), 800L)
        } else {
            toast("Standort wird gesucht …")
            overlay.runOnFirstFix {
                runOnUiThread {
                    overlay.myLocation?.let { map.controller.animateTo(it, max(map.zoomLevelDouble, 13.0), 800L) }
                }
            }
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    companion object {
        private const val MIN_LOAD_ZOOM = 9.0
        private const val MAX_RADIUS_KM = 25.0
        private const val CACHE_MS = 5 * 60 * 1000L
        private const val MAX_MARKERS = 400
        private const val KEY_URL = "https://onboarding.tankerkoenig.de"
        private val ICON_GREY = android.graphics.Color.rgb(73, 69, 79)
    }
}
