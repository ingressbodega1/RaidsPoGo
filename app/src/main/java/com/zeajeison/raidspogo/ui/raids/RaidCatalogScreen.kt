package com.zeajeison.raidspogo.ui.raids

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.TextButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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

private val RaidBlue = Color(0xFF477DDB)
private val RaidSurface = Color(0xFF1B2230)
private val RaidMuted = Color(0xFFADB8CA)
private val RaidGreen = Color(0xFF77D6A3)

@Composable
fun RaidCatalogScreen(
    catalogViewModel: RaidCatalogViewModel = viewModel()
) {
    val state by catalogViewModel.uiState.collectAsState()
    val catalogUpdatedAt = state.updatedAt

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
