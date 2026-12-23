package com.zeajeison.raidspogo.ui.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel

private val AzulAuth = Color(0xFF477DDB)
private val FondoAuth = Color(0xFF10141D)
private val TextoAuth = Color(0xFFADB8CA)

@Composable
fun AuthScreen(
    authViewModel: AuthViewModel = viewModel()
) {
    val state by authViewModel.uiState.collectAsState()
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var confirmPassword by rememberSaveable { mutableStateOf("") }
    var isRegister by rememberSaveable { mutableStateOf(false) }
    var isResetMode by rememberSaveable { mutableStateOf(false) }

    Surface(modifier = Modifier.fillMaxSize(), color = FondoAuth) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = "RAIDS PoGo",
                color = AzulAuth,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = when {
                    isResetMode -> "Recuperar contraseña"
                    isRegister -> "Crear cuenta"
                    else -> "Iniciar sesión"
                },
                color = Color.White,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = when {
                    isResetMode -> "Te enviaremos un enlace para restablecerla."
                    isRegister -> "Regístrate para organizar y unirte a incursiones."
                    else -> "Accede a tus salas y colas de incursiones."
                },
                color = TextoAuth,
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(28.dp))

            OutlinedTextField(
                value = email,
                onValueChange = { email = it; authViewModel.clearMessages() },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Correo electrónico") },
                singleLine = true,
                enabled = !state.isLoading
            )
            if (!isResetMode) {
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it; authViewModel.clearMessages() },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Contraseña") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    enabled = !state.isLoading
                )
            }
            if (isRegister && !isResetMode) {
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = confirmPassword,
                    onValueChange = { confirmPassword = it; authViewModel.clearMessages() },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Confirmar contraseña") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    enabled = !state.isLoading
                )
            }

            state.errorMessage?.let {
                Spacer(Modifier.height(12.dp))
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            state.infoMessage?.let {
                Spacer(Modifier.height(12.dp))
                Text(it, color = Color(0xFF77D6A3), style = MaterialTheme.typography.bodySmall)
            }

            Spacer(Modifier.height(20.dp))
            Button(
                onClick = {
                    when {
                        isResetMode -> authViewModel.sendPasswordReset(email)
                        isRegister -> authViewModel.register(email, password, confirmPassword)
                        else -> authViewModel.signIn(email, password)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !state.isLoading,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AzulAuth)
            ) {
                if (state.isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.height(20.dp),
                        color = Color.White,
                        strokeWidth = 2.dp
                    )
                } else {
                    Text(
                        when {
                            isResetMode -> "Enviar enlace"
                            isRegister -> "Crear cuenta"
                            else -> "Entrar"
                        }
                    )
                }
            }

            if (!isResetMode && !isRegister) {
                TextButton(
                    onClick = { authViewModel.clearMessages(); isResetMode = true },
                    enabled = !state.isLoading
                ) { Text("¿Olvidaste tu contraseña?") }
            }

            TextButton(
                onClick = {
                    authViewModel.clearMessages()
                    isResetMode = false
                    isRegister = !isRegister
                },
                enabled = !state.isLoading
            ) {
                Text(
                    if (isRegister || isResetMode) "Volver a iniciar sesión"
                    else "¿No tienes cuenta? Regístrate"
                )
            }
            TextButton(
                onClick = {
                    authViewModel.clearMessages()
                    isResetMode = false
                    isRegister = false
                },
                enabled = !state.isLoading
            ) { Text("Volver al acceso") }
        }
    }
}
