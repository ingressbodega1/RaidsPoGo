package com.zeajeison.raidspogo.ui.raids

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zeajeison.raidspogo.data.raids.CreateRaidRoomRequest
import com.zeajeison.raidspogo.data.raids.RaidRoom
import com.zeajeison.raidspogo.data.raids.RaidRoomRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class RaidRoomsUiState(
    val rooms: List<RaidRoom> = emptyList(),
    val isLoading: Boolean = true,
    val isCreating: Boolean = false,
    val errorMessage: String? = null,
    val infoMessage: String? = null
)

class RaidRoomsViewModel(
    private val repository: RaidRoomRepository = RaidRoomRepository()
) : ViewModel() {
    private val _uiState = MutableStateFlow(RaidRoomsUiState())
    val uiState: StateFlow<RaidRoomsUiState> = _uiState.asStateFlow()

    private val listener = repository.listenToRecentRooms(
        onRoomsChanged = { rooms ->
            _uiState.value = _uiState.value.copy(
                rooms = rooms,
                isLoading = false,
                errorMessage = null
            )
        },
        onError = { error ->
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                errorMessage = error.message ?: "No se pudieron consultar las incursiones."
            )
        }
    )

    fun createRoom(request: CreateRaidRoomRequest) {
        if (_uiState.value.isCreating) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isCreating = true,
                errorMessage = null,
                infoMessage = null
            )
            try {
                repository.createRoom(request)
                _uiState.value = _uiState.value.copy(
                    isCreating = false,
                    infoMessage = "Sala creada correctamente. Ya aparece en las incursiones disponibles."
                )
            } catch (error: Exception) {
                _uiState.value = _uiState.value.copy(
                    isCreating = false,
                    errorMessage = error.message ?: "No se pudo crear la sala."
                )
            }
        }
    }

    fun clearMessages() {
        _uiState.value = _uiState.value.copy(errorMessage = null, infoMessage = null)
    }

    override fun onCleared() {
        listener.remove()
        super.onCleared()
    }
}
