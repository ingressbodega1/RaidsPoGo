package com.zeajeison.raidspogo.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseUser
import com.zeajeison.raidspogo.data.auth.AuthRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class AuthUiState(
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val infoMessage: String? = null
)

class AuthViewModel(
    private val repository: AuthRepository = AuthRepository()
) : ViewModel() {

    private val _user = MutableStateFlow(repository.currentUser)
    val user: StateFlow<FirebaseUser?> = _user.asStateFlow()

    private val _uiState = MutableStateFlow(AuthUiState())
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    private val authStateListener = FirebaseAuth.AuthStateListener { auth ->
        _user.value = auth.currentUser
        if (auth.currentUser != null) {
            _uiState.value = AuthUiState()
        }
    }

    init {
        repository.addAuthStateListener(authStateListener)
    }

    fun signIn(email: String, password: String) {
        if (!validate(email, password)) return
        executeAuth {
            repository.signIn(email, password)
            _uiState.value = AuthUiState(infoMessage = "Sesión iniciada correctamente.")
        }
    }

    fun register(email: String, password: String, confirmPassword: String) {
        if (email.isBlank() || !email.trim().contains("@")) {
            setError("Escribe un correo electrónico válido.")
            return
        }
        if (password.length < 6) {
            setError("La contraseña debe tener al menos 6 caracteres.")
            return
        }
        if (password != confirmPassword) {
            setError("Las contraseñas no coinciden.")
            return
        }
        executeAuth {
            repository.register(email, password)
            _uiState.value = AuthUiState(infoMessage = "Cuenta creada correctamente.")
        }
    }

    fun sendPasswordReset(email: String) {
        if (email.isBlank() || !email.trim().contains("@")) {
            setError("Escribe el correo de tu cuenta para recuperar la contraseña.")
            return
        }
        executeAuth {
            repository.sendPasswordReset(email)
            _uiState.value = AuthUiState(
                infoMessage = "Si el correo está registrado, recibirás instrucciones para restablecer la contraseña."
            )
        }
    }

    fun signOut() {
        repository.signOut()
        _uiState.value = AuthUiState()
    }

    fun clearMessages() {
        _uiState.value = _uiState.value.copy(errorMessage = null, infoMessage = null)
    }

    private fun validate(email: String, password: String): Boolean {
        if (email.isBlank() || !email.trim().contains("@")) {
            setError("Escribe un correo electrónico válido.")
            return false
        }
        if (password.isBlank()) {
            setError("Escribe tu contraseña.")
            return false
        }
        return true
    }

    private fun executeAuth(action: suspend () -> Unit) {
        if (_uiState.value.isLoading) return
        viewModelScope.launch {
            _uiState.value = AuthUiState(isLoading = true)
            try {
                action()
            } catch (error: Exception) {
                _uiState.value = AuthUiState(errorMessage = error.toUserMessage())
            }
        }
    }

    private fun setError(message: String) {
        _uiState.value = AuthUiState(errorMessage = message)
    }

    private fun Exception.toUserMessage(): String {
        val code = (this as? FirebaseAuthException)?.errorCode.orEmpty()
        return when (code) {
            "ERROR_INVALID_EMAIL" -> "El formato del correo electrónico no es válido."
            "ERROR_USER_NOT_FOUND", "ERROR_WRONG_PASSWORD", "ERROR_INVALID_CREDENTIAL" ->
                "Correo o contraseña incorrectos."
            "ERROR_EMAIL_ALREADY_IN_USE" -> "Este correo ya tiene una cuenta. Inicia sesión."
            "ERROR_WEAK_PASSWORD" -> "La contraseña es demasiado débil. Usa al menos 6 caracteres."
            "ERROR_TOO_MANY_REQUESTS" -> "Demasiados intentos. Espera un momento e inténtalo de nuevo."
            "ERROR_NETWORK_REQUEST_FAILED" -> "No se pudo conectar. Comprueba tu conexión a Internet."
            else -> "No se pudo completar la operación. Comprueba los datos e inténtalo de nuevo."
        }
    }

    override fun onCleared() {
        repository.removeAuthStateListener(authStateListener)
        super.onCleared()
    }
}
