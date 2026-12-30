package com.zeajeison.raidspogo.ui.raids

import android.content.ClipboardManager
import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.window.Dialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
fun RaidLocationPickerDialog(
    initialLatitude: Double?,
    initialLongitude: Double?,
    onDismiss: () -> Unit,
    onConfirm: (Double, Double, String, String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var coordinateText by remember {
        mutableStateOf(
            if (initialLatitude != null && initialLongitude != null)
                String.format(Locale.US, "%.6f,%.6f", initialLatitude, initialLongitude)
            else ""
        )
    }
    var searchText by remember { mutableStateOf("") }
    var selectedLatitude by remember { mutableStateOf(initialLatitude) }
    var selectedLongitude by remember { mutableStateOf(initialLongitude) }
    var searchBusy by remember { mutableStateOf(false) }
    var confirmBusy by remember { mutableStateOf(false) }
    var mapReady by remember { mutableStateOf(false) }
    var mapWebView by remember { mutableStateOf<WebView?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }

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
        if (moveMap && mapReady) {
            mapWebView?.evaluateJavascript("window.setRaidPoint($latitude,$longitude,15);", null)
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

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            color = androidx.compose.ui.graphics.Color(0xFF17233F)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Text(
                    "📍 Ubicación de la incursión",
                    color = androidx.compose.ui.graphics.Color.White,
                    style = MaterialTheme.typography.titleLarge
                )
                Text(
                    "Busca una ciudad o dirección, mueve el mapa o pega las coordenadas GPS.",
                    color = androidx.compose.ui.graphics.Color(0xFFADB8CA),
                    style = MaterialTheme.typography.bodySmall
                )
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    OutlinedTextField(
                        value = searchText,
                        onValueChange = { searchText = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text("Buscar lugar") }
                    )
                    Button(
                        onClick = {
                            if (searchText.isBlank()) return@Button
                            searchBusy = true
                            errorText = null
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    runCatching {
                                        @Suppress("DEPRECATION")
                                        Geocoder(context, Locale.getDefault())
                                            .getFromLocationName(searchText.trim(), 1)
                                            ?.firstOrNull()
                                    }.getOrNull()
                                }
                                searchBusy = false
                                if (result != null) {
                                    updatePoint(result.latitude, result.longitude, true)
                                } else {
                                    errorText = "No se encontró ese lugar. Prueba con otro nombre."
                                }
                            }
                        },
                        enabled = !searchBusy && searchText.isNotBlank()
                    ) {
                        if (searchBusy) CircularProgressIndicator()
                        else Text("Buscar")
                    }
                }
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
                        placeholder = { Text("40.755200,-73.983000") }
                    )
                    OutlinedButton(
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val pasted = clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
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
                    ) { Text("Pegar") }
                }
                AndroidView(
                    modifier = Modifier.fillMaxWidth().height(300.dp),
                    factory = { viewContext ->
                        WebView(viewContext).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.cacheMode = android.webkit.WebSettings.LOAD_DEFAULT
                            settings.userAgentString = "${settings.userAgentString} RaidsPoGo/1.0.3"
                            webChromeClient = object : WebChromeClient() {
                                override fun onConsoleMessage(message: android.webkit.ConsoleMessage): Boolean {
                                    if (message.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.ERROR) {
                                        Handler(Looper.getMainLooper()).post {
                                            errorText = "Error del mapa: ${message.message()}"
                                        }
                                    }
                                    return true
                                }
                            }
                            webViewClient = WebViewClient()
                            addJavascriptInterface(object {
                                @JavascriptInterface
                                fun onMapPoint(latitude: Double, longitude: Double) {
                                    Handler(Looper.getMainLooper()).post {
                                        updatePoint(latitude, longitude, false)
                                    }
                                }

                                @JavascriptInterface
                                fun onMapReady() {
                                    Handler(Looper.getMainLooper()).post {
                                        mapReady = true
                                        errorText = null
                                    }
                                }

                                @JavascriptInterface
                                fun onMapError(message: String) {
                                    Handler(Looper.getMainLooper()).post {
                                        mapReady = false
                                        errorText = "No se pudo cargar el mapa: $message. Comprueba tu conexión e inténtalo de nuevo."
                                    }
                                }
                            }, "RaidMapBridge")
                            val initialLat = initialLatitude?.takeIf { it.isFinite() } ?: 20.0
                            val initialLon = initialLongitude?.takeIf { it.isFinite() } ?: 0.0
                            val initialZoom = if (initialLatitude != null && initialLongitude != null) 14 else 2
                            loadDataWithBaseURL(
                                "https://raidspogo-map.local/",
                                mapHtml(initialLat, initialLon, initialZoom),
                                "text/html",
                                "UTF-8",
                                null
                            )
                        }
                    },
                    update = { mapWebView = it }
                )
                Text(
                    "© OpenStreetMap contributors",
                    color = androidx.compose.ui.graphics.Color(0xFFADB8CA),
                    style = MaterialTheme.typography.labelSmall
                )
                if (errorText != null) {
                    Text(errorText.orEmpty(), color = androidx.compose.ui.graphics.Color(0xFFFFA36B))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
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
                                if (city.isBlank() || country.isBlank()) {
                                    errorText = "No fue posible identificar la ciudad y el país de ese punto. Selecciona otro lugar o busca por nombre."
                                } else {
                                    onConfirm(latitude, longitude, city, country)
                                }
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

private fun cityName(address: Address): String =
    address.locality
        ?: address.subLocality
        ?: address.subAdminArea
        ?: address.adminArea
        ?: ""

private fun mapHtml(latitude: Double, longitude: Double, zoom: Int): String = """
<!doctype html>
<html>
<head>
<meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1">
<style>
html,body,#map{height:100%;width:100%;margin:0;padding:0;background:#dce6ef}
.leaflet-control-attribution{font-size:10px}
#map-error{display:none;position:absolute;z-index:1000;left:12px;right:12px;top:12px;padding:10px;border-radius:8px;background:#17233f;color:#fff;font:14px sans-serif}
</style>
<link id="leaflet-css" rel="stylesheet" href="https://cdn.jsdelivr.net/npm/leaflet@1.9.4/dist/leaflet.css"
 onerror="this.onerror=null;this.href='https://unpkg.com/leaflet@1.9.4/dist/leaflet.css';">
</head>
<body>
<div id="map"></div>
<div id="map-error"></div>
<script>
(function(){
 const errorBox=document.getElementById('map-error');
 function showError(message){
   errorBox.textContent=message;
   errorBox.style.display='block';
   try{RaidMapBridge.onMapError(message);}catch(e){}
 }
 function startMap(){
   try{
     if(!window.L){showError('No se pudo iniciar la biblioteca cartográfica.');return;}
     const map=L.map('map').setView([$latitude,$longitude],$zoom);
     const tiles=L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png',{
       maxZoom:19,
       attribution:'&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors'
     }).addTo(map);
     tiles.on('tileerror',function(){
       showError('No se pudieron descargar las imágenes de OpenStreetMap.');
     });
     tiles.on('tileload',function(){
       errorBox.style.display='none';
     });
     let marker=null;
     window.setRaidPoint=function(lat,lon,zoom){
       if(marker){marker.setLatLng([lat,lon]);}
       else{
         marker=L.marker([lat,lon],{draggable:true}).addTo(map);
         marker.on('dragend',function(e){
           const p=e.target.getLatLng();
           RaidMapBridge.onMapPoint(p.lat,p.lng);
         });
       }
       map.setView([lat,lon],zoom||map.getZoom());
     };
     if($zoom > 2){window.setRaidPoint($latitude,$longitude,$zoom);}
     map.on('click',function(e){
       window.setRaidPoint(e.latlng.lat,e.latlng.lng,map.getZoom());
       RaidMapBridge.onMapPoint(e.latlng.lat,e.latlng.lng);
     });
     setTimeout(function(){map.invalidateSize();},250);
     RaidMapBridge.onMapReady();
   }catch(e){showError(e.message||'Error desconocido al iniciar el mapa.');}
 }
 function loadLeaflet(primary, fallback){
   const script=document.createElement('script');
   script.src=primary;
   script.onload=startMap;
   script.onerror=function(){
     if(fallback){
       const backup=document.createElement('script');
       backup.src=fallback;
       backup.onload=startMap;
       backup.onerror=function(){showError('No se pudo descargar Leaflet desde los servidores disponibles.');};
       document.head.appendChild(backup);
     }else{
       showError('No se pudo descargar Leaflet desde los servidores disponibles.');
     }
   };
   document.head.appendChild(script);
 }
 loadLeaflet(
   'https://cdn.jsdelivr.net/npm/leaflet@1.9.4/dist/leaflet.js',
   'https://unpkg.com/leaflet@1.9.4/dist/leaflet.js'
 );
})();
</script>
</body>
</html>
""".trimIndent()
