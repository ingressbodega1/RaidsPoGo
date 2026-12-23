package com.zeajeison.raidspogo

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zeajeison.raidspogo.ui.auth.AuthScreen
import com.zeajeison.raidspogo.ui.auth.AuthViewModel
import com.zeajeison.raidspogo.ui.profile.TrainerProfileScreen

private val AzulRaids = Color(0xFF477DDB)
private val FondoRaids = Color(0xFF10141D)
private val SuperficieRaids = Color(0xFF1B2230)
private val TextoSecundario = Color(0xFFADB8CA)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            TemaRaidsPoGo {
                AplicacionRaidsPoGo()
            }
        }
    }
}

@Composable
private fun TemaRaidsPoGo(contenido: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = AzulRaids,
            background = FondoRaids,
            surface = SuperficieRaids,
            onBackground = Color.White,
            onSurface = Color.White
        ),
        content = contenido
    )
}

@Composable
private fun AplicacionRaidsPoGo() {
    val authViewModel: AuthViewModel = viewModel()
    val usuario by authViewModel.user.collectAsState()

    if (usuario == null) {
        AuthScreen(authViewModel)
    } else {
        PantallaPrincipal(
            correo = usuario?.email.orEmpty(),
            alCerrarSesion = authViewModel::signOut
        )
    }
}

@Composable
private fun PantallaPrincipal(
    correo: String,
    alCerrarSesion: () -> Unit
) {
    var seccionSeleccionada by remember { mutableIntStateOf(0) }

    val secciones = listOf("Inicio", "Incursiones", "Colas", "Perfil")
    val iconos = listOf(
        Icons.Default.Home,
        Icons.Default.CalendarMonth,
        Icons.Default.Groups,
        Icons.Default.Person
    )

    Scaffold(
        containerColor = FondoRaids,
        bottomBar = {
            NavigationBar(containerColor = SuperficieRaids) {
                secciones.forEachIndexed { indice, titulo ->
                    NavigationBarItem(
                        selected = seccionSeleccionada == indice,
                        onClick = { seccionSeleccionada = indice },
                        icon = {
                            androidx.compose.material3.Icon(
                                iconos[indice],
                                contentDescription = titulo
                            )
                        },
                        label = { Text(titulo) }
                    )
                }
            }
        }
    ) { espacio ->
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(espacio),
            color = FondoRaids
        ) {
            when (seccionSeleccionada) {
                0 -> PantallaInicioRaids(
                    alCrearIncursion = { seccionSeleccionada = 1 },
                    alVerColas = { seccionSeleccionada = 2 }
                )
                1 -> PantallaSeccion(
                    titulo = "Incursiones",
                    descripcion = "Aquí podrás explorar incursiones disponibles y crear una sala como anfitrión.",
                    detalle = "Próximo módulo: creación y búsqueda de salas."
                )
                2 -> PantallaSeccion(
                    titulo = "Colas de espera",
                    descripcion = "Consulta tu posición como entrenador remoto o administra las solicitudes de tu sala.",
                    detalle = "Próximo módulo: asignación automática de plazas."
                )
                else -> TrainerProfileScreen(correo, alCerrarSesion)
            }
        }
    }
}

@Composable
private fun PantallaInicioRaids(
    alCrearIncursion: () -> Unit,
    alVerColas: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "RAIDS PoGo",
                color = AzulRaids,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 2.sp
            )
            Text(
                text = "¡Prepárate para la incursión!",
                color = Color.White,
                fontSize = 25.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Organiza salas y únete a otros entrenadores.",
                color = TextoSecundario,
                style = MaterialTheme.typography.bodyMedium
            )
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = SuperficieRaids)
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "¿Qué quieres hacer?",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Button(
                    onClick = alCrearIncursion,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = AzulRaids),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Crear una incursión")
                }
                Button(
                    onClick = alVerColas,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF303B50),
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Ver colas de espera")
                }
            }
        }

        Text(
            text = "Cómo funciona",
            color = Color.White,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold
        )
        FilaInformativa("1", "Crea una sala o busca una incursión.")
        FilaInformativa("2", "Organiza las solicitudes en una cola ordenada.")
        FilaInformativa("3", "Recibe tu turno y confirma tu participación.")
        Spacer(modifier = Modifier.weight(1f))
        Text(
            text = "Versión 1.0.0 · Autenticación Firebase",
            color = TextoSecundario,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )
    }
}

@Composable
private fun FilaInformativa(numero: String, texto: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(SuperficieRaids, RoundedCornerShape(14.dp))
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            modifier = Modifier.size(32.dp),
            shape = RoundedCornerShape(10.dp),
            color = AzulRaids
        ) {
            androidx.compose.foundation.layout.Box(
                contentAlignment = Alignment.Center
            ) {
                Text(numero, color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
        Text(texto, color = Color.White, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun PantallaSeccion(
    titulo: String,
    descripcion: String,
    detalle: String
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = titulo,
            color = Color.White,
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = descripcion,
            color = TextoSecundario,
            style = MaterialTheme.typography.bodyLarge
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = SuperficieRaids),
            shape = RoundedCornerShape(16.dp)
        ) {
            Text(
                text = detalle,
                modifier = Modifier.padding(18.dp),
                color = TextoSecundario,
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

@Composable
private fun PantallaPerfil(
    correo: String,
    alCerrarSesion: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "Tu perfil",
            color = Color.White,
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = SuperficieRaids),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Cuenta Firebase", color = TextoSecundario)
                Text(correo.ifBlank { "Correo no disponible" }, color = Color.White)
                Text(
                    "El perfil de entrenador y la verificación se habilitarán en el siguiente módulo.",
                    color = TextoSecundario,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        Button(
            onClick = alCerrarSesion,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF9B3945))
        ) {
            Text("Cerrar sesión")
        }
    }
}
