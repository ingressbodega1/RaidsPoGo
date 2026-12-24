package com.zeajeison.raidspogo.ui.raids

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import android.graphics.BitmapFactory
import com.google.firebase.Timestamp
import com.zeajeison.raidspogo.R
import com.zeajeison.raidspogo.data.raids.CreateRaidRoomRequest
import com.zeajeison.raidspogo.data.raids.RaidBoss
import com.zeajeison.raidspogo.data.raids.RaidRoom
import java.text.SimpleDateFormat
import java.text.Normalizer
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Date
import java.util.Locale

private val RoomsBlue = Color(0xFF477DDB)
private val RoomsSurface = Color(0xFF1B2230)
private val RoomsMuted = Color(0xFFADB8CA)
private val RoomsGreen = Color(0xFF77D6A3)

@Composable
fun RaidRoomsScreen(
    catalogViewModel: RaidCatalogViewModel = viewModel(),
    roomsViewModel: RaidRoomsViewModel = viewModel()
) {
    val catalog by catalogViewModel.uiState.collectAsState()
    val state by roomsViewModel.uiState.collectAsState()
    var showCreateForm by remember { mutableStateOf(false) }
    var showCatalog by remember { mutableStateOf(false) }

    if (showCatalog) {
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp)) {
            OutlinedButton(onClick = { showCatalog = false }) { Text("Volver a salas") }
            RaidCatalogScreen(catalogViewModel)
        }
        return
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Incursiones disponibles", color = Color.White, fontSize = 24.sp,
            style = MaterialTheme.typography.headlineSmall)
        Text("Consulta salas creadas por otros entrenadores o publica tu propia incursión.",
            color = RoomsMuted, style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = { showCatalog = true }, modifier = Modifier.fillMaxWidth()) {
            Text("Consultar catálogo de jefes activos")
        }
        Button(
            onClick = {
                roomsViewModel.clearMessages()
                showCreateForm = !showCreateForm
            },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = RoomsBlue),
            shape = RoundedCornerShape(12.dp)
        ) { Text(if (showCreateForm) "Cancelar creación" else "＋ Crear una sala") }

        if (showCreateForm) {
            CreateRaidRoomForm(
                bosses = catalog.bosses,
                isCreating = state.isCreating,
                onCreate = { request ->
                    roomsViewModel.createRoom(request)
                    showCreateForm = false
                }
            )
        }

        state.errorMessage?.let {
            Card(colors = CardDefaults.cardColors(containerColor = RoomsSurface)) {
                Text(it, Modifier.padding(13.dp), color = Color(0xFFFF9D9D))
            }
        }
        state.infoMessage?.let {
            Card(colors = CardDefaults.cardColors(containerColor = RoomsSurface)) {
                Text(it, Modifier.padding(13.dp), color = RoomsGreen)
            }
        }

        Text("Salas recientes", color = Color.White, fontSize = 19.sp,
            style = MaterialTheme.typography.titleLarge)
        when {
            state.isLoading -> {
                CircularProgressIndicator(color = RoomsBlue)
                Text("Consultando incursiones…", color = RoomsMuted)
            }
            state.rooms.isEmpty() -> {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = RoomsSurface),
                    shape = RoundedCornerShape(15.dp)
                ) {
                    Text("Todavía no hay salas publicadas. Puedes crear la primera.",
                        Modifier.padding(16.dp), color = RoomsMuted)
                }
            }
            else -> state.rooms.forEach { room -> RaidRoomCard(room) }
        }
    }
}

@Composable
private fun CreateRaidRoomForm(
    bosses: List<RaidBoss>,
    isCreating: Boolean,
    onCreate: (CreateRaidRoomRequest) -> Unit
) {
    var selectedBossId by remember { mutableStateOf("") }
    val selectedBoss = bosses.firstOrNull { it.id == selectedBossId } ?: bosses.firstOrNull()
    var showBossPicker by remember { mutableStateOf(false) }
    var weather by remember { mutableStateOf("SIN_CLIMA") }
    var gymTeam by remember { mutableStateOf("NEUTRAL") }
    var requiredParticipants by remember { mutableStateOf(5) }
    var validationError by remember { mutableStateOf<String?>(null) }

    if (showBossPicker) {
        AlertDialog(
            onDismissRequest = { showBossPicker = false },
            title = { Text("Selecciona el jefe de incursión") },
            text = {
                if (bosses.isEmpty()) {
                    Text("El catálogo todavía se está cargando.")
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 430.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(bosses, key = { it.id }) { boss ->
                            Card(
                                modifier = Modifier.fillMaxWidth().clickable {
                                    selectedBossId = boss.id
                                    showBossPicker = false
                                },
                                colors = CardDefaults.cardColors(
                                    containerColor = if (boss.id == selectedBoss?.id)
                                        Color(0xFF263B59) else RoomsSurface
                                )
                            ) {
                                Column(Modifier.padding(11.dp)) {
                                    Text(pokemonNameSpanish(boss.name), color = Color.White)
                                    Text(
                                        if (boss.isSuperMega) "Super Mega" else boss.category,
                                        color = RoomsMuted,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                OutlinedButton(onClick = { showBossPicker = false }) { Text("Cerrar") }
            },
            containerColor = Color(0xFF202A3A),
            titleContentColor = Color.White,
            textContentColor = RoomsMuted
        )
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = RoomsSurface),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
            Text("Nueva incursión", color = Color.White, style = MaterialTheme.typography.titleLarge)
            Text("Jefe de incursión", color = RoomsMuted)
            OutlinedButton(
                onClick = { showBossPicker = true },
                modifier = Modifier.fillMaxWidth(),
                enabled = bosses.isNotEmpty()
            ) {
                Text(selectedBoss?.let { pokemonNameSpanish(it.name) }
                    ?: if (bosses.isEmpty()) "Cargando catálogo…" else "Selecciona un jefe activo")
            }

            selectedBoss?.let { boss ->
                val context = LocalContext.current
                val imageName = pokemonImageResourceName(boss.name)
                val pokemonBitmap = remember(boss.id, imageName) {
                    runCatching {
                        val stream = try {
                            context.assets.open("pokemon-images/$imageName.webp")
                        } catch (_: Exception) {
                            context.assets.open("pokemon-images/$imageName.png")
                        }
                        stream.use { BitmapFactory.decodeStream(it) }
                    }.getOrNull()
                }
                if (pokemonBitmap != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Image(
                            bitmap = pokemonBitmap.asImageBitmap(),
                            contentDescription = pokemonNameSpanish(boss.name),
                            modifier = Modifier.size(76.dp),
                            contentScale = ContentScale.Fit
                        )
                    }
                }
            }

            Text("Participantes necesarios", color = RoomsMuted)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                (1..10).toList().chunked(5).forEach { numbers ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        numbers.forEach { number ->
                            FilterChip(
                                selected = requiredParticipants == number,
                                onClick = { requiredParticipants = number },
                                modifier = Modifier.weight(1f),
                                label = {
                                    Text(
                                        when (number) {
                                            1 -> "👤 1"
                                            10 -> "👥 10"
                                            else -> number.toString()
                                        },
                                        fontSize = 12.sp
                                    )
                                }
                            )
                        }
                    }
                }
            }

            Text("Clima", color = RoomsMuted)
            ChoiceChips(
                values = listOf(
                    "SIN_CLIMA" to "Sin clima",
                    "SOLEADO" to "☀️ Soleado",
                    "PARCIAL_NUBLADO" to "⛅ Parcial",
                    "NUBLADO" to "☁️ Nublado",
                    "LLUVIOSO" to "🌧️ Lluvia",
                    "VIENTO" to "🪁 Viento",
                    "NIEVE" to "❄️ Nieve",
                    "NIEBLA" to "🌫️ Niebla"
                ),
                selected = weather,
                onSelected = { weather = it }
            )

            Text("Equipo del gimnasio", color = RoomsMuted)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                TeamOption(
                    modifier = Modifier.weight(1f),
                    name = "Instinto",
                    image = R.drawable.ic_team_instinct,
                    selected = gymTeam == "INSTINCT",
                    onClick = { gymTeam = "INSTINCT" }
                )
                TeamOption(
                    modifier = Modifier.weight(1f),
                    name = "Valor",
                    image = R.drawable.ic_team_valor,
                    selected = gymTeam == "VALOR",
                    onClick = { gymTeam = "VALOR" }
                )
                TeamOption(
                    modifier = Modifier.weight(1f),
                    name = "Sabiduría",
                    image = R.drawable.ic_team_mystic,
                    selected = gymTeam == "MYSTIC",
                    onClick = { gymTeam = "MYSTIC" }
                )
            }
            FilterChip(
                selected = gymTeam == "NEUTRAL",
                onClick = { gymTeam = "NEUTRAL" },
                label = { Text("Gimnasio neutral / sin equipo") }
            )

            validationError?.let {
                Text(it, color = Color(0xFFFF9D9D), style = MaterialTheme.typography.bodySmall)
            }

            Button(
                onClick = {
                    if (selectedBoss == null) {
                        validationError = "Selecciona un jefe de incursión activo."
                    } else {
                        val now = LocalDateTime.now()
                        val start = now.plusHours(2)
                        val end = now.plusHours(3)
                        val zone = ZoneId.systemDefault()
                        onCreate(
                            CreateRaidRoomRequest(
                                bossId = selectedBoss.id,
                                bossName = pokemonNameSpanish(selectedBoss.name),
                                bossCategory = selectedBoss.category,
                                gymName = "No especificado",
                                location = "No especificada",
                                startsAt = Timestamp(Date.from(start.atZone(zone).toInstant())),
                                expiresAt = Timestamp(Date.from(end.atZone(zone).toInstant())),
                                weather = weather,
                                gymTeam = gymTeam,
                                mode = "REMOTA",
                                requiredParticipants = requiredParticipants
                            )
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !isCreating && selectedBoss != null,
                colors = ButtonDefaults.buttonColors(containerColor = RoomsBlue),
                shape = RoundedCornerShape(12.dp)
            ) {
                if (isCreating) CircularProgressIndicator(color = Color.White)
                else Text("Publicar incursión")
            }
        }
    }
}

@Composable
private fun TeamOption(
    modifier: Modifier,
    name: String,
    image: Int,
    selected: Boolean,
    onClick: () -> Unit
) {
    Card(
        modifier = modifier
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) RoomsBlue else Color(0xFF465267),
                shape = RoundedCornerShape(13.dp)
            )
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) Color(0xFF263B59) else Color(0xFF242D3B)
        ),
        shape = RoundedCornerShape(13.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 9.dp, horizontal = 3.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Image(
                painter = painterResource(image),
                contentDescription = "Equipo $name",
                modifier = Modifier.size(70.dp),
                contentScale = ContentScale.Fit
            )
            Text(name, color = Color.White, fontSize = 11.sp)
            if (selected) Text("Seleccionado", color = RoomsGreen, fontSize = 9.sp)
        }
    }
}

@Composable
private fun ChoiceChips(
    values: List<Pair<String, String>>,
    selected: String,
    onSelected: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        values.chunked(3).forEach { rowValues ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                rowValues.forEach { (value, label) ->
                    FilterChip(
                        selected = selected == value,
                        onClick = { onSelected(value) },
                        label = { Text(label, fontSize = 11.sp) }
                    )
                }
            }
        }
    }
}

@Composable
private fun RaidRoomCard(room: RaidRoom) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = RoomsSurface),
        shape = RoundedCornerShape(15.dp)
    ) {
        Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    room.bossName,
                    modifier = Modifier.weight(1f),
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    if (room.status == "ESPERANDO") "● Disponible" else room.status,
                    color = RoomsGreen,
                    style = MaterialTheme.typography.labelMedium
                )
            }
            Text(room.bossCategory, color = RoomsBlue)
            Text("Anfitrión: ${room.hostNickname}", color = RoomsMuted)
            Text(
                "Clima: ${weatherLabel(room.weather)} · Equipo: ${teamLabel(room.gymTeam)}",
                color = RoomsMuted,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

private fun pokemonImageResourceName(name: String): String {
    val normalized = Normalizer.normalize(name, Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "")
        .lowercase(Locale.ROOT)
        .replace(Regex("[^a-z0-9]+"), "_")
        .trim('_')
    return "pokemon_$normalized"
}

private fun weatherLabel(value: String): String = when (value) {
    "SIN_CLIMA" -> "Sin clima"
    "SOLEADO" -> "☀️ Soleado"
    "PARCIAL_NUBLADO" -> "⛅ Parcialmente nublado"
    "NUBLADO" -> "☁️ Nublado"
    "LLUVIOSO" -> "🌧️ Lluvioso"
    "VIENTO" -> "🪁 Viento"
    "NIEVE" -> "❄️ Nieve"
    "NIEBLA" -> "🌫️ Niebla"
    else -> value
}

private fun teamLabel(value: String): String = when (value) {
    "NEUTRAL" -> "Neutral"
    "MYSTIC" -> "Sabiduría"
    "VALOR" -> "Valor"
    "INSTINCT" -> "Instinto"
    else -> value
}
