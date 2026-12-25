package com.zeajeison.raidspogo.ui.raids

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zeajeison.raidspogo.data.raids.QueueActionResult
import com.zeajeison.raidspogo.data.raids.QueueBossCount
import com.zeajeison.raidspogo.data.raids.QueueRepository
import com.zeajeison.raidspogo.data.raids.QueueSocketEvent
import com.zeajeison.raidspogo.data.raids.QueueTicket
import com.zeajeison.raidspogo.data.raids.QueueUserStatus
import com.zeajeison.raidspogo.data.profile.TrainerProfile
import com.zeajeison.raidspogo.data.profile.TrainerProfileRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.WebSocket
import kotlinx.coroutines.flow.asStateFlow

data class QueueUiState(
    val counts: Map<String, QueueBossCount> = emptyMap(),
    val tickets: List<QueueTicket> = emptyList(),
    val profiles: Map<String, TrainerProfile> = emptyMap(),
    val isConnected: Boolean = false,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val infoMessage: String? = null
) {
    fun countFor(bossId: String): QueueBossCount =
        counts[bossId] ?: QueueBossCount(bossId, 0, 0)

    fun activeTicketFor(bossId: String): QueueTicket? =
        tickets.firstOrNull {
            it.bossId == bossId &&
                it.status in setOf("WAITING", "PRIORITY", "ASSIGNED")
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
    private var disposed = false
    private var started = false
    private var connectionGeneration = 0
    private val profileRepository = TrainerProfileRepository()
    private val requestedProfileUids = mutableSetOf<String>()

    fun start() {
        if (disposed || started) return
        started = true
        connectSocket()
    }

    fun stop() {
        if (!started) return
        started = false
        connectionGeneration++
        connectJob?.cancel()
        reconnectJob?.cancel()
        repository.disconnect(socket)
        socket = null
        _uiState.value = _uiState.value.copy(isConnected = false)
    }

    fun join(bossId: String) {
        performAction("Te añadimos a la cola de entrenadores.") {
            repository.join(bossId)
        }
    }

    fun host(bossId: String, requiredParticipants: Int) {
        performAction("Tu solicitud para crear sala quedó registrada.") {
            repository.host(bossId, requiredParticipants)
        }
    }

    fun confirmFriendRequest(ticketId: String) {
        performAction("Confirmaste que enviaste la solicitud de amistad.") {
            repository.confirmFriendRequest(ticketId)
        }
    }

    fun invitationSent(sessionId: String) {
        performAction("La sesión se cerró correctamente.") {
            repository.invitationSent(sessionId)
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
        successMessage: String,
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
                    errorMessage = error.message ?: "No fue posible completar la operación."
                )
            }
        }
    }

    private fun connectSocket() {
        if (disposed || !started || connectJob?.isActive == true) return
        val generation = ++connectionGeneration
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
                    errorMessage = error.message ?: "No fue posible autenticar la conexión de colas."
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
                    if (!event.connected) scheduleReconnect()
                }
                is QueueSocketEvent.Snapshot -> {
                    _uiState.value = _uiState.value.copy(
                        counts = event.counts.associateBy { it.bossId },
                        errorMessage = null
                    )
                }
                is QueueSocketEvent.CountUpdate -> {
                    val updated = _uiState.value.counts.toMutableMap()
                    updated[event.count.bossId] = event.count
                    _uiState.value = _uiState.value.copy(counts = updated)
                }
                is QueueSocketEvent.UserStatus -> applyUserStatus(event.status)
                is QueueSocketEvent.Failure -> {
                    _uiState.value = _uiState.value.copy(errorMessage = event.message)
                }
            }
        }
    }

    private fun applyUserStatus(status: QueueUserStatus) {
        _uiState.value = _uiState.value.copy(tickets = status.tickets)
        val assignedUids = status.tickets
            .filter { it.status == "ASSIGNED" }
            .flatMap { ticket ->
                if (ticket.kind == "HOST") ticket.participants.map { it.uid }
                else listOfNotNull(ticket.hostUid)
            }
            .distinct()
            .filter { it !in requestedProfileUids }
        if (assignedUids.isNotEmpty()) {
            requestedProfileUids.addAll(assignedUids)
            viewModelScope.launch {
                runCatching { profileRepository.loadProfiles(assignedUids) }
                    .onSuccess { loaded ->
                        _uiState.value = _uiState.value.copy(
                            profiles = _uiState.value.profiles + loaded
                        )
                    }
                    .onFailure {
                        requestedProfileUids.removeAll(assignedUids.toSet())
                    }
            }
        }
    }

    private fun scheduleReconnect() {
        if (disposed || !started || reconnectJob?.isActive == true) return
        reconnectJob = viewModelScope.launch {
            delay(5_000)
            if (!disposed && started && !_uiState.value.isConnected) connectSocket()
        }
    }

    private suspend fun refreshMyStatus() {
        runCatching { repository.myStatus() }
            .onSuccess(::applyUserStatus)
            .onFailure { error ->
                _uiState.value = _uiState.value.copy(
                    errorMessage = error.message ?: "No fue posible actualizar tu estado en la cola."
                )
            }
    }

    override fun onCleared() {
        disposed = true
        started = false
        connectionGeneration++
        connectJob?.cancel()
        reconnectJob?.cancel()
        repository.disconnect(socket)
        socket = null
        super.onCleared()
    }
}
