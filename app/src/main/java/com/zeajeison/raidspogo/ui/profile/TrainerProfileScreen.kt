package com.zeajeison.raidspogo.ui.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel

private val ProfileBlue = Color(0xFF477DDB)
private val ProfileSurface = Color(0xFF1B2230)
private val ProfileSecondary = Color(0xFFADB8CA)

@Composable
fun TrainerProfileScreen(
    correo: String,
    onSignOut: () -> Unit,
    profileViewModel: TrainerProfileViewModel = viewModel()
) {
    val state by profileViewModel.uiState.collectAsState()
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "Tu perfil de entrenador",
            color = Color.White,
            fontSize = 25.sp,
            fontWeight = FontWeight.Bold
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = ProfileSurface),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Cuenta", color = ProfileSecondary)
                Text(correo.ifBlank { "Correo no disponible" }, color = Color.White)
                Text(
                    "Estos datos permitirán identificarte cuando solicites entrar a una incursión y ayudarán al anfitrión a invitarte.",
                    color = ProfileSecondary,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        Text(
            "Datos de Pokémon GO",
            color = Color.White,
            fontWeight = FontWeight.SemiBold,
            fontSize = 18.sp
        )
        OutlinedTextField(
            value = state.nickname,
            onValueChange = profileViewModel::onNicknameChanged,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Nickname del juego") },
            placeholder = { Text("Tu nombre en Pokémon GO") },
            supportingText = { Text("Obligatorio · Máximo 15 caracteres") },
            singleLine = true,
            enabled = !state.isLoading && !state.isSaving,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false
            )
        )
        OutlinedTextField(
            value = state.trainerCode,
            onValueChange = profileViewModel::onTrainerCodeChanged,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Código de Entrenador") },
            placeholder = { Text("0000 0000 0000") },
            supportingText = { Text("Obligatorio · ${state.trainerCode.length}/12 dígitos") },
            singleLine = true,
            enabled = !state.isLoading && !state.isSaving,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
        )
        if (state.isLoading) {
            CircularProgressIndicator(color = ProfileBlue)
            Text("Cargando tu perfil…", color = ProfileSecondary)
        }
        state.errorMessage?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        state.infoMessage?.let {
            Text(it, color = Color(0xFF77D6A3), style = MaterialTheme.typography.bodySmall)
        }
        Button(
            onClick = profileViewModel::saveProfile,
            modifier = Modifier.fillMaxWidth(),
            enabled = !state.isLoading && !state.isSaving,
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(containerColor = ProfileBlue)
        ) {
            if (state.isSaving) {
                CircularProgressIndicator(
                    modifier = Modifier.height(20.dp),
                    color = Color.White,
                    strokeWidth = 2.dp
                )
            } else {
                Text(if (state.isSaved) "Actualizar perfil" else "Guardar perfil")
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            "Asegúrate de escribir correctamente tu Nickname y Código de Entrenador. No realizamos verificación automática.",
            color = ProfileSecondary,
            style = MaterialTheme.typography.bodySmall
        )
        Button(
            onClick = onSignOut,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF9B3945))
        ) {
            Text("Cerrar sesión")
        }
    }
}
