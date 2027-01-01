package com.zeajeison.raidspogo.ui.raids

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.OkHttpClient
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.module.http.HttpRequestUtil
import java.io.File
import java.util.Locale

private const val OSM_RASTER_STYLE = """
{
  "version": 8,
  "name": "Raids PoGo OpenStreetMap",
  "sources": {
    "openstreetmap": {
      "type": "raster",
      "tiles": ["https://tile.openstreetmap.org/{z}/{x}/{y}.png"],
      "tileSize": 256,
      "attribution": "© OpenStreetMap contributors"
    }
  },
  "layers": [
    {
      "id": "openstreetmap",
      "type": "raster",
      "source": "openstreetmap",
      "minzoom": 0,
      "maxzoom": 19
    }
  ]
}
"""

@Composable
fun RaidLocationPickerDialog(
    initialLatitude: Double?,
    initialLongitude: Double?,
    onDismiss: () -> Unit,
    onConfirm: (Double, Double, String, String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var coordinateText by remember {
        mutableStateOf(
            if (initialLatitude != null && initialLongitude != null) {
                String.format(Locale.US, "%.6f,%.6f", initialLatitude, initialLongitude)
            } else {
                ""
            }
        )
    }
    var selectedLatitude by remember { mutableStateOf(initialLatitude) }
    var selectedLongitude by remember { mutableStateOf(initialLongitude) }
    var confirmBusy by remember { mutableStateOf(false) }
    var mapReady by remember { mutableStateOf(false) }
    var mapView by remember { mutableStateOf<MapView?>(null) }
    var mapLibreMap by remember { mutableStateOf<MapLibreMap?>(null) }
    var pendingMapTarget by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var locating by remember { mutableStateOf(false) }

    fun updatePoint(latitude: Double, longitude: Double, moveMap: Boolean) {
        if (!latitude.isFinite() || !longitude.isFinite() ||
            latitude !in -90.0..90.0 || longitude !in -180.0..180.0
        ) {
            errorText = "Las coordenadas están fuera del rango válido."
            return
        }

        selectedLatitude = latitude
        selectedLongitude = longitude
        coordinateText = String.format(Locale.US, "%.6f,%.6f", latitude, longitude)
        errorText = null

        if (moveMap) {
            val map = mapLibreMap
            if (mapReady && map != null) {
                map.animateCamera(
                    CameraUpdateFactory.newLatLngZoom(LatLng(latitude, longitude), 15.0)
                )
            } else {
                pendingMapTarget = latitude to longitude
            }
        }
    }

    fun centerOnCurrentLocation() {
        val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER
        ).filter { provider ->
            runCatching { locationManager.isProviderEnabled(provider) }.getOrDefault(false)
        }
        if (providers.isEmpty()) {
            locating = false
            errorText = "Activa la ubicación del teléfono e inténtalo de nuevo."
            return
        }

        val lastKnown = providers.mapNotNull { provider ->
            runCatching { locationManager.getLastKnownLocation(provider) }.getOrNull()
        }.maxByOrNull { it.time }

        if (lastKnown != null) {
            locating = false
            updatePoint(lastKnown.latitude, lastKnown.longitude, true)
            return
        }

        val listener = LocationListener { location ->
            locating = false
            updatePoint(location.latitude, location.longitude, true)
        }
        try {
            providers.forEach { provider ->
                locationManager.requestSingleUpdate(provider, listener, Looper.getMainLooper())
            }
        } catch (_: SecurityException) {
            locating = false
            errorText = "No se concedió permiso para acceder a la ubicación."
        } catch (error: Exception) {
            locating = false
            errorText = "No fue posible obtener la ubicación: ${error.localizedMessage.orEmpty()}"
        }
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val granted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            permissions[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            locating = true
            errorText = null
            centerOnCurrentLocation()
        } else {
            locating = false
            errorText = "Concede permiso de ubicación para centrar el mapa."
        }
    }

    fun parseCoordinates(value: String): Pair<Double, Double>? {
        val parts = value.trim().replace(";", ",").split(",")
        if (parts.size != 2) return null
        val latitude = parts[0].trim().toDoubleOrNull() ?: return null
        val longitude = parts[1].trim().toDoubleOrNull() ?: return null
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
        return latitude to longitude
    }

    DisposableEffect(mapView, lifecycleOwner) {
        val view = mapView
        if (view == null) {
            onDispose { }
        } else {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_START -> view.onStart()
                    Lifecycle.Event.ON_RESUME -> view.onResume()
                    Lifecycle.Event.ON_PAUSE -> view.onPause()
                    Lifecycle.Event.ON_STOP -> view.onStop()
                    else -> Unit
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                runCatching { view.onPause() }
                runCatching { view.onStop() }
                runCatching { view.onDestroy() }
            }
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            color = Color(0xFF17233F)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Text(
                    "📍 Ubicación de la incursión",
                    color = Color.White,
                    style = MaterialTheme.typography.titleLarge
                )
                Text(
                    "Desplaza el mapa para centrar el marcador en el lugar de la incursión, o pega las coordenadas.",
                    color = Color(0xFFADB8CA),
                    style = MaterialTheme.typography.bodySmall
                )
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    OutlinedTextField(
                        value = coordinateText,
                        onValueChange = {
                            coordinateText = it
                            val point = parseCoordinates(it)
                            if (point != null) {
                                updatePoint(point.first, point.second, true)
                            } else {
                                selectedLatitude = null
                                selectedLongitude = null
                                errorText = null
                            }
                        },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text("Latitud, longitud") },
                        placeholder = { Text("4.711000,-74.072100") }
                    )
                    OutlinedButton(
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val pasted = clipboard.primaryClip
                                ?.getItemAt(0)
                                ?.coerceToText(context)
                                ?.toString()
                                .orEmpty()

                            if (pasted.isBlank()) {
                                errorText = "El portapapeles no contiene coordenadas."
                            } else {
                                coordinateText = pasted.trim()
                                val point = parseCoordinates(pasted)
                                if (point == null) {
                                    selectedLatitude = null
                                    selectedLongitude = null
                                    errorText = "Formato inválido. Usa latitud,longitud."
                                } else {
                                    updatePoint(point.first, point.second, true)
                                }
                            }
                        }
                    ) {
                        Text("Pegar")
                    }
                }

                OutlinedButton(
                    onClick = {
                        val fineGranted = ContextCompat.checkSelfPermission(
                            context, Manifest.permission.ACCESS_FINE_LOCATION
                        ) == PackageManager.PERMISSION_GRANTED
                        val coarseGranted = ContextCompat.checkSelfPermission(
                            context, Manifest.permission.ACCESS_COARSE_LOCATION
                        ) == PackageManager.PERMISSION_GRANTED
                        if (fineGranted || coarseGranted) {
                            locating = true
                            errorText = null
                            centerOnCurrentLocation()
                        } else {
                            locationPermissionLauncher.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION
                                )
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !locating
                ) {
                    if (locating) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text("  Buscando ubicación…")
                    } else {
                        Text("◎ Mi ubicación")
                    }
                }

                AndroidView(
                    modifier = Modifier.fillMaxWidth().height(300.dp),
                    factory = { viewContext ->
                        MapLibre.getInstance(viewContext.applicationContext)
                        HttpRequestUtil.setOkHttpClient(
                            createMapHttpClient(viewContext) { message ->
                                errorText = message
                            }
                        )

                        val nativeMapView = MapView(viewContext).apply {
                            onCreate(null)
                            addOnDidFailLoadingMapListener { message ->
                                Handler(Looper.getMainLooper()).post {
                                    mapReady = false
                                    errorText = "No se pudo cargar el mapa: $message"
                                }
                            }
                            getMapAsync { map ->
                                mapLibreMap = map
                                map.uiSettings.isLogoEnabled = false
                                map.uiSettings.isAttributionEnabled = false
                                map.setStyle(Style.Builder().fromJson(OSM_RASTER_STYLE)) {
                                    mapReady = true
                                    errorText = null

                                    val pendingTarget = pendingMapTarget
                                    val startLatitude = pendingTarget?.first
                                        ?: initialLatitude?.takeIf { it.isFinite() }
                                        ?: 4.7110
                                    val startLongitude = pendingTarget?.second
                                        ?: initialLongitude?.takeIf { it.isFinite() }
                                        ?: -74.0721
                                    val startZoom = if (
                                        pendingTarget != null ||
                                        (initialLatitude != null && initialLongitude != null)
                                    ) 15.0 else 5.5
                                    pendingMapTarget = null

                                    map.cameraPosition = CameraPosition.Builder()
                                        .target(LatLng(startLatitude, startLongitude))
                                        .zoom(startZoom)
                                        .build()

                                    var cameraMovedByUser = false
                                    map.addOnCameraMoveStartedListener { reason ->
                                        cameraMovedByUser =
                                            reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE
                                    }
                                    map.addOnCameraIdleListener {
                                        if (cameraMovedByUser) {
                                            map.cameraPosition.target?.let { center ->
                                                updatePoint(center.latitude, center.longitude, false)
                                            }
                                        }
                                        cameraMovedByUser = false
                                    }
                                }
                            }
                        }
                        mapView = nativeMapView

                        FrameLayout(viewContext).apply {
                            addView(
                                nativeMapView,
                                FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                            )
                            addView(
                                TextView(viewContext).apply {
                                    text = "📍"
                                    textSize = 29f
                                    gravity = Gravity.CENTER
                                    elevation = 12f
                                    isClickable = false
                                    isFocusable = false
                                },
                                FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                    Gravity.CENTER
                                )
                            )
                        }
                    },
                    update = { }
                )

                Text(
                    "© OpenStreetMap contributors",
                    color = Color(0xFFADB8CA),
                    style = MaterialTheme.typography.labelSmall
                )

                if (errorText != null) {
                    Text(errorText.orEmpty(), color = Color(0xFFFFA36B))
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Cancelar")
                    }
                    Button(
                        onClick = {
                            val latitude = selectedLatitude
                            val longitude = selectedLongitude
                            if (latitude == null || longitude == null) {
                                errorText = "Selecciona un punto en el mapa o pega las coordenadas."
                                return@Button
                            }

                            confirmBusy = true
                            errorText = null
                            scope.launch {
                                val address = withContext(Dispatchers.IO) {
                                    runCatching {
                                        @Suppress("DEPRECATION")
                                        Geocoder(context, Locale.getDefault())
                                            .getFromLocation(latitude, longitude, 1)
                                            ?.firstOrNull()
                                    }.getOrNull()
                                }
                                val city = address?.let(::cityName).orEmpty()
                                val country = address?.countryName.orEmpty()
                                confirmBusy = false
                                onConfirm(latitude, longitude, city, country)
                            }
                        },
                        modifier = Modifier.weight(1f),
                        enabled = !confirmBusy
                    ) {
                        if (confirmBusy) CircularProgressIndicator()
                        else Text("Usar ubicación")
                    }
                }
            }
        }
    }
}

private fun createMapHttpClient(
    context: Context,
    onHttpError: (String) -> Unit
): OkHttpClient {
    val mainHandler = Handler(Looper.getMainLooper())
    val cache = Cache(
        File(context.cacheDir, "raids-pogo-map-http-cache"),
        32L * 1024L * 1024L
    )

    return OkHttpClient.Builder()
        .cache(cache)
        .addInterceptor { chain ->
            val request = chain.request()
                .newBuilder()
                .header("User-Agent", "RaidsPoGo/1.0.2 (Android)")
                .build()
            val response = chain.proceed(request)

            if (response.code == 429) {
                mainHandler.post {
                    onHttpError(
                        "OpenStreetMap limitó temporalmente las solicitudes (HTTP 429). Espera un momento y vuelve a mover el mapa."
                    )
                }
            } else if (!response.isSuccessful) {
                mainHandler.post {
                    onHttpError("El proveedor del mapa respondió HTTP ${response.code}.")
                }
            }

            response
        }
        .build()
}

private fun cityName(address: Address): String =
    address.locality
        ?: address.subLocality
        ?: address.subAdminArea
        ?: address.adminArea
        ?: ""
