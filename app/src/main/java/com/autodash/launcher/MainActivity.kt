package com.autodash.launcher

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.autodash.launcher.data.AppEntry
import com.autodash.launcher.data.ManeuverDirection
import com.autodash.launcher.data.NavRoute
import com.autodash.launcher.data.PlaceResult
import com.autodash.launcher.data.PrefsManager
import com.autodash.launcher.data.SavedPlace
import com.autodash.launcher.databinding.ActivityMainBinding
import com.autodash.launcher.nav.NavigationService
import com.autodash.launcher.nav.VoiceGuidanceManager
import com.autodash.launcher.ui.AppDrawerAdapter
import com.autodash.launcher.ui.QuickAppAdapter
import com.autodash.launcher.ui.SearchResultAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity(), LocationListener {

    private enum class Tab {
        DASHBOARD, MAP, SEARCH, APPS, SETTINGS
    }

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: PrefsManager
    private lateinit var navService: NavigationService
    private lateinit var voiceManager: VoiceGuidanceManager
    private lateinit var locationManager: LocationManager

    private lateinit var searchAdapter: SearchResultAdapter
    private lateinit var appDrawerAdapter: AppDrawerAdapter
    private lateinit var quickAppAdapter: QuickAppAdapter

    private var currentTab = Tab.DASHBOARD
    private var allInstalledApps: List<AppEntry> = emptyList()

    // Map overlays
    private var carMarker: Marker? = null
    private var destMarker: Marker? = null
    private var routePolyline: Polyline? = null
    private var isFollowingGps = true
    private var programmaticCameraMove = false

    // GPS & Trip state (Default fallback: Jakarta Monas when no GPS fix yet)
    private var currentPoint = GeoPoint(-6.175392, 106.827153)
    private var hasRealGpsFix = false
    private var currentSpeedKmh = 0f
    private var currentBearing = 0f
    private var currentAccuracyMeters = 0f
    private var currentProvider = "Belum ada sinyal"
    private var tripDistanceMeters = 0.0
    private var lastTripLocation: GeoPoint? = null

    // Active Turn-by-Turn Navigation state
    private var activeRoute: NavRoute? = null
    private var currentStepIndex = 0
    private var lastRerouteTimestamp = 0L
    private var isRerouting = false
    private var simDriveJob: Job? = null

    private val clockHandler = Handler(Looper.getMainLooper())
    private val clockFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val dateFormat = SimpleDateFormat("EEE, d MMM", Locale("id", "ID"))

    // Automotive Dark Map ColorFilter (Midnight Navy background + bright labels, shares OSM tile cache)
    private val darkMapColorFilter = ColorMatrixColorFilter(
        floatArrayOf(
            -0.88f, 0f, 0f, 0f, 232f,
            0f, -0.88f, 0f, 0f, 238f,
            0f, 0f, -0.84f, 0f, 248f,
            0f, 0f, 0f, 1f, 0f
        )
    )

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            startLocationUpdates()
            toast("Izin lokasi aktif")
        } else {
            updateGpsStatusUi()
            toast("Aktifkan izin lokasi untuk pelacakan GPS")
        }
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            if (level >= 0 && scale > 0) {
                val pct = (level * 100) / scale
                binding.tvBattery.text = if (isCharging) "⚡$pct%" else "$pct%"
            }
        }
    }

    private val clockRunnable = object : Runnable {
        override fun run() {
            val now = Date()
            binding.tvClock.text = clockFormat.format(now)
            binding.tvDate.text = dateFormat.format(now)
            clockHandler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = PrefsManager(this)
        navService = NavigationService()
        voiceManager = VoiceGuidanceManager(this)
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager

        applyImmersiveMode()
        applyKeepScreenOn(prefs.keepScreenOn)

        setupDockNavigation()
        setupMap()
        setupDashboardCompanion()
        setupSearchPanel()
        setupAppDrawer()
        setupSettingsPanel()
        setupBackBehavior()

        registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        requestOrStartLocation()
        loadInstalledAppsAsync()
        selectTab(Tab.DASHBOARD)
    }

    override fun onResume() {
        super.onResume()
        applyImmersiveMode()
        binding.mapView.onResume()
        clockHandler.post(clockRunnable)
        updateHomeLauncherStatusText()
        if (hasLocationPermission() && !prefs.simMode) {
            startLocationUpdates()
        }
    }

    override fun onPause() {
        super.onPause()
        clockHandler.removeCallbacks(clockRunnable)
        binding.mapView.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopSimDrive()
        try {
            unregisterReceiver(batteryReceiver)
        } catch (_: Exception) {
        }
        try {
            locationManager.removeUpdates(this)
        } catch (_: Exception) {
        }
        voiceManager.shutdown()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersiveMode()
    }

    private fun applyImmersiveMode() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, binding.root)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    private fun applyKeepScreenOn(enabled: Boolean) {
        if (enabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun setupBackBehavior() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (currentTab != Tab.DASHBOARD) {
                    selectTab(Tab.DASHBOARD)
                }
                // Never close when running as a Car Home Launcher
            }
        })
    }

    // -------------------------------------------------------------------------
    // DOCK & TAB NAVIGATION
    // -------------------------------------------------------------------------
    private fun setupDockNavigation() {
        binding.tabDashboard.setOnClickListener { selectTab(Tab.DASHBOARD) }
        binding.tabMap.setOnClickListener { selectTab(Tab.MAP) }
        binding.tabSearch.setOnClickListener { selectTab(Tab.SEARCH) }
        binding.tabApps.setOnClickListener { selectTab(Tab.APPS) }
        binding.tabSettings.setOnClickListener {
            updateDiagnosticsText()
            updateHomeLauncherStatusText()
            selectTab(Tab.SETTINGS)
        }
    }

    private fun selectTab(tab: Tab) {
        currentTab = tab
        hideKeyboard()

        val activeBg = ContextCompat.getDrawable(this, R.drawable.bg_dock_active)
        val cyan = ContextCompat.getColor(this, R.color.accent_cyan)
        val primary = ContextCompat.getColor(this, R.color.text_primary)
        val secondary = ContextCompat.getColor(this, R.color.text_secondary)

        val tabs = listOf(
            Triple(Tab.DASHBOARD, binding.tabDashboard, binding.ivTabDashboard),
            Triple(Tab.MAP, binding.tabMap, binding.ivTabMap),
            Triple(Tab.SEARCH, binding.tabSearch, binding.ivTabSearch),
            Triple(Tab.APPS, binding.tabApps, binding.ivTabApps),
            Triple(Tab.SETTINGS, binding.tabSettings, binding.ivTabSettings)
        )

        tabs.forEach { (t, container, icon) ->
            val selected = t == tab
            container.background = if (selected) activeBg else null
            icon.setColorFilter(if (selected) cyan else secondary)
            val labelView = container.getChildAt(1) as? TextView
            labelView?.setTextColor(if (selected) primary else secondary)
        }

        val showMapLayer = tab == Tab.DASHBOARD || tab == Tab.MAP
        binding.dashboardContainer.visibility = if (showMapLayer) View.VISIBLE else View.GONE
        binding.rightPanel.visibility = if (tab == Tab.DASHBOARD) View.VISIBLE else View.GONE
        binding.searchPanel.visibility = if (tab == Tab.SEARCH) View.VISIBLE else View.GONE
        binding.appsPanel.visibility = if (tab == Tab.APPS) View.VISIBLE else View.GONE
        binding.settingsPanel.visibility = if (tab == Tab.SETTINGS) View.VISIBLE else View.GONE
    }

    // -------------------------------------------------------------------------
    // OPENSTREETMAP SETUP & CONTROLS
    // -------------------------------------------------------------------------
    private fun setupMap() {
        val map = binding.mapView
        map.setTileSource(TileSourceFactory.MAPNIK)
        map.setMultiTouchControls(true)
        map.zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
        map.minZoomLevel = 4.0
        map.maxZoomLevel = 20.0
        map.isTilesScaledToDpi = true

        applyMapTheme(prefs.nightMap)

        map.controller.setZoom(16.0)
        map.controller.setCenter(currentPoint)

        // Car GPS marker
        carMarker = Marker(map).apply {
            position = currentPoint
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            icon = ContextCompat.getDrawable(this@MainActivity, R.drawable.ic_car_marker)
            title = "Posisi Anda"
            setInfoWindow(null)
        }
        map.overlays.add(carMarker)

        // Long-press anywhere on the map to immediately start navigation there
        val eventsOverlay = MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint?): Boolean = false

            override fun longPressHelper(p: GeoPoint?): Boolean {
                if (p == null) return false
                val label = String.format(Locale.US, "Titik Peta (%.4f, %.4f)", p.latitude, p.longitude)
                startNavigationTo(p.latitude, p.longitude, label)
                return true
            }
        })
        map.overlays.add(0, eventsOverlay)

        // Detect manual panning so camera doesn't fight the driver
        map.addMapListener(object : MapListener {
            override fun onScroll(event: ScrollEvent?): Boolean {
                if (!programmaticCameraMove && isFollowingGps) {
                    isFollowingGps = false
                    updateRecenterButtonTint()
                }
                return false
            }

            override fun onZoom(event: ZoomEvent?): Boolean = false
        })

        // Map floating controls
        binding.btnZoomIn.setOnClickListener { map.controller.zoomIn() }
        binding.btnZoomOut.setOnClickListener { map.controller.zoomOut() }
        binding.btnRecenter.setOnClickListener {
            isFollowingGps = true
            updateRecenterButtonTint()
            centerMapOnCurrentPoint(animate = true)
        }
        binding.btnMapTheme.setOnClickListener {
            val next = !prefs.nightMap
            prefs.nightMap = next
            binding.switchNightMap.isChecked = next
            applyMapTheme(next)
            toast(if (next) "Mode peta malam aktif" else "Mode peta siang aktif")
        }
        binding.btnMapHeading.setOnClickListener {
            val next = !prefs.headingUp
            prefs.headingUp = next
            binding.switchHeadingUp.isChecked = next
            if (!next) {
                binding.mapView.mapOrientation = 0f
            }
            updateHeadingButtonTint()
            toast(if (next) "Peta mengikuti arah mobil" else "Peta menghadap Utara")
        }
        binding.btnStopNavBanner.setOnClickListener { stopNavigation() }
        binding.gpsStatusChip.setOnClickListener {
            if (!hasLocationPermission()) {
                requestOrStartLocation()
            } else {
                selectTab(Tab.SETTINGS)
                updateDiagnosticsText()
            }
        }

        updateHeadingButtonTint()
        updateRecenterButtonTint()
    }

    private fun applyMapTheme(nightMode: Boolean) {
        binding.mapView.overlayManager.tilesOverlay.setColorFilter(
            if (nightMode) darkMapColorFilter else null
        )
        binding.mapView.invalidate()
        val tint = if (nightMode) R.color.accent_cyan else R.color.accent_amber
        binding.btnMapTheme.setColorFilter(ContextCompat.getColor(this, tint))
    }

    private fun updateHeadingButtonTint() {
        val tint = if (prefs.headingUp) R.color.accent_cyan else R.color.text_secondary
        binding.btnMapHeading.setColorFilter(ContextCompat.getColor(this, tint))
    }

    private fun updateRecenterButtonTint() {
        val tint = if (isFollowingGps) R.color.accent_cyan else R.color.text_secondary
        binding.btnRecenter.setColorFilter(ContextCompat.getColor(this, tint))
    }

    private fun centerMapOnCurrentPoint(animate: Boolean) {
        programmaticCameraMove = true
        if (animate) {
            binding.mapView.controller.animateTo(currentPoint)
        } else {
            binding.mapView.controller.setCenter(currentPoint)
        }
        if (prefs.headingUp && (currentSpeedKmh > 4f || simDriveJob?.isActive == true)) {
            binding.mapView.mapOrientation = -currentBearing
            carMarker?.rotation = 0f
        } else {
            binding.mapView.mapOrientation = 0f
            carMarker?.rotation = -currentBearing
        }
        binding.mapView.postDelayed({ programmaticCameraMove = false }, 350L)
    }

    // -------------------------------------------------------------------------
    // NATIVE ANDROID GPS (100% GMS-FREE)
    // -------------------------------------------------------------------------
    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    private fun requestOrStartLocation() {
        if (hasLocationPermission()) {
            startLocationUpdates()
        } else {
            locationPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
        updateGpsStatusUi()
    }

    @Suppress("MissingPermission")
    private fun startLocationUpdates() {
        if (!hasLocationPermission()) return
        try {
            locationManager.removeUpdates(this)
            val providers = listOf(
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER
            )
            var bestLast: Location? = null
            for (provider in providers) {
                if (locationManager.isProviderEnabled(provider)) {
                    locationManager.requestLocationUpdates(provider, 1000L, 1f, this)
                    val last = locationManager.getLastKnownLocation(provider)
                    if (last != null && (bestLast == null || last.time > bestLast.time)) {
                        bestLast = last
                    }
                }
            }
            if (bestLast != null && !prefs.simMode) {
                onNewPosition(
                    lat = bestLast.latitude,
                    lon = bestLast.longitude,
                    speedMps = bestLast.speed,
                    bearing = bestLast.bearing,
                    accuracy = bestLast.accuracy,
                    provider = bestLast.provider ?: "GPS",
                    isSimulated = false
                )
            }
        } catch (e: Exception) {
            currentProvider = "Error GPS: ${e.localizedMessage}"
        }
        updateGpsStatusUi()
    }

    override fun onLocationChanged(location: Location) {
        if (prefs.simMode || simDriveJob?.isActive == true) return
        onNewPosition(
            lat = location.latitude,
            lon = location.longitude,
            speedMps = if (location.hasSpeed()) location.speed else 0f,
            bearing = if (location.hasBearing()) location.bearing else currentBearing,
            accuracy = location.accuracy,
            provider = location.provider ?: "GPS",
            isSimulated = false
        )
    }

    override fun onProviderEnabled(provider: String) {
        updateGpsStatusUi()
    }

    override fun onProviderDisabled(provider: String) {
        updateGpsStatusUi()
    }

    private fun onNewPosition(
        lat: Double,
        lon: Double,
        speedMps: Float,
        bearing: Float,
        accuracy: Float,
        provider: String,
        isSimulated: Boolean
    ) {
        val nextPoint = GeoPoint(lat, lon)

        // Accumulate trip odometer cleanly (ignore GPS jitter < 3m or wild teleports > 500m)
        lastTripLocation?.let { prev ->
            val seg = NavigationService.distanceMeters(
                prev.latitude, prev.longitude, nextPoint.latitude, nextPoint.longitude
            )
            if (seg in 3.0..500.0) {
                tripDistanceMeters += seg
            }
        }
        lastTripLocation = nextPoint

        currentPoint = nextPoint
        if (!isSimulated) hasRealGpsFix = true
        currentSpeedKmh = (speedMps * 3.6f).coerceAtLeast(0f)
        currentBearing = (bearing + 360f) % 360f
        currentAccuracyMeters = accuracy
        currentProvider = if (isSimulated) "Simulasi GPS" else provider.uppercase(Locale.US)

        carMarker?.position = currentPoint
        if (isFollowingGps) {
            centerMapOnCurrentPoint(animate = false)
        } else {
            carMarker?.rotation = -currentBearing
            binding.mapView.invalidate()
        }

        // Update telemetry overlays
        binding.tvSpeedValue.text = currentSpeedKmh.roundToInt().toString()
        val cardinal = NavigationService.cardinalIndonesian(currentBearing)
        binding.tvHeadingText.text = "Arah: $cardinal (${currentBearing.roundToInt()}°)"

        updateGpsStatusUi()

        val route = activeRoute
        if (route != null) {
            updateActiveNavigationProgress(route, isSimulated)
        } else {
            binding.tvEtaOverlay.text =
                String.format(Locale.US, "Trip: %.1f km", tripDistanceMeters / 1000.0)
        }

        if (currentTab == Tab.SETTINGS) {
            updateDiagnosticsText()
        }
    }

    private fun updateGpsStatusUi() {
        val green = ContextCompat.getColor(this, R.color.accent_green)
        val amber = ContextCompat.getColor(this, R.color.accent_amber)
        val cyan = ContextCompat.getColor(this, R.color.accent_cyan)
        val red = ContextCompat.getColor(this, R.color.accent_red)

        val (text, color) = when {
            prefs.simMode || simDriveJob?.isActive == true ->
                getString(R.string.gps_simulated) to cyan
            !hasLocationPermission() ->
                getString(R.string.gps_permission_needed) to red
            hasRealGpsFix ->
                "GPS Aktif (±${currentAccuracyMeters.roundToInt()}m)" to green
            else ->
                getString(R.string.gps_searching) to amber
        }

        binding.tvGpsStatus.text = text
        binding.gpsChipDot.setBackgroundColor(color)
        binding.gpsDot.setBackgroundColor(color)
    }

    // -------------------------------------------------------------------------
    // TURN-BY-TURN NAVIGATION & OSRM ROUTING
    // -------------------------------------------------------------------------
    private fun startNavigationTo(destLat: Double, destLon: Double, destName: String) {
        stopSimDrive()
        selectTab(Tab.DASHBOARD)
        binding.tvRouteCardTitle.text = "Menghitung Rute…"
        binding.tvRouteDestination.text = destName
        binding.tvRouteDetails.text = "Mengambil rute terbaik dari OpenStreetMap…"

        val startLat = currentPoint.latitude
        val startLon = currentPoint.longitude

        lifecycleScope.launch {
            val result = navService.calculateRoute(startLat, startLon, destLat, destLon, destName)
            result.onSuccess { route ->
                applyActiveRoute(route)
            }.onFailure { err ->
                binding.tvRouteCardTitle.text = "Gagal Menghitung Rute"
                binding.tvRouteDetails.text = err.localizedMessage
                    ?: "Periksa koneksi internet untuk menghitung rute."
                toast("Gagal menghitung rute: ${err.localizedMessage}")
            }
        }
    }

    private fun applyActiveRoute(route: NavRoute) {
        activeRoute = route
        currentStepIndex = 0

        // Remove previous route overlays
        routePolyline?.let { binding.mapView.overlays.remove(it) }
        destMarker?.let { binding.mapView.overlays.remove(it) }

        // Draw new glowing route polyline
        val line = Polyline(binding.mapView).apply {
            setPoints(route.polylinePoints)
            outlinePaint.color = ContextCompat.getColor(this@MainActivity, R.color.route_line)
            outlinePaint.strokeWidth = 14f
        }
        routePolyline = line

        // Draw destination pin
        val pin = Marker(binding.mapView).apply {
            position = route.destinationPoint
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            icon = ContextCompat.getDrawable(this@MainActivity, R.drawable.ic_destination_pin)
            title = route.destinationName
        }
        destMarker = pin

        // Keep car marker on top
        val carIdx = binding.mapView.overlays.indexOf(carMarker).coerceAtLeast(1)
        binding.mapView.overlays.add(carIdx, line)
        binding.mapView.overlays.add(carIdx + 1, pin)

        // Briefly frame the route if user isn't mid-drive, then follow GPS
        if (route.polylinePoints.size >= 2) {
            programmaticCameraMove = true
            val box = BoundingBox.fromGeoPoints(route.polylinePoints)
            binding.mapView.zoomToBoundingBox(box, true, 90)
            binding.mapView.postDelayed({
                isFollowingGps = true
                updateRecenterButtonTint()
                programmaticCameraMove = false
            }, 900L)
        }

        binding.gpsStatusChip.visibility = View.GONE
        binding.navBanner.visibility = View.VISIBLE
        binding.tvRouteCardTitle.text = "Navigasi Aktif"
        binding.tvRouteDestination.text = route.destinationName
        binding.btnSimDrive.text = "Simulasi Jalan"

        updateActiveNavigationProgress(route, isSimulated = false)

        val firstStep = route.steps.firstOrNull()
        val announce = "Memulai navigasi ke ${route.destinationName}. ${firstStep?.instruction ?: ""}"
        voiceManager.speak(announce, prefs.voiceGuidance, force = true)
    }

    private fun updateActiveNavigationProgress(route: NavRoute, isSimulated: Boolean) {
        if (route.steps.isEmpty()) return

        // Advance step when driver gets close (< 35m) to upcoming maneuver point
        while (currentStepIndex < route.steps.lastIndex) {
            val nextManeuver = route.steps[currentStepIndex + 1].maneuverPoint
            val distToNext = NavigationService.distanceMeters(
                currentPoint.latitude, currentPoint.longitude,
                nextManeuver.latitude, nextManeuver.longitude
            )
            if (distToNext < 35.0) {
                currentStepIndex++
                val step = route.steps[currentStepIndex]
                voiceManager.speak(step.instruction, prefs.voiceGuidance, force = true)
            } else {
                break
            }
        }

        // Check arrival (< 40m to destination)
        val distToDest = NavigationService.distanceMeters(
            currentPoint.latitude, currentPoint.longitude,
            route.destinationPoint.latitude, route.destinationPoint.longitude
        )
        if (distToDest < 40.0) {
            binding.ivNavManeuver.setImageResource(R.drawable.ic_arrive)
            binding.tvNavDistance.text = "Tiba"
            binding.tvNavInstruction.text = "Anda telah tiba di ${route.destinationName}"
            binding.tvEtaOverlay.text = "Tiba di tujuan"
            binding.tvRouteDetails.text = "Perjalanan selesai."
            voiceManager.speak("Anda telah tiba di tujuan", prefs.voiceGuidance)
            stopSimDrive()
            return
        }

        // Upcoming step info
        val nextStepIndex = (currentStepIndex + 1).coerceAtMost(route.steps.lastIndex)
        val displayStep = route.steps[nextStepIndex]
        val distToManeuver = NavigationService.distanceMeters(
            currentPoint.latitude, currentPoint.longitude,
            displayStep.maneuverPoint.latitude, displayStep.maneuverPoint.longitude
        )

        // Voice reminder at ~250m before turn
        if (distToManeuver in 180.0..280.0) {
            voiceManager.speak(
                "Dalam ${NavigationService.formatDistance(distToManeuver)}, ${displayStep.instruction}",
                prefs.voiceGuidance
            )
        }

        // Compute remaining route distance & duration from remaining steps
        var remDist = distToManeuver
        var remDur = 0.0
        for (i in nextStepIndex until route.steps.size) {
            remDist += route.steps[i].distanceMeters
            remDur += route.steps[i].durationSeconds
        }
        // Fallback if very close to final segment
        if (remDist < distToDest) remDist = distToDest
        if (remDur <= 0.0) remDur = (remDist / 11.0) // ~40 km/h estimate

        val iconRes = when (displayStep.direction) {
            ManeuverDirection.LEFT -> R.drawable.ic_turn_left
            ManeuverDirection.RIGHT -> R.drawable.ic_turn_right
            ManeuverDirection.UTURN -> R.drawable.ic_turn_uturn
            ManeuverDirection.ARRIVE -> R.drawable.ic_arrive
            ManeuverDirection.STRAIGHT -> R.drawable.ic_turn_straight
        }

        binding.ivNavManeuver.setImageResource(iconRes)
        binding.tvNavDistance.text = NavigationService.formatDistance(distToManeuver)
        binding.tvNavInstruction.text = displayStep.instruction

        val etaText = NavigationService.formatDurationAndEta(remDur)
        val distStr = NavigationService.formatDistance(remDist)
        binding.tvEtaOverlay.text = "$distStr • $etaText"
        binding.tvRouteDetails.text = "Sisa jarak $distStr • $etaText\nBerikutnya: ${displayStep.instruction}"

        // Off-route automatic rerouting (real GPS only, debounced every 15s)
        if (!isSimulated && !isRerouting) {
            val now = System.currentTimeMillis()
            if (now - lastRerouteTimestamp > 15_000L) {
                val offRouteDist = NavigationService.minDistanceToPolyline(
                    currentPoint, route.polylinePoints
                )
                if (offRouteDist > 75.0) {
                    lastRerouteTimestamp = now
                    isRerouting = true
                    voiceManager.speak("Menghitung ulang rute", prefs.voiceGuidance, force = true)
                    lifecycleScope.launch {
                        val reroute = navService.calculateRoute(
                            currentPoint.latitude, currentPoint.longitude,
                            route.destinationPoint.latitude, route.destinationPoint.longitude,
                            route.destinationName
                        )
                        isRerouting = false
                        reroute.onSuccess { newRoute -> applyActiveRoute(newRoute) }
                    }
                }
            }
        }
    }

    private fun stopNavigation() {
        stopSimDrive()
        activeRoute = null
        currentStepIndex = 0

        routePolyline?.let { binding.mapView.overlays.remove(it) }
        destMarker?.let { binding.mapView.overlays.remove(it) }
        routePolyline = null
        destMarker = null
        binding.mapView.invalidate()

        binding.navBanner.visibility = View.GONE
        binding.gpsStatusChip.visibility = View.VISIBLE
        binding.tvRouteCardTitle.text = "Info Perjalanan & GPS"
        binding.tvRouteDestination.text = "Belum ada rute aktif"
        binding.tvRouteDetails.text = "Tap cari tujuan atau tekan lama di peta untuk langsung navigasi."
        binding.btnSimDrive.text = "Simulasi Rute"
        binding.tvEtaOverlay.text =
            String.format(Locale.US, "Trip: %.1f km", tripDistanceMeters / 1000.0)
    }

    // -------------------------------------------------------------------------
    // DRIVING SIMULATOR (FOR INDOOR TABLET TESTING)
    // -------------------------------------------------------------------------
    private fun startOrToggleSimDrive() {
        if (simDriveJob?.isActive == true) {
            stopSimDrive()
            toast("Simulasi dihentikan")
            return
        }

        val route = activeRoute
        if (route == null) {
            // Start a quick demo route in Jakarta (Monas -> Bundaran HI) so user can test immediately
            prefs.simMode = true
            binding.switchSimMode.isChecked = true
            currentPoint = GeoPoint(-6.175392, 106.827153)
            toast("Membuat rute demo (Monas → Bundaran HI)…")
            lifecycleScope.launch {
                val res = navService.calculateRoute(
                    -6.175392, 106.827153,
                    -6.194957, 106.823042,
                    "Bundaran HI (Demo)"
                )
                res.onSuccess { demoRoute ->
                    applyActiveRoute(demoRoute)
                    runRouteSimulation(demoRoute)
                }.onFailure {
                    toast("Butuh koneksi internet untuk membuat rute demo")
                }
            }
            return
        }

        runRouteSimulation(route)
    }

    private fun runRouteSimulation(route: NavRoute) {
        stopSimDrive()
        if (route.polylinePoints.size < 2) return
        isFollowingGps = true
        updateRecenterButtonTint()
        binding.btnSimDrive.text = "Stop Simulasi"

        simDriveJob = lifecycleScope.launch {
            val pts = route.polylinePoints
            for (i in 0 until pts.size - 1) {
                if (!isActive) break
                val from = pts[i]
                val to = pts[i + 1]
                val bearing = NavigationService.bearingDegrees(
                    from.latitude, from.longitude, to.latitude, to.longitude
                )
                val segDist = NavigationService.distanceMeters(
                    from.latitude, from.longitude, to.latitude, to.longitude
                )
                val subSteps = (segDist / 18.0).roundToInt().coerceIn(1, 20)
                for (s in 0 until subSteps) {
                    if (!isActive) break
                    val frac = s.toDouble() / subSteps.toDouble()
                    val lat = from.latitude + (to.latitude - from.latitude) * frac
                    val lon = from.longitude + (to.longitude - from.longitude) * frac
                    onNewPosition(
                        lat = lat,
                        lon = lon,
                        speedMps = 13.8f, // ~50 km/h simulated cruise
                        bearing = bearing,
                        accuracy = 5f,
                        provider = "SIM",
                        isSimulated = true
                    )
                    delay(450L)
                }
            }
            // Arrive at destination
            val dest = route.destinationPoint
            onNewPosition(dest.latitude, dest.longitude, 0f, currentBearing, 5f, "SIM", true)
            binding.btnSimDrive.text = "Simulasi Jalan"
        }
    }

    private fun stopSimDrive() {
        simDriveJob?.cancel()
        simDriveJob = null
        binding.btnSimDrive.text = if (activeRoute != null) "Simulasi Jalan" else "Simulasi Rute"
        updateGpsStatusUi()
    }

    // -------------------------------------------------------------------------
    // RIGHT DASHBOARD COMPANION PANEL
    // -------------------------------------------------------------------------
    private fun setupDashboardCompanion() {
        binding.btnQuickSearchBar.setOnClickListener {
            selectTab(Tab.SEARCH)
            binding.etSearchQuery.requestFocus()
        }

        binding.btnQuickHome.setOnClickListener {
            val home = prefs.getHome()
            if (home != null) {
                startNavigationTo(home.lat, home.lon, home.label)
            } else {
                selectTab(Tab.SEARCH)
                toast("Simpan lokasi Rumah terlebih dahulu di halaman Navigasi")
            }
        }

        binding.btnQuickWork.setOnClickListener {
            val work = prefs.getWork()
            if (work != null) {
                startNavigationTo(work.lat, work.lon, work.label)
            } else {
                selectTab(Tab.SEARCH)
                toast("Simpan lokasi Kantor terlebih dahulu di halaman Navigasi")
            }
        }

        binding.btnPoiFuel.setOnClickListener { quickCategorySearch("SPBU Pertamina") }
        binding.btnPoiMosque.setOnClickListener { quickCategorySearch("Masjid") }
        binding.btnPoiFood.setOnClickListener { quickCategorySearch("Restoran") }

        binding.btnSimDrive.setOnClickListener { startOrToggleSimDrive() }
        binding.btnResetTrip.setOnClickListener {
            tripDistanceMeters = 0.0
            if (activeRoute == null) {
                binding.tvEtaOverlay.text = "Trip: 0.0 km"
            }
            toast("Trip meter di-reset")
        }

        quickAppAdapter = QuickAppAdapter { app -> launchApp(app) }
        binding.rvQuickApps.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.rvQuickApps.adapter = quickAppAdapter
    }

    // -------------------------------------------------------------------------
    // SEARCH & SAVED PLACES PANEL
    // -------------------------------------------------------------------------
    private fun setupSearchPanel() {
        searchAdapter = SearchResultAdapter { place ->
            startNavigationTo(place.lat, place.lon, place.name)
        }
        binding.rvSearchResults.layoutManager = LinearLayoutManager(this)
        binding.rvSearchResults.adapter = searchAdapter

        binding.btnExecuteSearch.setOnClickListener {
            val q = binding.etSearchQuery.text.toString().trim()
            if (q.isNotBlank()) performSearch(q)
        }

        binding.etSearchQuery.setOnEditorActionListener { _, actionId, event ->
            val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_SEARCH || enter) {
                val q = binding.etSearchQuery.text.toString().trim()
                if (q.isNotBlank()) performSearch(q)
                true
            } else {
                false
            }
        }

        binding.chipSpbu.setOnClickListener { performSearch("SPBU") }
        binding.chipMasjid.setOnClickListener { performSearch("Masjid") }
        binding.chipBengkel.setOnClickListener { performSearch("Bengkel Mobil") }
        binding.chipRestoran.setOnClickListener { performSearch("Restoran") }
        binding.chipHospital.setOnClickListener { performSearch("Rumah Sakit") }
        binding.chipParking.setOnClickListener { performSearch("Parkir") }

        binding.btnSaveHome.setOnClickListener {
            prefs.saveHome(SavedPlace("Rumah", currentPoint.latitude, currentPoint.longitude))
            toast("Lokasi saat ini disimpan sebagai Rumah")
        }
        binding.btnSaveWork.setOnClickListener {
            prefs.saveWork(SavedPlace("Kantor", currentPoint.latitude, currentPoint.longitude))
            toast("Lokasi saat ini disimpan sebagai Kantor")
        }
    }

    private fun quickCategorySearch(query: String) {
        selectTab(Tab.SEARCH)
        binding.etSearchQuery.setText(query)
        performSearch(query)
    }

    private fun performSearch(query: String) {
        hideKeyboard()
        binding.pbSearch.visibility = View.VISIBLE
        binding.tvSearchStatus.text = "Mencari \"$query\" di OpenStreetMap…"
        searchAdapter.submitList(emptyList())

        lifecycleScope.launch {
            val res = navService.searchPlaces(
                query = query,
                nearLat = currentPoint.latitude,
                nearLon = currentPoint.longitude
            )
            binding.pbSearch.visibility = View.GONE
            res.onSuccess { places ->
                if (places.isEmpty()) {
                    binding.tvSearchStatus.text = "Tidak ditemukan hasil untuk \"$query\". Coba kata kunci lain."
                } else {
                    binding.tvSearchStatus.text = "Ditemukan ${places.size} lokasi — tap untuk langsung navigasi:"
                    searchAdapter.submitList(places)
                }
            }.onFailure { err ->
                binding.tvSearchStatus.text = "Gagal mencari: ${err.localizedMessage ?: "Periksa koneksi internet"}"
            }
        }
    }

    // -------------------------------------------------------------------------
    // APP DRAWER (CAR LAUNCHER)
    // -------------------------------------------------------------------------
    private fun setupAppDrawer() {
        appDrawerAdapter = AppDrawerAdapter(
            onLaunch = { app -> launchApp(app) },
            onLongPress = { app ->
                val pinned = prefs.togglePinnedPackage(app.packageName)
                refreshQuickApps()
                toast(
                    if (pinned) "${app.label} disematkan ke Dashboard"
                    else "${app.label} dihapus dari Dashboard"
                )
            }
        )
        binding.rvApps.layoutManager = GridLayoutManager(this, 5)
        binding.rvApps.adapter = appDrawerAdapter

        binding.btnOpenSystemSettings.setOnClickListener { openAndroidSettings() }
    }

    private fun loadInstalledAppsAsync() {
        lifecycleScope.launch(Dispatchers.IO) {
            val pm = packageManager
            val intent = Intent(Intent.ACTION_MAIN, null).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val resolved = pm.queryIntentActivities(intent, 0)
            val entries = resolved
                .filter { it.activityInfo.packageName != packageName }
                .map { info ->
                    AppEntry(
                        label = info.loadLabel(pm).toString(),
                        packageName = info.activityInfo.packageName,
                        icon = info.loadIcon(pm)
                    )
                }
                .distinctBy { it.packageName }
                .sortedBy { it.label.lowercase(Locale.getDefault()) }

            withContext(Dispatchers.Main) {
                allInstalledApps = entries
                appDrawerAdapter.submitList(entries)
                refreshQuickApps()
            }
        }
    }

    private fun refreshQuickApps() {
        val pinnedPkgs = prefs.getPinnedPackages()
        val pinned = pinnedPkgs.mapNotNull { pkg ->
            allInstalledApps.firstOrNull { it.packageName == pkg }
        }
        val finalQuickList = if (pinned.isNotEmpty()) {
            pinned
        } else {
            // Auto-pick popular media/nav/browser/settings apps for a helpful default dashboard dock
            val preferredKeywords = listOf("spotify", "music", "youtube", "chrome", "browser", "radio", "settings")
            val autoPicked = allInstalledApps.filter { app ->
                val lower = (app.packageName + " " + app.label).lowercase(Locale.US)
                preferredKeywords.any { lower.contains(it) }
            }.take(4)
            if (autoPicked.isNotEmpty()) autoPicked else allInstalledApps.take(4)
        }
        quickAppAdapter.submitList(finalQuickList)
    }

    private fun launchApp(app: AppEntry) {
        val launchIntent = packageManager.getLaunchIntentForPackage(app.packageName)
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(launchIntent)
        } else {
            toast("Tidak dapat membuka ${app.label}")
        }
    }

    // -------------------------------------------------------------------------
    // SETTINGS & HOME LAUNCHER CONFIGURATION
    // -------------------------------------------------------------------------
    private fun setupSettingsPanel() {
        binding.switchNightMap.isChecked = prefs.nightMap
        binding.switchHeadingUp.isChecked = prefs.headingUp
        binding.switchVoiceGuidance.isChecked = prefs.voiceGuidance
        binding.switchKeepScreenOn.isChecked = prefs.keepScreenOn
        binding.switchSimMode.isChecked = prefs.simMode

        binding.switchNightMap.setOnCheckedChangeListener { _, isChecked ->
            prefs.nightMap = isChecked
            applyMapTheme(isChecked)
        }
        binding.switchHeadingUp.setOnCheckedChangeListener { _, isChecked ->
            prefs.headingUp = isChecked
            if (!isChecked) binding.mapView.mapOrientation = 0f
            updateHeadingButtonTint()
        }
        binding.switchVoiceGuidance.setOnCheckedChangeListener { _, isChecked ->
            prefs.voiceGuidance = isChecked
            if (isChecked) {
                voiceManager.speak("Panduan suara navigasi aktif", true, force = true)
            }
        }
        binding.switchKeepScreenOn.setOnCheckedChangeListener { _, isChecked ->
            prefs.keepScreenOn = isChecked
            applyKeepScreenOn(isChecked)
        }
        binding.switchSimMode.setOnCheckedChangeListener { _, isChecked ->
            prefs.simMode = isChecked
            if (!isChecked) {
                stopSimDrive()
                startLocationUpdates()
            }
            updateGpsStatusUi()
            updateDiagnosticsText()
        }

        binding.btnSetDefaultHome.setOnClickListener { openHomeLauncherSettings() }
        binding.btnOpenAndroidSettings2.setOnClickListener { openAndroidSettings() }
        binding.btnClearMapCache.setOnClickListener {
            clearOsmCache()
            updateDiagnosticsText()
            toast("Cache tile peta dibersihkan")
        }
    }

    private fun openHomeLauncherSettings() {
        try {
            startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
        } catch (_: Exception) {
            try {
                // Fallback for older EMUI / Huawei builds
                startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
            } catch (_: Exception) {
                openAndroidSettings()
            }
        }
    }

    private fun openAndroidSettings() {
        try {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        } catch (_: Exception) {
            toast("Tidak dapat membuka pengaturan sistem")
        }
    }

    private fun isDefaultHomeLauncher(): Boolean {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val res = packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        return res?.activityInfo?.packageName == packageName
    }

    private fun updateHomeLauncherStatusText() {
        binding.tvLauncherStatus.text = if (isDefaultHomeLauncher()) {
            "Status: AKTIF — DADI DASHBOARD sudah menjadi Home Launcher utama tablet ini."
        } else {
            "Status: Belum default. Tap tombol di bawah lalu pilih DADI DASHBOARD sebagai aplikasi Beranda (Home) agar otomatis tampil saat tablet menyala."
        }
    }

    private fun updateDiagnosticsText() {
        val cacheDir = Configuration.getInstance().osmdroidTileCache
        val cacheBytes = calculateDirSize(cacheDir)
        val cacheMb = cacheBytes / (1024.0 * 1024.0)
        binding.tvGpsDiagnostics.text = String.format(
            Locale.US,
            "Provider  : %s\n" +
                "Koordinat : %.6f, %.6f\n" +
                "Akurasi   : ±%.1f m\n" +
                "Kecepatan : %.1f km/h\n" +
                "Heading   : %.0f° (%s)\n" +
                "Cache OSM : %.1f MB (tersimpan lokal)",
            currentProvider,
            currentPoint.latitude,
            currentPoint.longitude,
            currentAccuracyMeters,
            currentSpeedKmh,
            currentBearing,
            NavigationService.cardinalIndonesian(currentBearing),
            cacheMb
        )
    }

    private fun calculateDirSize(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0L
        var total = 0L
        dir.walkTopDown().forEach { f ->
            if (f.isFile) total += f.length()
        }
        return total
    }

    private fun clearOsmCache() {
        val cacheDir = Configuration.getInstance().osmdroidTileCache
        if (cacheDir != null && cacheDir.exists()) {
            cacheDir.deleteRecursively()
            cacheDir.mkdirs()
        }
        binding.mapView.tileProvider.clearTileCache()
        binding.mapView.invalidate()
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        currentFocus?.let { imm?.hideSoftInputFromWindow(it.windowToken, 0) }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}
