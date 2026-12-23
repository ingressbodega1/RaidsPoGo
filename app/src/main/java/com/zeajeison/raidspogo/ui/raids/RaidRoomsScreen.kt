package com.zeajeison.raidspogo.ui.raids

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.firebase.Timestamp
import com.zeajeison.raidspogo.data.raids.CreateRaidRoomRequest
import com.zeajeison.raidspogo.data.raids.RaidBoss
import com.zeajeison.raidspogo.data.raids.RaidRoom
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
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
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            OutlinedButton(onClick = { showCatalog = false }) {
                Text("Volver a salas")
            }
            RaidCatalogScreen(catalogViewModel)
        }
        return
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "Incursiones disponibles",
            color = Color.White,
            fontSize = 24.sp,
            style = MaterialTheme.typography.headlineSmall
        )
        Text(
            "Consulta salas creadas por otros entrenadores o publica tu propia incursión.",
            color = RoomsMuted,
            style = MaterialTheme.typography.bodySmall
        )
        OutlinedButton(
            onClick = { showCatalog = true },
            modifier = Modifier.fillMaxWidth()
        ) {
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
        ) {
            Text(if (showCreateForm) "Cancelar creación" else "＋ Crear una sala")
        }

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
                Text(it, modifier = Modifier.padding(13.dp), color = Color(0xFFFF9D9D))
            }
        }
        state.infoMessage?.let {
            Card(colors = CardDefaults.cardColors(containerColor = RoomsSurface)) {
                Text(it, modifier = Modifier.padding(13.dp), color = RoomsGreen)
            }
        }

        Text(
            "Salas recientes",
            color = Color.White,
            fontSize = 19.sp,
            style = MaterialTheme.typography.titleLarge
        )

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
                    Text(
                        "Todavía no hay salas publicadas. Puedes crear la primera.",
                        modifier = Modifier.padding(16.dp),
                        color = RoomsMuted
                    )
                }
            }
            else -> state.rooms.forEach { room ->
                RaidRoomCard(room)
            }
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
    var bossMenuExpanded by remember { mutableStateOf(false) }
    var gymName by remember { mutableStateOf("") }
    var location by remember { mutableStateOf("") }
    val initialStart = remember {
        LocalDateTime.now().plusHours(2).withMinute(0).withSecond(0).withNano(0)
    }
    var dateText by remember { mutableStateOf(initialStart.toLocalDate().format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))) }
    var startTimeText by remember { mutableStateOf(initialStart.toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm"))) }
    var endTimeText by remember { mutableStateOf(initialStart.toLocalTime().plusHours(1).format(DateTimeFormatter.ofPattern("HH:mm"))) }
    var weather by remember { mutableStateOf("SIN_CLIMA") }
    var gymTeam by remember { mutableStateOf("NEUTRAL") }
    var mode by remember { mutableStateOf("REMOTA") }
    var validationError by remember { mutableStateOf<String?>(null) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = RoomsSurface),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(
            modifier = Modifier.padding(15.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp)
        ) {
            Text("Nueva incursión", color = Color.White, style = MaterialTheme.typography.titleLarge)

            Text("Jefe de incursión", color = RoomsMuted)
            Box {
                OutlinedTextField(
                    value = selectedBoss?.let { pokemonNameSpanish(it.name) } ?: "",
                    onValueChange = {},
                    modifier = Modifier.fillMaxWidth().clickable { bossMenuExpanded = true },
                    readOnly = true,
                    enabled = bosses.isNotEmpty(),
                    label = { Text("Selecciona un jefe activo") },
                    trailingIcon = { Text("▾", color = RoomsMuted) }
                )
                DropdownMenu(
                    expanded = bossMenuExpanded,
                    onDismissRequest = { bossMenuExpanded = false },
                    modifier = Modifier.heightIn(max = 320.dp)
                ) {
                    bosses.forEach { boss ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(pokemonNameSpanish(boss.name))
                                    Text(
                                        if (boss.isSuperMega) "Super Mega" else boss.category,
                                        color = RoomsMuted,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            },
                            onClick = {
                                selectedBossId = boss.id
                                bossMenuExpanded = false
                            }
                        )
                    }
                }
            }
            if (bosses.isEmpty()) {
                Text("El catálogo todavía se está cargando. Intenta de nuevo en unos segundos.", color = RoomsMuted)
            }

            OutlinedTextField(
                value = gymName,
                onValueChange = { gymName = it.take(80); validationError = null },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Nombre del gimnasio") },
                singleLine = true
            )
            OutlinedTextField(
                value = location,
                onValueChange = { location = it.take(180); validationError = null },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Ubicación o referencia") },
                placeholder = { Text("Barrio, ciudad o dirección aproximada") },
                supportingText = { Text("No publiques información privada; usa una referencia del lugar.") }
            )

            Text("Fecha de la incursión (dd/MM/aaaa)", color = RoomsMuted)
            OutlinedTextField(
                value = dateText,
                onValueChange = { dateText = it.take(10); validationError = null },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("23/12/2026") }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = startTimeText,
                    onValueChange = { startTimeText = it.take(5); validationError = null },
                    modifier = Modifier.weight(1f),
                    label = { Text("Hora inicio") },
                    singleLine = true,
                    placeholder = { Text("18:30") }
                )
                OutlinedTextField(
                    value = endTimeText,
                    onValueChange = { endTimeText = it.take(5); validationError = null },
                    modifier = Modifier.weight(1f),
                    label = { Text("Vence") },
                    singleLine = true,
                    placeholder = { Text("19:30") }
                )
            }

            Text("Modalidad", color = RoomsMuted)
            ChoiceChips(
                values = listOf("REMOTA" to "Remota", "PRESENCIAL" to "Presencial"),
                selected = mode,
                onSelected = { mode = it }
            )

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
            ChoiceChips(
                values = listOf(
                    "NEUTRAL" to "Neutral",
                    "MYSTIC" to "🔵 Místico",
                    "VALOR" to "🔴 Valor",
                    "INSTINCT" to "🟡 Instinto"
                ),
                selected = gymTeam,
                onSelected = { gymTeam = it }
            )

            validationError?.let {
                Text(it, color = Color(0xFFFF9D9D), style = MaterialTheme.typography.bodySmall)
            }

            Button(
                onClick = {
                    try {
                        val dateFormatter = DateTimeFormatter.ofPattern("dd/MM/uuuu")
                            .withResolverStyle(ResolverStyle.STRICT)
                        val date = LocalDate.parse(dateText, dateFormatter)
                        val startTime = LocalTime.parse(startTimeText, DateTimeFormatter.ofPattern("HH:mm"))
                        var endTime = LocalTime.parse(endTimeText, DateTimeFormatter.ofPattern("HH:mm"))
                        val start = LocalDateTime.of(date, startTime)
                        var end = LocalDateTime.of(date, endTime)
                        if (!end.isAfter(start)) {
                            end = end.plusDays(1)
                        }
                        if (selectedBoss == null) {
                            throw IllegalArgumentException("Selecciona un jefe de incursión activo.")
                        }
                        if (gymName.trim().length < 2) {
                            throw IllegalArgumentException("Escribe el nombre del gimnasio.")
                        }
                        if (location.trim().length < 3) {
                            throw IllegalArgumentException("Escribe una ubicación o referencia válida.")
                        }
                        if (!start.isAfter(LocalDateTime.now())) {
                            throw IllegalArgumentException("La hora de inicio debe ser futura.")
                        }
                        val zone = ZoneId.systemDefault()
                        onCreate(
                            CreateRaidRoomRequest(
                                bossId = selectedBoss.id,
                                bossName = pokemonNameSpanish(selectedBoss.name),
                                bossCategory = selectedBoss.category,
                                gymName = gymName.trim(),
                                location = location.trim(),
                                startsAt = Timestamp(Date.from(start.atZone(zone).toInstant())),
                                expiresAt = Timestamp(Date.from(end.atZone(zone).toInstant())),
                                weather = weather,
                                gymTeam = gymTeam,
                                mode = mode
                            )
                        )
                    } catch (error: Exception) {
                        validationError = error.message ?: "Revisa los datos del formulario."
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
        Column(
            modifier = Modifier.padding(15.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row {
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
            Text("${room.bossCategory} · ${if (room.mode == "REMOTA") "Remota" else "Presencial"}", color = RoomsBlue)
            Text("Anfitrión: ${room.hostNickname}", color = RoomsMuted)
            Text("Gimnasio: ${room.gymName}", color = Color.White)
            Text("Ubicación: ${room.location}", color = RoomsMuted)
            room.startsAt?.let {
                Text("Inicio: ${formatRoomTime(it.toDate())}", color = Color.White)
            }
            room.expiresAt?.let {
                Text("Vence: ${formatRoomTime(it.toDate())}", color = RoomsMuted)
            }
            Text(
                "Clima: ${weatherLabel(room.weather)} · Equipo: ${teamLabel(room.gymTeam)}",
                color = RoomsMuted,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

private fun formatRoomTime(date: Date): String =
    SimpleDateFormat("dd/MM/yyyy · HH:mm", Locale("es", "CO")).format(date)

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
    "MYSTIC" -> "Místico"
    "VALOR" -> "Valor"
    "INSTINCT" -> "Instinto"
    else -> value
}
