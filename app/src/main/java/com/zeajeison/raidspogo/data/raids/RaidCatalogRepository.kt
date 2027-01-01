package com.zeajeison.raidspogo.data.raids

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.util.Locale
import kotlin.math.floor
import kotlin.math.sqrt

data class RaidBoss(
    val id: String,
    val name: String,
    val category: String,
    val types: List<String>,
    val normalMinCp: Int?,
    val normalMaxCp: Int?,
    val boostedMinCp: Int?,
    val boostedMaxCp: Int?,
    val shinyAvailable: Boolean,
    val isShadow: Boolean,
    val isSuperMega: Boolean = false,
    val eventTitle: String? = null,
    val eventStart: String? = null,
    val eventEnd: String? = null,
    val raidKind: String = "RAID",
    val sourceTier: String? = null
) {
    val maxAdditionalParticipants: Int
        get() = when (raidKind) {
            "DYNAMAX" -> 3
            "GIGANTAMAX" -> 20
            else -> 10
        }
}

data class RaidCatalog(
    val bosses: List<RaidBoss>,
    val updatedAt: String?,
    val dataChanged: Boolean = false,
    val source: String = "Pokebattler"
)

private data class PokemonCombatData(
    val types: List<String>,
    val attack: Double?,
    val defense: Double?,
    val stamina: Double?
) {
    val hasStats: Boolean
        get() = attack != null && defense != null && stamina != null
}

/**
 * Orden permanente del catálogo:
 * Nivel 5, Mega, Nivel 3, Nivel 1, Oscuro 5/3/1, Dinamax 6/5/3/2/1 y Gigamax.
 */
internal fun raidCategoryOrder(category: String): Int {
    val value = category.trim().lowercase(Locale.ROOT)
    return when {
        value == "nivel 5" -> 10
        value == "mega" -> 11
        value == "nivel 3" -> 12
        value == "nivel 1" -> 13
        value.startsWith("oscuro nivel 5") -> 20
        value.startsWith("oscuro nivel 3") -> 21
        value.startsWith("oscuro nivel 1") -> 22
        value.startsWith("dinamax nivel 6") -> 30
        value.startsWith("dinamax nivel 5") -> 31
        value.startsWith("dinamax nivel 3") -> 32
        value.startsWith("dinamax nivel 2") -> 33
        value.startsWith("dinamax nivel 1") -> 34
        value.startsWith("gigamax") -> 40
        value.startsWith("ultrabestias") -> 50
        value.startsWith("élite") -> 51
        else -> 60
    }
}

class RaidCatalogRepository(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences(
        "raid_catalog_cache",
        Context.MODE_PRIVATE
    )
    private val pokemonCacheFile = File(appContext.filesDir, "pokebattler_pokemon_cache.json")

    companion object {
        private const val RAID_URL = "https://fight.pokebattler.com/raids"
        private const val POKEMON_URL = "https://fight.pokebattler.com/pokemon"

        private const val CACHE_JSON = "pokebattler_raids_json"
        private const val CACHE_UPDATED = "pokebattler_catalog_updated_at"
        private const val CACHE_RAIDS_FETCHED_AT = "pokebattler_raids_fetched_at"
        private const val CACHE_POKEMON_FETCHED_AT = "pokebattler_pokemon_fetched_at"

        // Rotación: consultar con frecuencia moderada. Pokédex: datos mucho más estables.
        private const val RAID_CACHE_TTL_MS = 15L * 60L * 1000L
        private const val POKEMON_CACHE_TTL_MS = 7L * 24L * 60L * 60L * 1000L

        private const val CONNECT_TIMEOUT = 15000
        private const val READ_TIMEOUT = 30000

        // CPM oficiales de Pokémon GO para los niveles de encuentro 20 y 25.
        private const val LEVEL_20_CPM = 0.59740001
        private const val LEVEL_25_CPM = 0.667934
    }

    fun loadCached(): RaidCatalog? {
        val fetchedAt = preferences.getLong(CACHE_RAIDS_FETCHED_AT, 0L)
        val cacheAge = System.currentTimeMillis() - fetchedAt
        // Nunca publicar una rotación cuya caché haya superado los 15 minutos.
        if (fetchedAt <= 0L || cacheAge < 0L || cacheAge >= RAID_CACHE_TTL_MS) return null

        val cachedRaids = preferences.getString(CACHE_JSON, null) ?: return null
        val cachedPokemon = runCatching {
            if (pokemonCacheFile.isFile) pokemonCacheFile.readText(Charsets.UTF_8) else ""
        }.getOrDefault("")

        return runCatching {
            parseCatalog(
                raidsJson = cachedRaids,
                pokemonJson = cachedPokemon,
                updatedAt = preferences.getString(CACHE_UPDATED, null),
                dataChanged = false
            )
        }.getOrNull()
    }

    /**
     * force=true consulta inmediatamente la rotación. El Pokédex se descarga como máximo
     * una vez cada 24 horas y se conserva en un archivo privado, no en SharedPreferences.
     */
    fun downloadCatalog(force: Boolean = false): RaidCatalog {
        val now = System.currentTimeMillis()
        val cachedRaids = preferences.getString(CACHE_JSON, null)
        val cachedRaidsFetchedAt = preferences.getLong(CACHE_RAIDS_FETCHED_AT, 0L)
        val cachedPokemon = runCatching {
            if (pokemonCacheFile.isFile) pokemonCacheFile.readText(Charsets.UTF_8) else null
        }.getOrNull()

        val refreshRaids = force || cachedRaids.isNullOrBlank() ||
            now - cachedRaidsFetchedAt >= RAID_CACHE_TTL_MS
        val raidsJson = if (refreshRaids) {
            download(RAID_URL)
        } else {
            cachedRaids.orEmpty()
        }

        val pokemonFetchedAt = preferences.getLong(CACHE_POKEMON_FETCHED_AT, 0L)
        val refreshPokemon = cachedPokemon.isNullOrBlank() ||
            now - pokemonFetchedAt >= POKEMON_CACHE_TTL_MS
        val downloadedPokemon = if (refreshPokemon) {
            runCatching { download(POKEMON_URL) }.getOrNull()
        } else {
            null
        }
        val pokemonJson = downloadedPokemon ?: cachedPokemon.orEmpty()

        if (downloadedPokemon != null) {
            runCatching {
                pokemonCacheFile.writeText(downloadedPokemon, Charsets.UTF_8)
            }
        }

        val updatedAt = if (refreshRaids) {
            Instant.now().toString()
        } else {
            preferences.getString(CACHE_UPDATED, null)
        }
        val dataChanged = raidsJson != cachedRaids || pokemonJson != cachedPokemon.orEmpty()

        val catalog = parseCatalog(
            raidsJson = raidsJson,
            pokemonJson = pokemonJson,
            updatedAt = updatedAt,
            dataChanged = dataChanged
        )

        preferences.edit()
            .putString(CACHE_JSON, raidsJson)
            .putString(CACHE_UPDATED, updatedAt)
            .putLong(CACHE_RAIDS_FETCHED_AT, if (refreshRaids) now else cachedRaidsFetchedAt)
            .putLong(
                CACHE_POKEMON_FETCHED_AT,
                if (downloadedPokemon != null) now else pokemonFetchedAt
            )
            .apply()

        return catalog
    }

    private fun download(address: String): String {
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT
            readTimeout = READ_TIMEOUT
            setRequestProperty("Accept", "application/json")
            setRequestProperty(
                "User-Agent",
                "RaidsPoGo/1.0.2 (Android; https://github.com/ingressbodega1/RaidsPoGo)"
            )
        }
        try {
            val status = connection.responseCode
            if (status !in 200..299) {
                throw IllegalStateException("Pokebattler respondió HTTP $status")
            }
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun parseCatalog(
        raidsJson: String,
        pokemonJson: String,
        updatedAt: String?,
        dataChanged: Boolean
    ): RaidCatalog {
        val root = JSONObject(raidsJson)
        val tiers = root.optJSONArray("tiers")
            ?: throw IllegalStateException("La respuesta de Pokebattler no contiene tiers.")
        val pokemonIndex = parsePokemonIndex(pokemonJson)
        val now = System.currentTimeMillis()
        val bosses = mutableListOf<RaidBoss>()

        for (index in 0 until tiers.length()) {
            val tierObject = tiers.optJSONObject(index) ?: continue
            val tier = tierObject.optString("tier").takeIf { it.isNotBlank() } ?: continue
            if (isInactiveTier(tier)) continue
            // Algunos niveles pueden incluir su propia ventana de disponibilidad.
            // Si existe, solo se acepta mientras la ventana esté activa.
            if (!tierObject.isWithinAvailabilityWindow(now)) continue

            val raids = tierObject.optJSONArray("raids") ?: continue
            for (raidIndex in 0 until raids.length()) {
                val raid = raids.optJSONObject(raidIndex) ?: continue
                if (!raid.isWithinAvailabilityWindow(now)) continue

                val pokemon = raid.optString("pokemon")
                    .ifBlank { raid.optString("pokemonId") }
                    .takeIf { it.isNotBlank() } ?: continue

                bosses += createBoss(
                    tier = tier,
                    pokemon = pokemon,
                    shiny = raid.optBoolean("shiny", false),
                    pokemonIndex = pokemonIndex,
                    sourceGigantamax = raid.isGigantamaxRecord()
                )
            }
        }

        // breakingNews contiene ventanas Unix en milisegundos, no fechas ISO.
        val breakingNews = root.optJSONArray("breakingNews") ?: JSONArray()
        for (index in 0 until breakingNews.length()) {
            val event = breakingNews.optJSONObject(index) ?: continue
            val tier = event.optString("tier").takeIf { it.isNotBlank() } ?: continue
            if (isInactiveTier(tier)) continue

            // breakingNews representa anuncios con fechas: sin ambas fechas válidas
            // no se considera una incursión habilitada.
            if (!event.isWithinAvailabilityWindow(now, requireWindow = true)) continue

            val pokemon = event.optString("pokemon").takeIf { it.isNotBlank() } ?: continue
            bosses += createBoss(
                tier = tier,
                pokemon = pokemon,
                shiny = event.optBoolean("shiny", false),
                pokemonIndex = pokemonIndex,
                sourceGigantamax = event.isGigantamaxRecord()
            )
        }

        val unique = bosses.distinctBy { it.id }
        return RaidCatalog(
            bosses = unique.sortedWith(
                compareBy<RaidBoss> { raidCategoryOrder(it.category) }
                    .thenBy { it.name.lowercase(Locale.ROOT) }
            ),
            updatedAt = updatedAt,
            dataChanged = dataChanged
        )
    }

    private fun createBoss(
        tier: String,
        pokemon: String,
        shiny: Boolean,
        pokemonIndex: Map<String, PokemonCombatData>,
        sourceGigantamax: Boolean = false
    ): RaidBoss {
        // Pokebattler puede marcar Gigamax en campos adicionales del registro,
        // aunque el identificador del Pokémon solo contenga el nombre de la especie.
        // Toxtricity es el caso conocido: su Max Battle anunciada es Gigamax.
        val isGigantamax = sourceGigantamax ||
            pokemon.contains("GIGANTAMAX", ignoreCase = true) ||
            tier.contains("GIGANTAMAX", ignoreCase = true) ||
            (pokemon.contains("TOXTRICITY", ignoreCase = true) &&
                tier.contains("_MAX", ignoreCase = true))
        val isDynamax = !isGigantamax && (
            tier.contains("_MAX", ignoreCase = true) ||
                tier.contains("DYNAMAX", ignoreCase = true) ||
                pokemon.contains("_DYNAMAX", ignoreCase = true)
            )
        val kind = when {
            isGigantamax -> "GIGANTAMAX"
            isDynamax -> "DYNAMAX"
            else -> "RAID"
        }
        val isShadow = tier.contains("SHADOW", ignoreCase = true) ||
            pokemon.contains("SHADOW", ignoreCase = true)
        // Los tipos corresponden a la forma del jefe; el CP de captura usa la especie base
        // para Megas, Primales, Gigamax y Pokémon oscuros.
        val combatData = findPokemonData(pokemon, pokemonIndex)
        val encounterData = findEncounterPokemonData(pokemon, pokemonIndex) ?: combatData
        val cpRanges = encounterData?.takeIf { it.hasStats }?.let {
            calculateCpRanges(it, isShadow)
        }

        return RaidBoss(
            id = "pokebattler:$tier:$pokemon",
            name = pokemon,
            category = categoryFor(tier, isGigantamax, isDynamax),
            types = combatData?.types?.takeIf { it.isNotEmpty() } ?: encounterData?.types.orEmpty(),
            normalMinCp = cpRanges?.normalMin,
            normalMaxCp = cpRanges?.normalMax,
            boostedMinCp = cpRanges?.boostedMin,
            boostedMaxCp = cpRanges?.boostedMax,
            shinyAvailable = shiny,
            isShadow = isShadow,
            raidKind = kind,
            sourceTier = tier
        )
    }

    private fun JSONObject.isGigantamaxRecord(): Boolean {
        val explicitFlag = optBoolean("gigantamax", false) ||
            optBoolean("isGigantamax", false) ||
            optBoolean("isGigantamaxRaid", false)
        return explicitFlag || toString().contains("GIGANTAMAX", ignoreCase = true)
    }

    private data class CpRanges(
        val normalMin: Int,
        val normalMax: Int,
        val boostedMin: Int,
        val boostedMax: Int
    )

    private fun calculateCpRanges(data: PokemonCombatData, isShadow: Boolean): CpRanges? {
        val attack = data.attack ?: return null
        val defense = data.defense ?: return null
        val stamina = data.stamina ?: return null
        if (attack <= 0.0 || defense <= 0.0 || stamina <= 0.0) return null

        val minimumIv = if (isShadow) 6 else 10
        return CpRanges(
            normalMin = calculateCp(attack, defense, stamina, minimumIv, LEVEL_20_CPM),
            normalMax = calculateCp(attack, defense, stamina, 15, LEVEL_20_CPM),
            boostedMin = calculateCp(attack, defense, stamina, minimumIv, LEVEL_25_CPM),
            boostedMax = calculateCp(attack, defense, stamina, 15, LEVEL_25_CPM)
        )
    }

    private fun calculateCp(
        attack: Double,
        defense: Double,
        stamina: Double,
        iv: Int,
        cpm: Double
    ): Int {
        val value = (attack + iv) *
            sqrt(defense + iv) *
            sqrt(stamina + iv) *
            cpm * cpm / 10.0
        return floor(value).toInt().coerceAtLeast(10)
    }

    private fun categoryFor(tier: String, isGigantamax: Boolean, isDynamax: Boolean): String {
        if (isGigantamax) return "Gigamax"
        if (tier.contains("MEGA", ignoreCase = true)) return "Mega"
        if (tier.contains("ULTRA_BEAST", ignoreCase = true)) return "Ultrabestias"
        if (tier.contains("ELITE", ignoreCase = true)) return "Élite"

        val shadow = tier.contains("SHADOW", ignoreCase = true)
        val rawLevel = tier.removePrefix("RAID_LEVEL_")
            .substringBefore("_SHADOW")
            .substringBefore("_MAX")
        val level = rawLevel.replace('_', '/')
        return when {
            isDynamax -> "Dinamax Nivel $level"
            shadow -> "Oscuro Nivel $level"
            else -> "Nivel $level"
        }
    }

    private fun parsePokemonIndex(jsonText: String): Map<String, PokemonCombatData> {
        if (jsonText.isBlank()) return emptyMap()
        val result = mutableMapOf<String, PokemonCombatData>()
        runCatching {
            collectPokemonEntries(JSONTokener(jsonText).nextValue(), result)
        }
        return result
    }

    private fun collectPokemonEntries(
        value: Any?,
        result: MutableMap<String, PokemonCombatData>
    ) {
        when (value) {
            is JSONArray -> {
                for (index in 0 until value.length()) {
                    collectPokemonEntries(value.opt(index), result)
                }
            }
            is JSONObject -> {
                val data = extractPokemonCombatData(value)
                if (data != null) {
                    listOf("pokemonId", "pokemon", "id", "name", "speciesId")
                        .mapNotNull { key -> value.opt(key).asIdentifier() }
                        .forEach { id -> result[normalizePokemonId(id)] = data }
                }

                val keys = value.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val child = value.opt(key)
                    if (child is JSONObject) {
                        val keyedData = extractPokemonCombatData(child)
                        if (keyedData != null) {
                            result[normalizePokemonId(key)] = keyedData
                        }
                    }
                    collectPokemonEntries(child, result)
                }
            }
        }
    }

    private fun extractPokemonCombatData(value: JSONObject): PokemonCombatData? {
        val stats = value.firstObject("baseStats", "base_stats", "stats", "pokemonStats")
        val attack = stats?.numberValue(
            "attack", "baseAttack", "base_attack", "atk"
        ) ?: value.numberValue("baseAttack", "base_attack", "attack", "atk")
            ?: stats?.numberInArray("attack", "baseattack")
            ?: value.numberInArray("attack", "baseattack")

        val defense = stats?.numberValue(
            "defense", "defence", "baseDefense", "base_defense", "baseDefence", "def"
        ) ?: value.numberValue(
            "baseDefense", "base_defense", "baseDefence", "defense", "defence", "def"
        ) ?: stats?.numberInArray("defense", "defence", "basedefense")
            ?: value.numberInArray("defense", "defence", "basedefense")

        val stamina = stats?.numberValue(
            "stamina", "hp", "baseStamina", "base_stamina", "baseHp", "base_hp"
        ) ?: value.numberValue(
            "baseStamina", "base_stamina", "baseHp", "base_hp", "stamina", "hp"
        ) ?: stats?.numberInArray("stamina", "hp", "basestamina")
            ?: value.numberInArray("stamina", "hp", "basestamina")

        val types = extractTypes(value)
        if (types.isEmpty() && attack == null && defense == null && stamina == null) return null
        return PokemonCombatData(types, attack, defense, stamina)
    }

    private fun extractTypes(value: JSONObject): List<String> {
        val raw = value.firstValue("types", "pokemonTypes", "pokemon_types", "type")
        val found = mutableListOf<String>()

        fun addType(candidate: String?) {
            val normalized = candidate
                ?.trim()
                ?.replaceFirst(Regex("^POKEMON_TYPE_", RegexOption.IGNORE_CASE), "")
                ?.takeIf { it.isNotBlank() }
                ?: return
            found += normalized.lowercase(Locale.ROOT)
        }

        when (raw) {
            is JSONArray -> {
                for (index in 0 until raw.length()) {
                    val item = raw.opt(index)
                    when (item) {
                        is JSONObject -> addType(
                            item.firstString("type", "name", "pokemonType", "pokemon_type", "id")
                                ?: item.optJSONObject("type")?.firstString("name", "id")
                        )
                        else -> addType(item.asIdentifier())
                    }
                }
            }
            is JSONObject -> {
                addType(raw.firstString("primary", "primaryType", "type1", "name"))
                addType(raw.firstString("secondary", "secondaryType", "type2"))
            }
            is String -> raw.split(',', '/', '|').forEach(::addType)
        }

        addType(value.firstString("type1", "primaryType", "primary_type"))
        addType(value.firstString("type2", "secondaryType", "secondary_type"))
        return found.distinct()
    }

    private fun findPokemonData(
        pokemon: String,
        index: Map<String, PokemonCombatData>
    ): PokemonCombatData? {
        val id = normalizePokemonId(pokemon)
        val candidates = linkedSetOf(id)

        listOf("_SHADOW_FORM", "_SHADOW", "_GIGANTAMAX", "_DYNAMAX").forEach { suffix ->
            if (pokemon.endsWith(suffix, ignoreCase = true)) {
                candidates += normalizePokemonId(pokemon.dropLast(suffix.length))
            }
        }
        if (pokemon.contains("_SHADOW_FORM", ignoreCase = true)) {
            candidates += normalizePokemonId(pokemon.replace("_SHADOW_FORM", "", ignoreCase = true))
        }

        return candidates.firstNotNullOfOrNull { index[it] }
    }

    private fun findEncounterPokemonData(
        pokemon: String,
        index: Map<String, PokemonCombatData>
    ): PokemonCombatData? {
        val upper = pokemon.uppercase(Locale.ROOT)
        val baseId = listOf(
            "_GIGANTAMAX",
            "_MEGA_X",
            "_MEGA_Y",
            "_MEGA_Z",
            "_MEGA_C",
            "_MEGA",
            "_PRIMAL",
            "_SHADOW_FORM",
            "_SHADOW"
        ).firstNotNullOfOrNull { suffix ->
            if (upper.endsWith(suffix)) upper.dropLast(suffix.length) else null
        } ?: return findPokemonData(pokemon, index)

        return index[normalizePokemonId(baseId)]
            ?: findPokemonData(pokemon, index)
    }

    private fun normalizePokemonId(value: String): String =
        value.trim().uppercase(Locale.ROOT).replace(Regex("[^A-Z0-9]"), "")

    private fun JSONObject.firstObject(vararg keys: String): JSONObject? =
        keys.firstNotNullOfOrNull { optJSONObject(it) }

    private fun JSONObject.firstValue(vararg keys: String): Any? =
        keys.firstNotNullOfOrNull { key -> if (has(key)) opt(key) else null }

    private fun JSONObject.firstString(vararg keys: String): String? =
        keys.firstNotNullOfOrNull { key -> opt(key).asIdentifier() }

    private fun JSONObject.numberValue(vararg keys: String): Double? =
        keys.firstNotNullOfOrNull { key -> opt(key).asNumber() }

    private fun JSONObject.numberInArray(vararg names: String): Double? {
        val array = optJSONArray("stats") ?: optJSONArray("baseStats") ?: return null
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val name = item.firstString("name", "stat", "key", "id")
                ?.lowercase(Locale.ROOT)
                ?.replace(Regex("[^a-z]"), "")
                ?: continue
            if (names.any { name.contains(it.lowercase(Locale.ROOT)) }) {
                return item.numberValue("value", "baseValue", "base_value", "amount")
            }
        }
        return null
    }

    private fun Any?.asIdentifier(): String? = when (this) {
        is String -> this.takeIf { it.isNotBlank() }
        is Number -> toString()
        is JSONObject -> firstString("name", "id", "type")
        else -> null
    }

    private fun Any?.asNumber(): Double? = when (this) {
        is Number -> toDouble()
        is String -> toDoubleOrNull()
        else -> null
    }

    /**
     * Una ventana es opcional en tiers/raids normales, pero si el origen la informa
     * debe estar completa y activa. En breakingNews se exige siempre.
     * Pokebattler entrega startDate/endDate como Unix epoch en milisegundos.
     */
    private fun JSONObject.isWithinAvailabilityWindow(
        now: Long,
        requireWindow: Boolean = false
    ): Boolean {
        val hasStart = has("startDate") && !isNull("startDate")
        val hasEnd = has("endDate") && !isNull("endDate")
        if (!hasStart && !hasEnd) return !requireWindow
        if (!hasStart || !hasEnd) return false

        val start = optLong("startDate", 0L)
        val end = optLong("endDate", 0L)
        return start > 0L && end > start && now >= start && now < end
    }

    private fun isInactiveTier(tier: String): Boolean {
        val normalized = tier.trim().uppercase(Locale.ROOT)
        return normalized == "RAID_LEVEL_UNSET" ||
            normalized.contains("_FUTURE") ||
            normalized.contains("_UPCOMING") ||
            normalized.contains("_LEGACY") ||
            normalized.contains("_PAST")
    }
}
