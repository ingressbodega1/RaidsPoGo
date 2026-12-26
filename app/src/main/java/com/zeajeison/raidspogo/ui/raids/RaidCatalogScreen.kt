package com.zeajeison.raidspogo.ui.raids

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import com.zeajeison.raidspogo.data.raids.RaidBoss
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
    val catalogUpdatedAt = state.updatedAt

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
            }
            OutlinedButton(
                onClick = catalogViewModel::refreshCatalog,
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

        state.refreshMessage?.let {
            Card(
                colors = CardDefaults.cardColors(containerColor = RaidSurface),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    it,
                    modifier = Modifier.padding(12.dp),
                    color = RaidGreen,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium
                )
            }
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
        if (catalogUpdatedAt != null) {
            Text(
                "Fuente: Leak Duck · Datos publicados: ${formatUpdatedAt(catalogUpdatedAt)}",
                color = RaidMuted,
                style = MaterialTheme.typography.labelSmall
            )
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
                        RaidBossCard(boss, queueViewModel, queueState)
                    }
                }
            }
        }
    }
}

@Composable
private fun RaidBossCard(boss: RaidBoss, queueViewModel: QueueViewModel, queueState: QueueUiState) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = RaidSurface),
        shape = RoundedCornerShape(15.dp)
    ) {
        Column(
            modifier = Modifier.padding(15.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            val context = LocalContext.current
            val pokemonBitmap = remember(boss.id, boss.name, boss.isShadow, boss.isSuperMega) {
                loadPokemonImage(context, boss)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    pokemonNameSpanish(boss.name),
                    modifier = Modifier.weight(1f),
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold
                )
                if (boss.shinyAvailable) {
                    Text(
                        "✨",
                        fontSize = 20.sp
                    )
                }
            }
            Text(
                if (boss.isSuperMega) "Super Mega · Evento especial"
                else categoryLabel(boss.category),
                color = if (boss.isSuperMega) RaidGreen else RaidBlue,
                style = MaterialTheme.typography.labelMedium,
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
                    Text(
                        "Tipo: ${boss.types.joinToString(" / ") { pokemonTypeSpanish(it) }.ifBlank { "—" }}",
                        color = RaidMuted,
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "Potenciado: ${weather.joinToString(" · ").ifBlank { "—" }}",
                        color = RaidGreen,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium
                    )
                    Text("PC: $cp", color = RaidMuted, style = MaterialTheme.typography.bodySmall)
                    Text("PC con clima: $boosted", color = RaidMuted, style = MaterialTheme.typography.bodySmall)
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
                    fontWeight = FontWeight.Medium
                )
            }
            boss.eventTitle?.let {
                Text(it, color = Color.White, style = MaterialTheme.typography.bodySmall)
            }
            if (boss.eventStart != null) {
                Text(
                    "Inicio del evento: ${boss.eventStart}",
                    color = RaidMuted,
                    style = MaterialTheme.typography.labelSmall
                )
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
    var requestedParticipants by remember(boss.id) { mutableIntStateOf(5) }
    var selectedWeather by remember(boss.id) { mutableStateOf("SOLEADO") }
    var selectedGymTeam by remember(boss.id) { mutableStateOf("NEUTRAL") }

    if (showHostDialog) {
        AlertDialog(
            modifier = Modifier.fillMaxWidth(0.96f).widthIn(max = 560.dp),
            properties = DialogProperties(usePlatformDefaultWidth = false),
            onDismissRequest = { showHostDialog = false },
            title = { Text("Crear sala para ${pokemonNameSpanish(boss.name)}") },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Text("Entrenadores adicionales", color = RaidMuted)
                    (1..10).toList().chunked(5).forEach { numbers ->
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            numbers.forEach { number ->
                                FilterChip(
                                    selected = requestedParticipants == number,
                                    onClick = { requestedParticipants = number },
                                    modifier = Modifier.weight(1f),
                                    label = { Text(number.toString()) }
                                )
                            }
                        }
                    }
                    Text("Clima de la incursión", color = RaidMuted, fontWeight = FontWeight.SemiBold)
                    listOf(
                        "SOLEADO" to "☀️ Soleado",
                        "PARCIAL_NUBLADO" to "⛅ Parcial",
                        "NUBLADO" to "☁️ Nublado",
                        "LLUVIOSO" to "🌧️ Lluvia",
                        "VIENTO" to "🪁 Viento",
                        "NIEVE" to "❄️ Nieve",
                        "NIEBLA" to "🌫️ Niebla"
                    ).chunked(2).forEach { options ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            options.forEach { (value, label) ->
                                FilterChip(
                                    selected = selectedWeather == value,
                                    onClick = { selectedWeather = value },
                                    modifier = Modifier.weight(1f),
                                    label = { Text(label, fontSize = 11.sp) }
                                )
                            }
                        }
                    }
                    Text("Equipo del gimnasio", color = RaidMuted, fontWeight = FontWeight.SemiBold)
                    listOf(
                        "NEUTRAL" to "Neutral",
                        "INSTINCT" to "Instinto",
                        "VALOR" to "Valor",
                        "MYSTIC" to "Sabiduría"
                    ).chunked(2).forEach { options ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            options.forEach { (value, label) ->
                                FilterChip(
                                    selected = selectedGymTeam == value,
                                    onClick = { selectedGymTeam = value },
                                    modifier = Modifier.weight(1f),
                                    leadingIcon = { Text(gymTeamIcon(value), fontSize = 17.sp) },
                                    label = { Text(label, fontSize = 11.sp) }
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showHostDialog = false
                        viewModel.host(boss.id, requestedParticipants, selectedWeather, selectedGymTeam)
                    },
                    enabled = !state.isLoading && globalActiveTicket == null
                ) { Text("Crear sala") }
            },
            dismissButton = {
                TextButton(onClick = { showHostDialog = false }) { Text("Cancelar") }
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
            Text("En cola", color = RaidMuted, style = MaterialTheme.typography.labelSmall)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(counts.hostsWaiting.toString(), color = RaidGreen, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text("En cola", color = RaidMuted, style = MaterialTheme.typography.labelSmall)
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
                    Text("La sala está cerrada. Confirma cuando hayas terminado la incursión.", color = Color.White)
                    Button(
                        onClick = { ticket.sessionId?.let(viewModel::completeRaid) },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !state.isLoading && ticket.sessionId != null,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF278B5A)),
                        shape = RoundedCornerShape(10.dp)
                    ) { Text("Incursión completada") }
                }
                ticket.kind == "HOST" && ticket.sessionStatus == "COMPLETED" -> {
                    Text("Evalúa a los participantes de esta incursión.", color = RaidGreen, fontWeight = FontWeight.Bold)
                    ticket.participants.forEach { participant ->
                        HostParticipantEvaluationCard(ticket, participant, state, viewModel)
                    }
                }
                ticket.kind == "TRAINER" && ticket.sessionStatus == "CLOSED" -> {
                    Text("La sala se cerró. Espera a que el anfitrión confirme que la incursión se completó.", color = RaidMuted)
                }
                ticket.kind == "TRAINER" && ticket.sessionStatus == "COMPLETED" &&
                    !ticket.participantReviewSubmitted -> {
                    ParticipantHostReviewCard(ticket, state, viewModel)
                }
                ticket.status in setOf("WAITING", "PRIORITY") -> {
                    Text(
                        if (ticket.kind == "HOST") "Esperando entrenadores para crear tu sala."
                        else if (ticket.status == "PRIORITY") "Tienes prioridad para la próxima asignación."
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
                        Text("La posición se actualiza automáticamente cada 30 segundos.", color = RaidMuted, style = MaterialTheme.typography.labelSmall)
                    }
                    OutlinedButton(
                        onClick = { viewModel.leave(ticket.ticketId) },
                        enabled = !state.isLoading,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Cancelar solicitud") }
                }
                ticket.status == "ASSIGNED" && ticket.kind == "HOST" -> {
                    Text("Tu sala está abierta: ${ticket.participants.size} de ${ticket.requestedParticipants} entrenadores asignados.", color = RaidGreen, fontWeight = FontWeight.Bold)
                    Text("Clima: ${weatherLabel(ticket.weather)} · Gimnasio: ${gymTeamLabel(ticket.gymTeam)}", color = RaidMuted, style = MaterialTheme.typography.bodySmall)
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
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                "Código de Entrenador: ${host.trainerCode}",
                                color = RaidBlue,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            androidx.compose.material3.IconButton(
                                onClick = { clipboard.setText(AnnotatedString(host.trainerCode)) }
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.ContentCopy,
                                    contentDescription = "Copiar código de entrenador",
                                    tint = RaidBlue
                                )
                            }
                        }
                        Text("Clima: ${weatherLabel(ticket.weather)} · Gimnasio: ${gymTeamLabel(ticket.gymTeam)}", color = RaidMuted, style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text("Cargando los datos del anfitrión…", color = RaidMuted, style = MaterialTheme.typography.bodySmall)
                    }
                    if (ticket.confirmationStatus == "PENDING") {
                        ticket.confirmDeadline?.let { QueueCountdown(it, "Tiempo para confirmar amistad") }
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
                }
            }
        }
    }
}


private fun weatherLabel(value: String): String = when (value) {
    "SOLEADO" -> "Soleado"
    "PARCIAL_NUBLADO" -> "Parcialmente nublado"
    "NUBLADO" -> "Nublado"
    "LLUVIOSO" -> "Lluvioso"
    "VIENTO" -> "Viento"
    "NIEVE" -> "Nieve"
    "NIEBLA" -> "Niebla"
    else -> "Sin clima"
}

private fun gymTeamIcon(value: String): String = when (value) {
    "INSTINCT" -> "⚡"
    "VALOR" -> "🔥"
    "MYSTIC" -> "🦅"
    else -> "⚪"
}

private fun gymTeamLabel(value: String): String = when (value) {
    "INSTINCT" -> "Instinto"
    "VALOR" -> "Valor"
    "MYSTIC" -> "Sabiduría"
    else -> "Neutral"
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
private fun QueueCountdown(deadline: Long, label: String) {
    var now by remember(deadline) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(deadline) {
        while (now < deadline) {
            delay(1_000)
            now = System.currentTimeMillis()
        }
    }
    val seconds = ((deadline - now).coerceAtLeast(0L) + 999L) / 1_000L
    Text(
        "$label: ${seconds}s",
        color = if (seconds <= 10) Color(0xFFFFA36B) else RaidMuted,
        style = MaterialTheme.typography.bodySmall,
        fontWeight = FontWeight.Medium
    )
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
        "normal" to "⛅ Parcialmente nublado",
        "rock" to "⛅ Parcialmente nublado",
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
