package com.zeajeison.raidspogo.ui.raids

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zeajeison.raidspogo.data.raids.QueueActionResult
import com.zeajeison.raidspogo.data.raids.QueueBossCount
import com.zeajeison.raidspogo.data.raids.QueueRepository
import com.zeajeison.raidspogo.data.raids.QueueSocketEvent
import com.zeajeison.raidspogo.data.raids.QueueTicket
import com.zeajeison.raidspogo.data.raids.QueueTopRaid
import com.zeajeison.raidspogo.data.raids.QueueUserStatus
import com.zeajeison.raidspogo.data.profile.TrainerProfile
import com.zeajeison.raidspogo.data.profile.TrainerProfileRepository
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.WebSocket
import kotlinx.coroutines.flow.asStateFlow

data class QueueUiState(
    val counts: Map<String, QueueBossCount> = emptyMap(),
    val topRaids: List<QueueTopRaid> = emptyList(),
    val tickets: List<QueueTicket> = emptyList(),
    val profiles: Map<String, TrainerProfile> = emptyMap(),
    val isConnected: Boolean = false,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val infoMessage: String? = null
) {
    fun countFor(bossId: String): QueueBossCount =
        counts[bossId] ?: QueueBossCount(bossId, 0, 0)

    fun globalActiveTicket(): QueueTicket? =
        tickets.firstOrNull { ticket ->
            ticket.status in setOf("WAITING", "PRIORITY", "ASSIGNED", "CLOSED") ||
                (ticket.sessionStatus == "COMPLETED" && (
                    (ticket.kind == "HOST" && ticket.participants.any { it.hostEvaluation == null }) ||
                        (ticket.kind == "TRAINER" && !ticket.participantReviewSubmitted)
                    ))
        }

    fun activeTicketFor(bossId: String): QueueTicket? =
        globalActiveTicket()?.takeIf { it.bossId == bossId }

    fun pendingSessionTicketFor(bossId: String): QueueTicket? =
        tickets.firstOrNull {
            it.bossId == bossId &&
                it.sessionStatus in setOf("CLOSED", "COMPLETED") &&
                (
                    (it.kind == "HOST" &&
                        (it.sessionStatus == "CLOSED" || it.participants.any { member -> member.hostEvaluation == null })) ||
                    (it.kind == "TRAINER" &&
                        (it.sessionStatus == "CLOSED" || !it.participantReviewSubmitted))
                )
        }
}

class QueueViewModel(
    private val repository: QueueRepository = QueueRepository()
) : ViewModel() {
    private val _uiState = kotlinx.coroutines.flow.MutableStateFlow(QueueUiState())
    val uiState = _uiState.asStateFlow()

    private var socket: WebSocket? = null
    private var connectJob: Job? = null
    private var reconnectJob: Job? = null
    private var statusRefreshJob: Job? = null
    private var disposed = false
    private var started = false
    private var connectionGeneration = 0
    private var reconnectAttempts = 0
    private val profileRepository = TrainerProfileRepository()
    private val profileListeners = mutableMapOf<String, ListenerRegistration>()

    fun start() {
        if (disposed || started) return
        started = true
        connectSocket()
        refreshSnapshot()
        statusRefreshJob?.cancel()
        statusRefreshJob = viewModelScope.launch {
            refreshMyStatus()
            while (started && !disposed) {
                delay(30_000)
                if (started && !disposed) refreshMyStatus()
            }
        }
    }

    fun refreshSnapshot() {
        viewModelScope.launch {
            runCatching { repository.getSnapshot() }
                .onSuccess { snapshot ->
                    _uiState.value = _uiState.value.copy(
                        counts = snapshot.counts.associateBy { it.bossId },
                        topRaids = snapshot.topRaids
                    )
                }
                .onFailure { error ->
                    _uiState.value = _uiState.value.copy(
                        errorMessage = if (isTechnicalNetworkError(error.message.orEmpty())) null
                        else error.message ?: "No fue posible actualizar las estadísticas."
                    )
                }
        }
    }

    fun stop() {
        if (!started) return
        started = false
        connectionGeneration++
        connectJob?.cancel()
        reconnectJob?.cancel()
        statusRefreshJob?.cancel()
        statusRefreshJob = null
        repository.disconnect(socket)
        socket = null
        removeProfileListeners()
        _uiState.value = _uiState.value.copy(isConnected = false)
    }

    fun join(bossId: String) {
        performAction("Te añadimos a la cola de entrenadores.") {
            repository.join(bossId)
        }
    }

    fun host(
        bossId: String,
        requiredParticipants: Int,
        weather: String,
        gymTeam: String,
        locationLatitude: Double? = null,
        locationLongitude: Double? = null,
        locationCity: String? = null,
        locationCountry: String? = null
    ) {
        performAction(null) {
            repository.host(
                bossId, requiredParticipants, weather, gymTeam,
                locationLatitude, locationLongitude, locationCity, locationCountry
            )
        }
    }

    fun cancelRoom(sessionId: String) {
        performAction("Cancelaste la sala. Los participantes conservaron su posición en la cola.") {
            repository.cancelRoom(sessionId)
        }
    }

    fun confirmFriendRequest(ticketId: String) {
        performAction("Confirmaste que enviaste la solicitud de amistad.") {
            repository.confirmFriendRequest(ticketId)
        }
    }

    fun invitationSent(sessionId: String) {
        performAction("Invitación enviada. La incursión se marcará como completada automáticamente en 5 minutos.") {
            repository.invitationSent(sessionId)
        }
    }

    fun completeRaid(sessionId: String) {
        performAction("Incursión completada. Evalúa a los participantes.") {
            repository.completeRaid(sessionId)
        }
    }

    fun evaluateParticipant(
        sessionId: String,
        participantUid: String,
        participated: Boolean,
        reason: String?
    ) {
        performAction("Evaluación del participante guardada.") {
            repository.evaluateParticipant(sessionId, participantUid, participated, reason)
        }
    }

    fun evaluateHost(
        sessionId: String,
        entered: Boolean,
        reason: String?,
        rating: Int
    ) {
        performAction("Tu evaluación del anfitrión fue guardada.") {
            repository.evaluateHost(sessionId, entered, reason, rating)
        }
    }

    fun leave(ticketId: String) {
        performAction("Cancelaste tu solicitud.") {
            repository.leave(ticketId)
        }
    }

    fun clearMessages() {
        _uiState.value = _uiState.value.copy(errorMessage = null, infoMessage = null)
    }

    private fun performAction(
        successMessage: String?,
        action: suspend () -> QueueActionResult
    ) {
        if (_uiState.value.isLoading) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isLoading = true,
                errorMessage = null,
                infoMessage = null
            )
            try {
                action()
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    infoMessage = successMessage
                )
                refreshMyStatus()
            } catch (error: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = if (isTechnicalNetworkError(error.message.orEmpty())) null
                    else error.message ?: "No fue posible completar la operación."
                )
            }
        }
    }

    private fun connectSocket() {
        if (disposed || !started || connectJob?.isActive == true) return
        val generation = ++connectionGeneration
        repository.disconnect(socket)
        socket = null
        connectJob = viewModelScope.launch {
            try {
                val token = repository.firebaseToken()
                if (!started || generation != connectionGeneration) return@launch
                socket = repository.connect(token) { event ->
                    if (generation == connectionGeneration) onSocketEvent(event)
                }
            } catch (error: Exception) {
                _uiState.value = _uiState.value.copy(
                    isConnected = false,
                    errorMessage = null
                )
                scheduleReconnect()
            }
        }
    }

    private fun onSocketEvent(event: QueueSocketEvent) {
        viewModelScope.launch {
            when (event) {
                is QueueSocketEvent.Connection -> {
                    _uiState.value = _uiState.value.copy(isConnected = event.connected)
                    if (event.connected) reconnectAttempts = 0 else scheduleReconnect()
                }
                is QueueSocketEvent.Snapshot -> {
                    _uiState.value = _uiState.value.copy(
                        counts = event.counts.associateBy { it.bossId },
                        topRaids = event.topRaids,
                        errorMessage = null
                    )
                }
                is QueueSocketEvent.TopRaidsUpdate -> {
                    _uiState.value = _uiState.value.copy(topRaids = event.topRaids)
                }
                is QueueSocketEvent.CountUpdate -> {
                    val updated = _uiState.value.counts.toMutableMap()
                    updated[event.count.bossId] = event.count
                    _uiState.value = _uiState.value.copy(counts = updated)
                }
                is QueueSocketEvent.UserStatus -> applyUserStatus(event.status)
                is QueueSocketEvent.Failure -> {
                    if (!isTechnicalNetworkError(event.message)) {
                        _uiState.value = _uiState.value.copy(errorMessage = event.message)
                    }
                }
            }
        }
    }

    private fun applyUserStatus(status: QueueUserStatus) {
        _uiState.value = _uiState.value.copy(tickets = status.tickets)
        val assignedUids = status.tickets
            .filter { it.sessionId != null }
            .flatMap { ticket ->
                if (ticket.kind == "HOST") ticket.participants.map { it.uid }
                else listOfNotNull(ticket.hostUid)
            }
            .filter { it.isNotBlank() }
            .toSet()

        syncProfileListeners(assignedUids)
    }

    private fun syncProfileListeners(assignedUids: Set<String>) {
        val noLongerAssigned = profileListeners.keys - assignedUids
        noLongerAssigned.forEach { uid ->
            profileListeners.remove(uid)?.remove()
            val updatedProfiles = _uiState.value.profiles.toMutableMap()
            updatedProfiles.remove(uid)
            _uiState.value = _uiState.value.copy(profiles = updatedProfiles)
        }

        val newAssignments = assignedUids - profileListeners.keys
        newAssignments.forEach { uid ->
            profileListeners[uid] = profileRepository.listenToProfile(uid) { profile ->
                val updatedProfiles = _uiState.value.profiles.toMutableMap()
                if (profile == null) {
                    updatedProfiles.remove(uid)
                } else {
                    updatedProfiles[uid] = profile
                }
                _uiState.value = _uiState.value.copy(profiles = updatedProfiles)
            }
        }
    }

    private fun removeProfileListeners() {
        profileListeners.values.forEach { it.remove() }
        profileListeners.clear()
    }

    private fun isTechnicalNetworkError(message: String): Boolean {
        val value = message.lowercase()
        return listOf(
            "unable to resolve host",
            "no address associated with hostname",
            "failed to connect",
            "connection refused",
            "connection reset",
            "network is unreachable",
            "sockettimeout",
            "socket time out",
            "unexpected end of stream",
            "software caused connection abort",
            "connection abort"
        ).any(value::contains)
    }

    private fun scheduleReconnect() {
        if (disposed || !started || reconnectJob?.isActive == true) return
        reconnectAttempts = (reconnectAttempts + 1).coerceAtMost(6)
        val waitSeconds = (5L shl (reconnectAttempts - 1)).coerceAtMost(120L)
        reconnectJob = viewModelScope.launch {
            delay(waitSeconds * 1_000L)
            reconnectJob = null
            if (!disposed && started && !_uiState.value.isConnected) connectSocket()
        }
    }

    private suspend fun refreshMyStatus() {
        runCatching { repository.myStatus() }
            .onSuccess(::applyUserStatus)
            .onFailure { error ->
                _uiState.value = _uiState.value.copy(
                    errorMessage = error.message?.takeUnless(::isTechnicalNetworkError)
                )
            }
    }

    override fun onCleared() {
        disposed = true
        started = false
        connectionGeneration++
        connectJob?.cancel()
        reconnectJob?.cancel()
        statusRefreshJob?.cancel()
        repository.disconnect(socket)
        socket = null
        removeProfileListeners()
        super.onCleared()
    }
}
