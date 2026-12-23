package com.zeajeison.raidspogo.ui.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zeajeison.raidspogo.data.profile.TrainerProfileRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class TrainerProfileUiState(
    val nickname: String = "",
    val trainerCode: String = "",
    val isLoading: Boolean = true,
    val isSaving: Boolean = false,
    val isSaved: Boolean = false,
    val errorMessage: String? = null,
    val infoMessage: String? = null
)

class TrainerProfileViewModel(
    private val repository: TrainerProfileRepository = TrainerProfileRepository()
) : ViewModel() {
    private val _uiState = MutableStateFlow(TrainerProfileUiState())
    val uiState: StateFlow<TrainerProfileUiState> = _uiState.asStateFlow()

    init {
        loadProfile()
    }

    fun onNicknameChanged(value: String) {
        _uiState.value = _uiState.value.copy(
            nickname = value.take(15),
            isSaved = false,
            errorMessage = null,
            infoMessage = null
        )
    }

    fun onTrainerCodeChanged(value: String) {
        _uiState.value = _uiState.value.copy(
            trainerCode = value.filter { it in '0'..'9' }.take(12),
            isSaved = false,
            errorMessage = null,
            infoMessage = null
        )
    }

    fun saveProfile() {
        val current = _uiState.value
        val nickname = current.nickname.trim()
        val trainerCode = current.trainerCode
        if (nickname.isBlank()) {
            setError("Ingresa tu Nickname de Pokémon GO.")
            return
        }
        if (trainerCode.length != 12) {
            setError("El Código de Entrenador debe contener exactamente 12 dígitos.")
            return
        }
        if (current.isSaving) return

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isSaving = true,
                errorMessage = null,
                infoMessage = null
            )
            try {
                repository.saveProfile(nickname, trainerCode)
                _uiState.value = _uiState.value.copy(
                    nickname = nickname,
                    isSaving = false,
                    isSaved = true,
                    infoMessage = "Perfil de entrenador guardado correctamente."
                )
            } catch (error: Exception) {
                _uiState.value = _uiState.value.copy(
                    isSaving = false,
                    errorMessage = error.message
                        ?: "No se pudo guardar el perfil. Comprueba tu conexión."
                )
            }
        }
    }

    private fun loadProfile() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, errorMessage = null)
            try {
                val profile = repository.loadProfile()
                _uiState.value = _uiState.value.copy(
                    nickname = profile.nickname,
                    trainerCode = profile.trainerCode,
                    isLoading = false
                )
            } catch (error: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = error.message
                        ?: "No se pudo cargar el perfil. Inténtalo de nuevo."
                )
            }
        }
    }

    private fun setError(message: String) {
        _uiState.value = _uiState.value.copy(errorMessage = message, infoMessage = null)
    }
}
