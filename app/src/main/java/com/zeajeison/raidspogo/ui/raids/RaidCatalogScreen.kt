package com.zeajeison.raidspogo.ui.raids

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.ui.window.Dialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.TextButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.zeajeison.raidspogo.data.profile.TrainerCustomizationRepository
import com.zeajeison.raidspogo.data.raids.RaidBoss
import com.zeajeison.raidspogo.R
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

private val RaidBlue = Color(0xFF477DDB)
private val RaidSurface = Color(0xFF1B2230)
private val RaidMuted = Color(0xFFADB8CA)
private val RaidGreen = Color(0xFF77D6A3)

@Composable
fun RaidCatalogScreen(
    catalogViewModel: RaidCatalogViewModel = viewModel(),
    queueViewModel: QueueViewModel = viewModel(),
    initialBossId: String? = null
) {
    val state by catalogViewModel.uiState.collectAsState()
    val queueState by queueViewModel.uiState.collectAsState()
    val listState = rememberLazyListState()
    val context = LocalContext.current
    val customizationRepository = remember { TrainerCustomizationRepository() }
    val scope = rememberCoroutineScope()
    var customImages by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var fontScale by remember { mutableStateOf(1f) }

    DisposableEffect(customizationRepository) {
        val listeners = customizationRepository.listen(
            onFontScaleChanged = { fontScale = it },
            onImagesChanged = { customImages = it }
        )
        onDispose { listeners.forEach { it.remove() } }
    }

    fun updateFontScale(value: Float) {
        val adjusted = (value.coerceIn(0.8f, 1.3f) * 20f).roundToInt() / 20f
        fontScale = adjusted
        scope.launch { runCatching { customizationRepository.saveFontScale(adjusted) } }
    }

    LaunchedEffect(initialBossId, state.visibleBosses) {
        if (initialBossId != null) {
            val index = state.visibleBosses.indexOfFirst { it.id == initialBossId }
            if (index >= 0) listState.animateScrollToItem(index)
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    "Jefes de incursión",
                    color = Color.White,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "Catálogo dinámico de Pokémon GO",
                    color = RaidMuted,
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    "Datos de rotación, tipos y estadísticas: Pokebattler.com",
                    color = RaidMuted,
                    style = MaterialTheme.typography.labelSmall
                )
            }
            OutlinedButton(
                onClick = { catalogViewModel.refreshCatalog(force = true) },
                enabled = !state.isRefreshing
            ) {
                if (state.isRefreshing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(17.dp),
                        strokeWidth = 2.dp,
                        color = RaidBlue
                    )
                } else {
                    Text("Actualizar")
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End
        ) {
            Text("Tamaño de letra", color = RaidMuted, style = MaterialTheme.typography.labelMedium)
            TextButton(onClick = { updateFontScale(fontScale - 0.05f) }, enabled = fontScale > 0.8f) {
                Text("A−")
            }
            Text(
                "${(fontScale * 100).roundToInt()}%",
                color = Color.White,
                style = MaterialTheme.typography.labelMedium
            )
            TextButton(onClick = { updateFontScale(fontScale + 0.05f) }, enabled = fontScale < 1.3f) {
                Text("A+")
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            state.categories.forEach { category ->
                FilterChip(
                    selected = state.selectedCategory == category,
                    onClick = { catalogViewModel.selectCategory(category) },
                    label = { Text(categoryLabel(category)) }
                )
            }
        }

        if (state.isOfflineData) {
            Text(
                "Mostrando la última copia guardada. La actualización en línea no está disponible.",
                color = RaidMuted,
                style = MaterialTheme.typography.bodySmall
            )
        }

        queueState.errorMessage?.let {
            Card(colors = CardDefaults.cardColors(containerColor = RaidSurface), shape = RoundedCornerShape(12.dp)) {
                Text(it, modifier = Modifier.padding(12.dp), color = Color(0xFFFFA0A0), style = MaterialTheme.typography.bodySmall)
            }
        }
        queueState.infoMessage?.let {
            Card(colors = CardDefaults.cardColors(containerColor = RaidSurface), shape = RoundedCornerShape(12.dp)) {
                Text(it, modifier = Modifier.padding(12.dp), color = RaidGreen, style = MaterialTheme.typography.bodySmall)
            }
        }

        state.errorMessage?.let {
            Card(
                colors = CardDefaults.cardColors(containerColor = RaidSurface),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    it,
                    modifier = Modifier.padding(12.dp),
                    color = RaidMuted,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        when {
            state.isLoading -> {
                Column(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator(color = RaidBlue)
                    Text("Descargando jefes actuales…", color = RaidMuted)
                }
            }
            state.visibleBosses.isEmpty() -> {
                Column(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text("No hay jefes en esta categoría.", color = RaidMuted)
                }
            }
            else -> {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(state.visibleBosses, key = { it.id }) { boss ->
                        RaidBossCard(
                            boss = boss,
                            queueViewModel = queueViewModel,
                            queueState = queueState,
                            fontScale = fontScale,
                            customImageBase64 = customImages[boss.id],
                            onImageSelected = { uri ->
                                scope.launch {
                                    runCatching {
                                        val bytes = withContext(Dispatchers.IO) {
                                            customizationRepository.compressImage(context, uri)
                                        }
                                        customizationRepository.savePokemonImage(boss.id, bytes)
                                    }
                                }
                            },
                            onRestoreImage = {
                                scope.launch {
                                    runCatching { customizationRepository.removePokemonImage(boss.id) }
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RaidBossCard(
    boss: RaidBoss,
    queueViewModel: QueueViewModel,
    queueState: QueueUiState,
    fontScale: Float,
    customImageBase64: String?,
    onImageSelected: (Uri) -> Unit,
    onRestoreImage: () -> Unit
) {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) onImageSelected(uri)
    }
    val originalBitmap = remember(boss.id, boss.name, boss.isShadow, boss.isSuperMega) {
        loadPokemonImage(context, boss)
    }
    val customBitmap = remember(customImageBase64) {
        customImageBase64?.let {
            runCatching {
                val bytes = Base64.decode(it, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }.getOrNull()
        }
    }
    val pokemonBitmap = customBitmap ?: originalBitmap
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = RaidSurface),
        shape = RoundedCornerShape(15.dp)
    ) {
        Column(
            modifier = Modifier.padding(15.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    pokemonNameSpanish(boss.name),
                    modifier = Modifier.weight(1f),
                    color = Color.White,
                    fontSize = (20f * fontScale).sp,
                    fontWeight = FontWeight.Bold
                )
                if (boss.shinyAvailable) Text("✨", fontSize = (20f * fontScale).sp)
            }
            Text(
                when {
                    boss.isSuperMega -> "Super Mega · Evento especial"
                    boss.raidKind == "GIGANTAMAX" -> "Combate Gigamax"
                    boss.raidKind == "DYNAMAX" -> "Combate Dynamax"
                    else -> categoryLabel(boss.category)
                },
                color = if (boss.isSuperMega) RaidGreen else RaidBlue,
                fontSize = (15f * fontScale).sp,
                fontWeight = FontWeight.Bold
            )
            val weather = weatherBoostsForTypes(boss.types)
            val cp = if (boss.normalMinCp != null && boss.normalMaxCp != null) {
                "${boss.normalMinCp}–${boss.normalMaxCp}"
            } else "—"
            val boosted = if (boss.boostedMinCp != null && boss.boostedMaxCp != null) {
                "${boss.boostedMinCp}–${boss.boostedMaxCp}"
            } else "—"
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (boss.types.isNotEmpty()) {
                        Text(
                            "Tipo: ${boss.types.joinToString(" / ") { pokemonTypeSpanish(it) }}",
                            color = RaidMuted,
                            fontSize = (14f * fontScale).sp
                        )
                    }
                    if (weather.isNotEmpty()) {
                        Text(
                            "Potenciado: ${weather.joinToString(" · ")}",
                            color = RaidGreen,
                            fontSize = (14f * fontScale).sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    if (boss.normalMinCp != null && boss.normalMaxCp != null) {
                        Text("PC: $cp", color = RaidMuted, fontSize = (14f * fontScale).sp)
                    }
                    if (boss.boostedMinCp != null && boss.boostedMaxCp != null) {
                        Text("PC con clima: $boosted", color = RaidMuted, fontSize = (14f * fontScale).sp)
                    }
                }
                if (pokemonBitmap != null) {
                    Image(
                        bitmap = pokemonBitmap.asImageBitmap(),
                        contentDescription = pokemonNameSpanish(boss.name),
                        modifier = Modifier.width(92.dp).size(112.dp),
                        contentScale = ContentScale.Fit
                    )
                } else {
                    Spacer(modifier = Modifier.width(92.dp))
                }
            }
            if (boss.isShadow) {
                Text(
                    "🟣 Pokémon oscuro",
                    color = Color(0xFFE0A0A8),
                    fontSize = (14f * fontScale).sp,
                    fontWeight = FontWeight.Medium
                )
            }
            boss.eventTitle?.let {
                Text(it, color = Color.White, fontSize = (14f * fontScale).sp)
            }
            if (boss.eventStart != null) {
                Text(
                    "Inicio del evento: ${boss.eventStart}",
                    color = RaidMuted,
                    fontSize = (13f * fontScale).sp
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { picker.launch("image/*") }) {
                    Icon(Icons.Outlined.PhotoCamera, contentDescription = null)
                    Text("Cambiar imagen")
                }
                if (customImageBase64 != null) {
                    TextButton(onClick = onRestoreImage) {
                        Icon(Icons.Outlined.Restore, contentDescription = null)
                        Text("Original")
                    }
                }
            }
            QueueCardControls(boss, queueViewModel, queueState)
        }
    }
}


@Composable
private fun QueueCardControls(
    boss: RaidBoss,
    viewModel: QueueViewModel,
    state: QueueUiState
) {
    val counts = state.countFor(boss.id)
    val activeTicket = state.activeTicketFor(boss.id)
    val sessionTicket = state.pendingSessionTicketFor(boss.id)
    val globalActiveTicket = state.globalActiveTicket()
    var showHostDialog by remember(boss.id) { mutableStateOf(false) }
    var requestedParticipants by remember(boss.id) {
        mutableIntStateOf(minOf(5, boss.maxAdditionalParticipants))
    }
    var selectedWeather by remember(boss.id) { mutableStateOf("SOLEADO") }
    var selectedGymTeam by remember(boss.id) { mutableStateOf("INSTINCT") }
    var showLocationPicker by remember(boss.id) { mutableStateOf(false) }
    var selectedLocationLatitude by remember(boss.id) { mutableStateOf<Double?>(null) }
    var selectedLocationLongitude by remember(boss.id) { mutableStateOf<Double?>(null) }
    var selectedLocationCity by remember(boss.id) { mutableStateOf<String?>(null) }
    var selectedLocationCountry by remember(boss.id) { mutableStateOf<String?>(null) }

    if (showHostDialog) {
        Dialog(
            onDismissRequest = { showHostDialog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(0.94f).fillMaxHeight(0.9f).widthIn(max = 560.dp),
                shape = RoundedCornerShape(30.dp),
                color = Color(0xFF17233F),
                border = BorderStroke(2.dp, Color(0xFF34496F)),
                shadowElevation = 18.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Crear sala",
                            modifier = Modifier.weight(1f),
                            color = Color.White,
                            fontSize = 29.sp,
                            fontWeight = FontWeight.Bold
                        )
                        IconButton(onClick = { showHostDialog = false }) {
                            Text("×", color = Color(0xFFE4ECFF), fontSize = 34.sp)
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("👥", fontSize = 25.sp)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "Participantes",
                            color = Color(0xFFE1E9FA),
                            fontSize = 19.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(40.dp),
                        color = Color(0xFF293F67),
                        border = BorderStroke(1.dp, Color(0xFF405B89))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            TextButton(
                                onClick = { if (requestedParticipants > 1) requestedParticipants-- },
                                enabled = requestedParticipants > 1
                            ) { Text("−", color = Color(0xFFE4ECFF), fontSize = 30.sp) }
                            Text(
                                requestedParticipants.toString(),
                                color = Color.White,
                                fontSize = 30.sp,
                                fontWeight = FontWeight.Bold
                            )
                            TextButton(
                                onClick = { if (requestedParticipants < boss.maxAdditionalParticipants) requestedParticipants++ },
                                enabled = requestedParticipants < boss.maxAdditionalParticipants
                            ) { Text("+", color = Color(0xFFE4ECFF), fontSize = 30.sp) }
                        }
                    }
                    Text(
                        "Máximo: ${boss.maxAdditionalParticipants} participantes adicionales + anfitrión (${boss.maxAdditionalParticipants + 1} en total)",
                        color = Color(0xFFB9D7F5),
                        fontSize = 12.sp
                    )

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("☀️", fontSize = 24.sp)
                        Spacer(Modifier.width(10.dp))
                        Text("Clima", color = Color(0xFFE1E9FA), fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                    }

                    val weatherOptions = listOf(
                        Triple("SOLEADO", "☀️", "Soleado"),
                        Triple("PARCIAL_NUBLADO", "🌤️", "Parcial nublado"),
                        Triple("NUBLADO", "☁️", "Nublado"),
                        Triple("LLUVIOSO", "🌧️", "Lluvioso"),
                        Triple("VIENTO", "🪁", "Viento"),
                        Triple("NIEVE", "❄️", "Nieve"),
                        Triple("NIEBLA", "🌫️", "Niebla")
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        weatherOptions.chunked(4).forEach { weatherRow ->
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                weatherRow.forEach { (value, emoji, label) ->
                                    val selected = selectedWeather == value
                                    Surface(
                                        modifier = Modifier.weight(1f).clickable { selectedWeather = value },
                                        shape = RoundedCornerShape(16.dp),
                                        color = if (selected) Color(0xFF35517D) else Color(0xFF263A5E),
                                        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) Color(0xFF55C8E8) else Color(0xFF40577F))
                                    ) {
                                        Column(modifier = Modifier.padding(vertical = 9.dp, horizontal = 3.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                            Text(emoji, fontSize = 23.sp)
                                            Text(label, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                                        }
                                    }
                                }
                                if (weatherRow.size < 4) repeat(4 - weatherRow.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { showLocationPicker = true },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                            modifier = Modifier.heightIn(min = 36.dp)
                        ) {
                            Text("📍 Ubicación", fontSize = 12.sp, maxLines = 1)
                        }
                        val locationSummary = if (selectedLocationLatitude != null && selectedLocationLongitude != null) {
                            buildString {
                                append(String.format(Locale.US, "%.6f, %.6f", selectedLocationLatitude, selectedLocationLongitude))
                                val place = listOfNotNull(
                                    selectedLocationCity?.takeIf { it.isNotBlank() },
                                    selectedLocationCountry?.takeIf { it.isNotBlank() }
                                ).joinToString(", ")
                                if (place.isNotBlank()) append(" · ").append(place)
                            }
                        } else "Sin ubicación seleccionada"
                        Text(locationSummary, modifier = Modifier.weight(1f),
                            color = if (selectedLocationLatitude != null) Color(0xFFB9D7F5) else Color(0xFFADB8CA),
                            fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    if (selectedLocationLatitude != null && selectedLocationLongitude != null) {
                        TextButton(
                            onClick = {
                                selectedLocationLatitude = null
                                selectedLocationLongitude = null
                                selectedLocationCity = null
                                selectedLocationCountry = null
                            }
                        ) { Text("Quitar ubicación") }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("🔴", fontSize = 23.sp)
                        Spacer(Modifier.width(10.dp))
                        Text("Equipo del gimnasio", color = Color(0xFFE1E9FA), fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                    }

                    val teamOptions = listOf(
                        Triple("INSTINCT", "Instinto", R.drawable.ic_team_instinct),
                        Triple("MYSTIC", "Sabiduría", R.drawable.ic_team_mystic),
                        Triple("VALOR", "Valor", R.drawable.ic_team_valor)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        teamOptions.forEach { (value, label, iconRes) ->
                            val selected = selectedGymTeam == value
                            val teamColor = when (value) {
                                "INSTINCT" -> Color(0xFFFFD52A)
                                "MYSTIC" -> Color(0xFF239BFA)
                                else -> Color(0xFFFF5260)
                            }
                            Surface(
                                modifier = Modifier.weight(1f).clickable { selectedGymTeam = value },
                                shape = RoundedCornerShape(24.dp),
                                color = if (selected) teamColor.copy(alpha = 0.13f) else Color(0xFF202E4A),
                                border = BorderStroke(
                                    if (selected) 2.dp else 1.dp,
                                    if (selected) teamColor else teamColor.copy(alpha = 0.75f)
                                )
                            ) {
                                Column(
                                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 2.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Image(
                                        painter = painterResource(iconRes),
                                        contentDescription = "Equipo $label",
                                        modifier = Modifier.size(42.dp),
                                        contentScale = ContentScale.Fit
                                    )
                                    Text(
                                        label,
                                        color = if (selected) teamColor else Color.White,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }

                    }

                    Button(
                        onClick = {
                            showHostDialog = false
                            viewModel.host(
                                boss.id, requestedParticipants, selectedWeather, selectedGymTeam,
                                selectedLocationLatitude, selectedLocationLongitude,
                                selectedLocationCity, selectedLocationCountry
                            )
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
                        enabled = !state.isLoading && globalActiveTicket == null,
                        shape = RoundedCornerShape(28.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF22C3DD),
                            contentColor = Color(0xFF071426),
                            disabledContainerColor = Color(0xFF53677E)
                        )
                    ) {
                        Text("Crear sala", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    if (showLocationPicker) {
        RaidLocationPickerDialog(
            initialLatitude = selectedLocationLatitude,
            initialLongitude = selectedLocationLongitude,
            onDismiss = { showLocationPicker = false },
            onConfirm = { latitude, longitude, city, country ->
                selectedLocationLatitude = latitude
                selectedLocationLongitude = longitude
                selectedLocationCity = city
                selectedLocationCountry = country
                showLocationPicker = false
            }
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(counts.trainersWaiting.toString(), color = RaidBlue, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text("Entrenadores", color = Color.White, style = MaterialTheme.typography.labelSmall)
            Text("En cola", color = RaidMuted, style = MaterialTheme.typography.labelSmall)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(counts.openRoomsCount.toString(), color = RaidGreen, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text("Salas", color = Color.White, style = MaterialTheme.typography.labelSmall)
            Text("Abiertas", color = RaidMuted, style = MaterialTheme.typography.labelSmall)
        }
    }

    if (activeTicket == null) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { viewModel.join(boss.id) },
                modifier = Modifier.weight(1f),
                enabled = !state.isLoading && globalActiveTicket == null,
                colors = ButtonDefaults.buttonColors(containerColor = RaidBlue),
                shape = RoundedCornerShape(10.dp)
            ) { Text("Unirse") }
            Button(
                onClick = { showHostDialog = true },
                modifier = Modifier.weight(1f),
                enabled = !state.isLoading && globalActiveTicket == null,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF278B5A)),
                shape = RoundedCornerShape(10.dp)
            ) { Text("Crear sala") }
        }
        if (globalActiveTicket != null && globalActiveTicket.bossId != boss.id) {
            Text(
                "Ya tienes una participación activa en otra incursión. Termínala o abandona tu turno antes de iniciar otra.",
                color = RaidMuted,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }

    activeTicket?.let { QueueTicketPanel(it, state, viewModel) }
    if (activeTicket == null && sessionTicket != null) {
        QueueTicketPanel(sessionTicket, state, viewModel)
    }
}

@Composable
private fun QueueTicketPanel(
    ticket: com.zeajeison.raidspogo.data.raids.QueueTicket,
    state: QueueUiState,
    viewModel: QueueViewModel
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF242F40)),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            when {
                ticket.kind == "HOST" && ticket.sessionStatus == "CLOSED" -> {
                    Text("La invitación fue enviada. La incursión se marcará como completada automáticamente en 5 minutos. Puedes finalizarla antes si ya terminó.", color = Color.White)
                    Button(
                        onClick = { ticket.sessionId?.let(viewModel::completeRaid) },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !state.isLoading && ticket.sessionId != null,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF278B5A)),
                        shape = RoundedCornerShape(10.dp)
                    ) { Text("Finalizar incursión ahora") }
                }
                ticket.kind == "HOST" && ticket.sessionStatus == "COMPLETED" -> {
                    Text("Evalúa a los participantes de esta incursión.", color = RaidGreen, fontWeight = FontWeight.Bold)
                    ticket.participants.forEach { participant ->
                        HostParticipantEvaluationCard(ticket, participant, state, viewModel)
                    }
                }
                ticket.kind == "TRAINER" && ticket.sessionStatus == "CLOSED" -> {
                    if (ticket.locationLatitude != null && ticket.locationLongitude != null) {
                        val coordinate = String.format(
                            Locale.US, "%.6f,%.6f",
                            ticket.locationLatitude, ticket.locationLongitude
                        )
                        val clipboard = LocalClipboardManager.current
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("📍 Ubicación de la incursión", color = RaidGreen, fontWeight = FontWeight.SemiBold)
                            Text(
                                "${ticket.locationCity ?: "Ciudad no identificada"}, ${ticket.locationCountry ?: "País no identificado"}",
                                color = Color.White,
                                style = MaterialTheme.typography.bodySmall
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(coordinate, modifier = Modifier.weight(1f), color = RaidBlue, fontWeight = FontWeight.Bold)
                                IconButton(
                                    onClick = { clipboard.setText(AnnotatedString(coordinate)) },
                                    modifier = Modifier.size(38.dp)
                                ) {
                                    Icon(Icons.Outlined.ContentCopy, contentDescription = "Copiar coordenadas", tint = RaidBlue)
                                }
                            }
                        }
                    }
                    Text("Evalúa al anfitrión al finalizar la incursión.", color = RaidMuted)
                }
                ticket.kind == "TRAINER" && ticket.sessionStatus == "COMPLETED" &&
                    !ticket.participantReviewSubmitted -> {
                    ParticipantHostReviewCard(ticket, state, viewModel)
                }
                ticket.status in setOf("WAITING", "PRIORITY") -> {
                    Text(
                        if (ticket.kind == "HOST") "Esperando entrenadores para crear tu sala."
                        else if (ticket.status == "PRIORITY") "Conservas tu posición y tienes prioridad para la próxima asignación."
                        else "Estás en la cola de entrenadores.",
                        color = Color.White,
                        fontWeight = FontWeight.Medium
                    )
                    if (ticket.kind == "HOST" && ticket.status == "WAITING") {
                        Text(
                            "Tu posición en la cola de anfitriones: ${ticket.queuePosition ?: "Actualizando…"}",
                            color = RaidGreen,
                            fontWeight = FontWeight.Bold
                        )
                        ticket.hostQueueDeadline?.let { QueueCountdown(it, "Límite de sala (45 minutos)", warningAtSeconds = 5 * 60L) }
                    }
                    OutlinedButton(
                        onClick = { viewModel.leave(ticket.ticketId) },
                        enabled = !state.isLoading,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Cancelar solicitud") }
                }
                ticket.status == "ASSIGNED" && ticket.kind == "HOST" -> {
                    Text("Tu sala está abierta: ${ticket.participants.size} de ${ticket.requestedParticipants} entrenadores asignados.", color = RaidGreen, fontWeight = FontWeight.Bold)
                    ticket.hostQueueDeadline?.let {
                        QueueCountdown(it, "Límite de sala (45 minutos)", warningAtSeconds = 5 * 60L)
                    }
                    if (ticket.participants.size < ticket.requestedParticipants) {
                        Text(
                            "Posición en la cola: ${ticket.queuePosition ?: "Actualizando…"}",
                            color = RaidGreen,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "Tu sala conserva esta posición hasta completar los participantes.",
                            color = RaidMuted,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Text("Clima ${weatherEmoji(ticket.weather)}", color = RaidMuted, style = MaterialTheme.typography.bodySmall)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Image(
                            painter = painterResource(gymTeamDrawable(ticket.gymTeam)),
                            contentDescription = "Equipo ${gymTeamLabel(ticket.gymTeam)}",
                            modifier = Modifier.size(30.dp),
                            contentScale = ContentScale.Fit
                        )
                        Text(
                            "Gimnasio: ${gymTeamLabel(ticket.gymTeam)}",
                            color = RaidMuted,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    ticket.hostDeadline?.takeIf { it > 0L }?.let { QueueCountdown(it, "180 segundos desde que todos confirmaron") }
                    if ((ticket.hostDeadline ?: 0L) <= 0L) {
                        Text("El tiempo del anfitrión comenzará cuando todos los participantes confirmen.", color = RaidMuted, style = MaterialTheme.typography.bodySmall)
                    }
                    ticket.participants.forEachIndexed { index, participant ->
                        val profile = state.profiles[participant.uid]
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            val trainerName = profile?.nickname ?: "Cargando entrenador…"
                            Text(
                                "${index + 1}. $trainerName",
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (profile != null) {
                                Text("Código: ${profile.trainerCode}", color = RaidMuted, style = MaterialTheme.typography.bodySmall)
                            }
                            Text(
                                when (participant.status) {
                                    "CONFIRMED" -> "Solicitud de amistad enviada"
                                    "EXPIRED" -> "No confirmó a tiempo"
                                    else -> "Pendiente de confirmación"
                                },
                                color = when (participant.status) {
                                    "CONFIRMED" -> RaidGreen
                                    "EXPIRED" -> Color(0xFFFFA36B)
                                    else -> RaidMuted
                                },
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                    val allParticipantsConfirmed =
                        ticket.participants.size == ticket.requestedParticipants &&
                            ticket.participants.all { it.status == "CONFIRMED" }
                    val confirmedNicknames = ticket.participants.mapNotNull { state.profiles[it.uid]?.nickname }
                    if (allParticipantsConfirmed && confirmedNicknames.size == ticket.requestedParticipants) {
                        val clipboard = LocalClipboardManager.current
                        Button(
                            onClick = { clipboard.setText(AnnotatedString(confirmedNicknames.joinToString(","))) },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !state.isLoading,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1689E8))
                        ) {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Copiar motes de todos")
                        }
                    }
                    OutlinedButton(
                        onClick = { ticket.sessionId?.let(viewModel::cancelRoom) },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !state.isLoading && ticket.sessionId != null
                    ) { Text("Cancelar sala") }
                    Button(
                        onClick = { ticket.sessionId?.let(viewModel::invitationSent) },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !state.isLoading && ticket.sessionId != null &&
                            (ticket.hostDeadline ?: 0L) > System.currentTimeMillis(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF278B5A)),
                        shape = RoundedCornerShape(10.dp)
                    ) { Text("Invitación incursión enviada") }
                }
                ticket.status == "ASSIGNED" && ticket.kind == "TRAINER" -> {
                    val host = ticket.hostUid?.let { state.profiles[it] }
                    Text("Te asignaron a una sala.", color = RaidGreen, fontWeight = FontWeight.Bold)
                    if (host != null) {
                        val clipboard = LocalClipboardManager.current
                        Text("Anfitrión: ${host.nickname}", color = Color.White)
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                "Código del anfitrión",
                                color = RaidMuted,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    host.trainerCode,
                                    color = RaidBlue,
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                androidx.compose.material3.IconButton(
                                    onClick = { clipboard.setText(AnnotatedString(host.trainerCode)) },
                                    modifier = Modifier.size(38.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.ContentCopy,
                                        contentDescription = "Copiar código del anfitrión",
                                        tint = RaidBlue,
                                        modifier = Modifier.size(25.dp)
                                    )
                                }
                            }
                        }
                    } else {
                        Text("Cargando los datos del anfitrión…", color = RaidMuted, style = MaterialTheme.typography.bodySmall)
                    }
                    if (ticket.locationLatitude != null && ticket.locationLongitude != null) {
                        val coordinate = String.format(
                            Locale.US, "%.6f,%.6f",
                            ticket.locationLatitude, ticket.locationLongitude
                        )
                        val clipboard = LocalClipboardManager.current
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("📍 Ubicación de la incursión", color = RaidGreen, fontWeight = FontWeight.SemiBold)
                            Text(
                                "${ticket.locationCity ?: "Ciudad no identificada"}, ${ticket.locationCountry ?: "País no identificado"}",
                                color = Color.White,
                                style = MaterialTheme.typography.bodySmall
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(coordinate, modifier = Modifier.weight(1f), color = RaidBlue, fontWeight = FontWeight.Bold)
                                IconButton(
                                    onClick = { clipboard.setText(AnnotatedString(coordinate)) },
                                    modifier = Modifier.size(38.dp)
                                ) {
                                    Icon(Icons.Outlined.ContentCopy, contentDescription = "Copiar coordenadas", tint = RaidBlue)
                                }
                            }
                        }
                    }
                    Text("Clima ${weatherEmoji(ticket.weather)}", color = Color(0xFF75D8FF), fontWeight = FontWeight.SemiBold)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Image(
                            painter = painterResource(gymTeamDrawable(ticket.gymTeam)),
                            contentDescription = "Equipo ${gymTeamLabel(ticket.gymTeam)}",
                            modifier = Modifier.size(28.dp),
                            contentScale = ContentScale.Fit
                        )
                        Text(
                            "Equipo del gimnasio: ${gymTeamLabel(ticket.gymTeam)}",
                            color = RaidMuted,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (ticket.confirmationStatus == "PENDING") {
                        ticket.confirmDeadline?.let { QueueCountdown(it, "Tiempo para confirmar amistad") }
                        Text("Agregar al anfitrión como amigo antes que se agote el tiempo", color = RaidMuted, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Button(
                            onClick = { viewModel.confirmFriendRequest(ticket.ticketId) },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !state.isLoading &&
                                (ticket.confirmDeadline ?: 0L) > System.currentTimeMillis(),
                            colors = ButtonDefaults.buttonColors(containerColor = RaidBlue),
                            shape = RoundedCornerShape(10.dp)
                        ) { Text("Ya envié la solicitud de amistad") }
                    } else if (ticket.confirmationStatus == "CONFIRMED") {
                        Text("Solicitud de amistad confirmada. Espera a que los demás participantes confirmen.", color = RaidGreen)
                        ticket.hostDeadline?.takeIf { it > 0L }?.let {
                            QueueCountdown(it, "Tiempo restante del anfitrión")
                        }
                    }
                    OutlinedButton(onClick = { viewModel.leave(ticket.ticketId) }, modifier = Modifier.fillMaxWidth(), enabled = !state.isLoading) { Text("Cancelar") }
                }
            }
        }
    }
}


private fun weatherEmoji(value: String): String = when (value) {
    "SOLEADO" -> "☀️"
    "PARCIAL_NUBLADO" -> "🌤️"
    "NUBLADO" -> "☁️"
    "LLUVIOSO" -> "🌧️"
    "VIENTO" -> "🪁"
    "NIEVE" -> "❄️"
    "NIEBLA" -> "🌫️"
    else -> "☀️"
}

private fun gymTeamDrawable(value: String): Int = when (value) {
    "INSTINCT" -> R.drawable.ic_team_instinct
    "VALOR" -> R.drawable.ic_team_valor
    "MYSTIC" -> R.drawable.ic_team_mystic
    else -> R.drawable.ic_team_instinct
}

private fun gymTeamLabel(value: String): String = when (value) {
    "INSTINCT" -> "Instinto"
    "VALOR" -> "Valor"
    "MYSTIC" -> "Sabiduría"
    else -> "Instinto"
}

@Composable
private fun HostParticipantEvaluationCard(
    ticket: com.zeajeison.raidspogo.data.raids.QueueTicket,
    participant: com.zeajeison.raidspogo.data.raids.QueueParticipant,
    state: QueueUiState,
    viewModel: QueueViewModel
) {
    val sessionId = ticket.sessionId ?: return
    val reasons = listOf(
        "Límite de pases remotos alcanzado",
        "No envío invitación al anfitrión",
        "No entró a la incursión",
        "Nickname incorrecto"
    )
    var participated by remember(sessionId, participant.uid) { mutableStateOf(true) }
    var reason by remember(sessionId, participant.uid) { mutableStateOf<String?>(null) }
    val profile = state.profiles[participant.uid]

    Card(
        colors = CardDefaults.cardColors(containerColor = RaidSurface),
        shape = RoundedCornerShape(10.dp)
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(profile?.nickname ?: "Entrenador", color = Color.White, fontWeight = FontWeight.SemiBold)
            if (participant.hostEvaluation != null) {
                Text(
                    if (participant.hostEvaluation.participated) "Marcado: Sí participó"
                    else "Marcado: No participó · ${participant.hostEvaluation.reason.orEmpty()}",
                    color = RaidGreen,
                    style = MaterialTheme.typography.bodySmall
                )
                if (participant.hasDiscrepancy) {
                    Text("Discrepancia: el participante indicó una respuesta diferente.", color = Color(0xFFFFB36B), style = MaterialTheme.typography.bodySmall)
                } else if (participant.participantEntered != null) {
                    Text(
                        if (participant.participantEntered) "El participante indicó que sí entró."
                        else "El participante indicó que no entró.",
                        color = RaidMuted,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = participated, onClick = { participated = true; reason = null })
                    Text("Sí participó", color = Color.White)
                    RadioButton(selected = !participated, onClick = { participated = false })
                    Text("No participó", color = Color.White)
                }
                if (!participated) {
                    Text("Motivo:", color = RaidMuted, style = MaterialTheme.typography.labelSmall)
                    reasons.forEach { item ->
                        FilterChip(
                            selected = reason == item,
                            onClick = { reason = item },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(item, fontSize = 12.sp) }
                        )
                    }
                }
                Button(
                    onClick = { viewModel.evaluateParticipant(sessionId, participant.uid, participated, if (participated) null else reason) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !state.isLoading && (participated || reason != null),
                    colors = ButtonDefaults.buttonColors(containerColor = RaidBlue)
                ) { Text("Guardar evaluación") }
            }
        }
    }
}

@Composable
private fun ParticipantHostReviewCard(
    ticket: com.zeajeison.raidspogo.data.raids.QueueTicket,
    state: QueueUiState,
    viewModel: QueueViewModel
) {
    val sessionId = ticket.sessionId ?: return
    val reasons = listOf(
        "Jefe de incursión incorrecto",
        "Sala llena de jugadores remotos",
        "No recibió invitación de unión a la incursión",
        "Límite diario de incursiones remotas alcanzado"
    )
    var entered by remember(sessionId) { mutableStateOf(true) }
    var reason by remember(sessionId) { mutableStateOf<String?>(null) }
    var rating by remember(sessionId) { mutableIntStateOf(10) }

    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text("¿Pudiste entrar a la incursión?", color = Color.White, fontWeight = FontWeight.SemiBold)
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = entered, onClick = { entered = true; reason = null })
            Text("Sí, participé", color = Color.White)
            RadioButton(selected = !entered, onClick = { entered = false })
            Text("No pude entrar", color = Color.White)
        }
        if (!entered) {
            Text("Selecciona el motivo:", color = RaidMuted, style = MaterialTheme.typography.labelSmall)
            reasons.forEach { item ->
                FilterChip(
                    selected = reason == item,
                    onClick = { reason = item },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(item, fontSize = 12.sp) }
                )
            }
        }
        Text("Califica al anfitrión", color = Color.White, fontWeight = FontWeight.SemiBold)
        Text("$rating/10", color = RaidGreen, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Slider(
            value = rating.toFloat(),
            onValueChange = { rating = it.roundToInt().coerceIn(1, 10) },
            valueRange = 1f..10f,
            steps = 8
        )
        Button(
            onClick = { viewModel.evaluateHost(sessionId, entered, if (entered) null else reason, rating) },
            modifier = Modifier.fillMaxWidth(),
            enabled = !state.isLoading && (entered || reason != null),
            colors = ButtonDefaults.buttonColors(containerColor = RaidBlue)
        ) { Text("Enviar evaluación") }
    }
}

@Composable
private fun QueueCountdown(
    deadline: Long,
    label: String,
    warningAtSeconds: Long = 0L
) {
    var now by remember(deadline) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(deadline) {
        while (now < deadline) {
            delay(1_000)
            now = System.currentTimeMillis()
        }
    }
    val seconds = ((deadline - now).coerceAtLeast(0L) + 999L) / 1_000L
    val showWarning = warningAtSeconds > 0L && seconds in 1L..warningAtSeconds
    Text(
        "$label: ${seconds}s",
        color = if (showWarning || seconds <= 10L) Color(0xFFFFA36B) else RaidMuted,
        style = MaterialTheme.typography.bodySmall,
        fontWeight = FontWeight.Medium
    )
    if (showWarning) {
        Text(
            "Aviso: la sala se cerrará automáticamente al cumplir 45 minutos.",
            color = Color(0xFFFFA36B),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold
        )
    }
}


/**
 * Carga la imagen específica de la variante del jefe.
 * Prioridad: variante exacta (incluido oscuro), alias de forma y finalmente imagen base.
 */
fun loadPokemonImage(context: android.content.Context, boss: RaidBoss): Bitmap? {
    fun slug(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "")
        .lowercase(Locale.ROOT)
        .replace(Regex("[^a-z0-9]+"), "_")
        .trim('_')

    val slugs = linkedSetOf<String>()
    val rawNameSlug = slug(boss.name)
    // Leak Duck nombra algunos jefes oscuros como "Shadow Dialga".
    // El nombre del archivo usa el nombre base y el sufijo "_shadow".
    val full = if (boss.isShadow) {
        rawNameSlug.removePrefix("shadow_").removeSuffix("_shadow")
    } else {
        rawNameSlug
    }
    if (full.isNotBlank()) slugs += full

    // Admite nombres que comienzan por la forma, además de los que la incluyen al final.
    val prefixes = listOf("origin_forme_", "origin_form_", "altered_forme_", "altered_form_", "mega_", "primal_")
    prefixes.firstOrNull { full.startsWith(it) }?.let { prefix ->
        full.removePrefix(prefix).takeIf { it.isNotBlank() }?.let { base ->
            slugs += base
            slugs += "${base}_${prefix.removeSuffix("_")}"
        }
    }
    if (boss.isSuperMega) {
        slugs += "super_mega_$full"
        slugs += "${full}_super_mega"
    }

    val stems = linkedSetOf<String>()
    if (boss.isShadow) slugs.forEach { stems += "pokemon_${it}_shadow" }
    slugs.forEach { stems += "pokemon_$it" }

    for (stem in stems) {
        for (extension in listOf("webp", "png")) {
            val bitmap = runCatching {
                context.assets.open("pokemon-images/$stem.$extension").use {
                    BitmapFactory.decodeStream(it)
                }
            }.getOrNull()
            if (bitmap != null) return bitmap
        }
    }
    return null
}

private fun categoryLabel(value: String): String = when (value) {
    "1-Star Raids" -> "1 estrella"
    "3-Star Raids" -> "3 estrellas"
    "5-Star Raids" -> "5 estrellas"
    "Mega Raids" -> "Mega"
    "Super Mega" -> "Super Mega"
    "Ultrabestias" -> "Ultrabestias"
    "Élite" -> "Élite"
    "Gigamax" -> "Gigamax"
    else -> value
}

private fun formatUpdatedAt(value: String): String {
    return try {
        val input = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val date = input.parse(value) ?: return value
        SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("es", "CO")).format(date)
    } catch (_: Exception) {
        value
    }
}


fun pokemonNameSpanish(value: String): String {
    val normalized = value.trim()
        .removeSuffix("_GIGANTAMAX")
        .removeSuffix("_DYNAMAX")
        .removeSuffix("_SHADOW_FORM")
        .removeSuffix("_SHADOW")
        .replace('_', ' ')
        .lowercase(Locale.ROOT)
        .split(' ')
        .filter { it.isNotBlank() }
        .joinToString(" ") { word -> word.replaceFirstChar { it.uppercase(Locale.ROOT) } }
    val localized = mapOf(
        "Type: Null" to "Código Cero",
        "Great Tusk" to "Colmilargo",
        "Scream Tail" to "Colagrito",
        "Brute Bonnet" to "Furioseta",
        "Flutter Mane" to "Melenaleteo",
        "Slither Wing" to "Reptalada",
        "Sandy Shocks" to "Pelarena",
        "Iron Treads" to "Ferrodada",
        "Iron Bundle" to "Ferrosaco",
        "Iron Hands" to "Ferropalmas",
        "Iron Jugulis" to "Ferrocuello",
        "Iron Moth" to "Ferropolilla",
        "Iron Thorns" to "Ferropúas",
        "Roaring Moon" to "Bramaluna",
        "Iron Valiant" to "Ferropaladín",
        "Walking Wake" to "Ondulagua",
        "Iron Leaves" to "Ferroverdor",
        "Gouging Fire" to "Flamariete",
        "Raging Bolt" to "Electrofuria",
        "Iron Boulder" to "Ferromole",
        "Iron Crown" to "Ferrotesta"
    )
    return localized[normalized] ?: normalized
}

private fun canonicalPokemonType(value: String): String {
    val key = value.trim().lowercase(java.util.Locale.ROOT)
        .replace(" ", "")
        .replace("-", "")
        .replace("_", "")
    return when (key) {
        "normal" -> "normal"
        "fire", "fuego" -> "fire"
        "water", "agua" -> "water"
        "electric", "eléctrico", "electrico" -> "electric"
        "grass", "planta" -> "grass"
        "ice", "hielo" -> "ice"
        "fighting", "lucha" -> "fighting"
        "poison", "veneno" -> "poison"
        "ground", "tierra" -> "ground"
        "flying", "volador" -> "flying"
        "psychic", "psíquico", "psiquico" -> "psychic"
        "bug", "bicho" -> "bug"
        "rock", "roca" -> "rock"
        "ghost", "fantasma" -> "ghost"
        "dragon", "dragón" -> "dragon"
        "dark", "siniestro" -> "dark"
        "steel", "acero" -> "steel"
        "fairy", "hada" -> "fairy"
        else -> key
    }
}

private fun pokemonTypeSpanish(value: String): String = when (canonicalPokemonType(value)) {
    "normal" -> "Normal"
    "fire" -> "Fuego"
    "water" -> "Agua"
    "electric" -> "Eléctrico"
    "grass" -> "Planta"
    "ice" -> "Hielo"
    "fighting" -> "Lucha"
    "poison" -> "Veneno"
    "ground" -> "Tierra"
    "flying" -> "Volador"
    "psychic" -> "Psíquico"
    "bug" -> "Bicho"
    "rock" -> "Roca"
    "ghost" -> "Fantasma"
    "dragon" -> "Dragón"
    "dark" -> "Siniestro"
    "steel" -> "Acero"
    "fairy" -> "Hada"
    else -> value.trim().replaceFirstChar { it.uppercase() }
}

private fun weatherBoostsForTypes(types: List<String>): List<String> {
    val weatherByType = mapOf(
        "fire" to "☀️ Soleado / 🌙 Despejado",
        "grass" to "☀️ Soleado / 🌙 Despejado",
        "ground" to "☀️ Soleado / 🌙 Despejado",
        "normal" to "⛅ Parcial nublado",
        "rock" to "⛅ Parcial nublado",
        "fairy" to "☁️ Nublado",
        "fighting" to "☁️ Nublado",
        "poison" to "☁️ Nublado",
        "water" to "🌧️ Lluvioso",
        "bug" to "🌧️ Lluvioso",
        "electric" to "🌧️ Lluvioso",
        "dragon" to "🪁 Viento",
        "psychic" to "🌪️ Viento",
        "flying" to "🌪️ Viento",
        "steel" to "❄️ Nieve",
        "ice" to "❄️ Nieve",
        "ghost" to "🌫️ Niebla",
        "dark" to "🌫️ Niebla"
    )
    return types.mapNotNull { weatherByType[canonicalPokemonType(it)] }.distinct()
}
