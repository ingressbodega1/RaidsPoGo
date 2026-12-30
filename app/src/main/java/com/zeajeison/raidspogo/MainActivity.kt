package com.zeajeison.raidspogo

import android.os.Bundle
import android.util.Log
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.zeajeison.raidspogo.data.raids.RaidBoss
import com.zeajeison.raidspogo.data.raids.QueueRepository
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.tasks.await
import com.zeajeison.raidspogo.data.raids.QueueTopRaid
import com.zeajeison.raidspogo.ui.raids.QueueViewModel
import com.zeajeison.raidspogo.ui.raids.RaidCatalogViewModel
import com.zeajeison.raidspogo.ui.raids.loadPokemonImage
import com.zeajeison.raidspogo.ui.raids.pokemonNameSpanish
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
import androidx.compose.runtime.mutableStateOf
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
import com.zeajeison.raidspogo.ui.raids.RaidRoomsScreen

private val AzulRaids = Color(0xFF477DDB)
private val FondoRaids = Color(0xFF10141D)
private val SuperficieRaids = Color(0xFF1B2230)
private val TextoSecundario = Color(0xFFADB8CA)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel("raid_room_activity_v2", "Actividad de salas", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Avisos cuando un entrenador se une a una de tus salas."
                    setSound(
                        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                }
            )
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
        }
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

    LaunchedEffect(usuario?.uid) {
        if (usuario != null) {
            runCatching {
                val token = FirebaseMessaging.getInstance().token.await()
                val result = QueueRepository().registerPushToken(token)
                Log.i("RaidsPoGoPush", "Token FCM registrado en el servidor: ${result.status ?: "OK"}")
            }.onFailure { error ->
                Log.e("RaidsPoGoPush", "No se pudo registrar el token FCM en el servidor.", error)
            }
        }
    }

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
    var abrirCatalogoDirecto by remember { mutableStateOf(false) }
    var categoriaInicial by remember { mutableStateOf<String?>(null) }
    var jefeInicial by remember { mutableStateOf<String?>(null) }

    val queueViewModel: QueueViewModel = viewModel()
    val catalogViewModel: RaidCatalogViewModel = viewModel()
    val queueState by queueViewModel.uiState.collectAsState()
    val catalogState by catalogViewModel.uiState.collectAsState()

    DisposableEffect(queueViewModel) {
        queueViewModel.start()
        onDispose { queueViewModel.stop() }
    }

    val secciones = listOf("Inicio", "Incursiones", "Perfil")
    val iconos = listOf(
        Icons.Default.Home,
        Icons.Default.CalendarMonth,
        Icons.Default.Person
    )

    Scaffold(
        containerColor = FondoRaids,
        bottomBar = {
            NavigationBar(containerColor = SuperficieRaids) {
                secciones.forEachIndexed { indice, titulo ->
                    NavigationBarItem(
                        selected = seccionSeleccionada == indice,
                        onClick = {
                            seccionSeleccionada = indice
                            if (indice == 1) {
                                abrirCatalogoDirecto = false
                                categoriaInicial = null
                                jefeInicial = null
                            }
                        },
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
                    bosses = catalogState.bosses,
                    topRaids = queueState.topRaids,
                    onTopRaidSelected = { boss ->
                        categoriaInicial = boss.category
                        jefeInicial = boss.id
                        abrirCatalogoDirecto = true
                        seccionSeleccionada = 1
                    }
                )
                1 -> RaidRoomsScreen(
                    catalogViewModel = catalogViewModel,
                    queueViewModel = queueViewModel,
                    initialShowCatalog = abrirCatalogoDirecto,
                    initialCategory = categoriaInicial,
                    initialBossId = jefeInicial
                )
                else -> TrainerProfileScreen(correo, alCerrarSesion)
            }
        }
    }
}

@Composable
private fun PantallaInicioRaids(
    bosses: List<RaidBoss>,
    topRaids: List<QueueTopRaid>,
    onTopRaidSelected: (RaidBoss) -> Unit
) {
    val context = LocalContext.current
    val rankedBosses = topRaids.mapNotNull { item ->
        bosses.firstOrNull { it.id == item.bossId }?.let { boss -> boss to item.activeRoomsCount }
    }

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

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "Top 3 · Salas abiertas",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold
            )
            if (rankedBosses.isEmpty()) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = SuperficieRaids)
                ) {
                    Text(
                        "Todavía no hay salas abiertas para mostrar en el ranking.",
                        modifier = Modifier.padding(16.dp),
                        color = TextoSecundario,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    itemsIndexed(rankedBosses, key = { _, item -> item.first.id }) { index, item ->
                        val boss = item.first
                        val activeRoomsCount = item.second
                        val bitmap = remember(boss.id, boss.name, boss.isShadow, boss.isSuperMega) {
                            loadPokemonImage(context, boss)
                        }
                        Card(
                            modifier = Modifier
                                .size(width = 142.dp, height = 190.dp)
                                .clickable { onTopRaidSelected(boss) },
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = SuperficieRaids)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    when (index) {
                                        0 -> "🥇 1.º"
                                        1 -> "🥈 2.º"
                                        else -> "🥉 3.º"
                                    },
                                    color = TextoSecundario,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                if (bitmap != null) {
                                    Image(
                                        bitmap = bitmap.asImageBitmap(),
                                        contentDescription = pokemonNameSpanish(boss.name),
                                        modifier = Modifier.size(82.dp),
                                        contentScale = ContentScale.Fit
                                    )
                                }
                                Text(
                                    pokemonNameSpanish(boss.name),
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1
                                )
                                Text(
                                    "$activeRoomsCount salas abiertas",
                                    color = TextoSecundario,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }
                }
            }
        }

        Text(
            text = "Cómo funciona",
            color = Color.White,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold
        )
        FilaInformativa("1", "Selecciona un jefe de incursión.")
        FilaInformativa("2", "Únete a una sala o crea una.")
        FilaInformativa("3", "Confirma tu participación y evalúa la experiencia.")
        Spacer(modifier = Modifier.weight(1f))
        Text(
            text = "Versión ${com.zeajeison.raidspogo.BuildConfig.VERSION_NAME}",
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
