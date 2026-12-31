package com.zeajeison.raidspogo.data.raids

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant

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

/** Ordena primero Gigamax, Dynamax y luego los niveles normales de mayor a menor. */
internal fun raidCategoryOrder(category: String): Int = when {
    category.startsWith("Gigamax", ignoreCase = true) -> 0
    category.startsWith("Dynamax", ignoreCase = true) -> 1
    category.startsWith("Mega", ignoreCase = true) -> 2
    category.contains("Nivel 6", ignoreCase = true) -> 3
    category.contains("Nivel 5", ignoreCase = true) -> 4
    category.contains("Nivel 4", ignoreCase = true) -> 5
    category.contains("Nivel 3", ignoreCase = true) -> 6
    category.contains("Nivel 2", ignoreCase = true) -> 7
    category.contains("Nivel 1", ignoreCase = true) -> 8
    category.contains("Ultrabestias", ignoreCase = true) -> 9
    category.contains("Élite", ignoreCase = true) -> 10
    else -> 11
}

class RaidCatalogRepository(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences("raid_catalog_cache", Context.MODE_PRIVATE)

    companion object {
        private const val RAID_URL = "https://fight.pokebattler.com/raids"
        private const val CACHE_JSON = "pokebattler_raids_json"
        private const val CACHE_UPDATED = "pokebattler_catalog_updated_at"
        private const val CONNECT_TIMEOUT = 15000
        private const val READ_TIMEOUT = 25000
    }

    fun loadCached(): RaidCatalog? {
        val cached = preferences.getString(CACHE_JSON, null) ?: return null
        return runCatching {
            parseCatalog(
                cached,
                preferences.getString(CACHE_UPDATED, null),
                dataChanged = false
            )
        }.getOrNull()
    }

    fun downloadCatalog(): RaidCatalog {
        val jsonText = download(RAID_URL)
        val updatedAt = Instant.now().toString()
        val catalog = parseCatalog(
            jsonText,
            updatedAt,
            dataChanged = jsonText != preferences.getString(CACHE_JSON, null)
        )
        preferences.edit()
            .putString(CACHE_JSON, jsonText)
            .putString(CACHE_UPDATED, updatedAt)
            .apply()
        return catalog
    }

    private fun download(address: String): String {
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT
            readTimeout = READ_TIMEOUT
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "RaidsPoGo-Android")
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
        jsonText: String,
        updatedAt: String?,
        dataChanged: Boolean
    ): RaidCatalog {
        val root = JSONObject(jsonText)
        val tiers = root.optJSONArray("tiers")
            ?: throw IllegalStateException("La respuesta de Pokebattler no contiene tiers.")
        val now = System.currentTimeMillis()
        val bosses = mutableListOf<RaidBoss>()

        for (index in 0 until tiers.length()) {
            val tierObject = tiers.optJSONObject(index) ?: continue
            val tier = tierObject.optString("tier").takeIf { it.isNotBlank() } ?: continue
            if (isInactiveTier(tier)) continue
            val raids = tierObject.optJSONArray("raids") ?: continue
            for (raidIndex in 0 until raids.length()) {
                val raid = raids.optJSONObject(raidIndex) ?: continue
                val pokemon = raid.optString("pokemon")
                    .ifBlank { raid.optString("pokemonId") }
                    .takeIf { it.isNotBlank() } ?: continue
                bosses += createBoss(
                    tier = tier,
                    pokemon = pokemon,
                    shiny = raid.optBoolean("shiny", false)
                )
            }
        }

        // breakingNews aporta los jefes vinculados a eventos y sus ventanas reales de actividad.
        val breakingNews = root.optJSONArray("breakingNews") ?: JSONArray()
        for (index in 0 until breakingNews.length()) {
            val event = breakingNews.optJSONObject(index) ?: continue
            val tier = event.optString("tier").takeIf { it.isNotBlank() } ?: continue
            if (isInactiveTier(tier)) continue
            val start = event.optLong("startDate", 0L)
            val end = event.optLong("endDate", 0L)
            if (start <= 0L || end <= 0L || now < start || now > end) continue
            val pokemon = event.optString("pokemon").takeIf { it.isNotBlank() } ?: continue
            bosses += createBoss(
                tier = tier,
                pokemon = pokemon,
                shiny = event.optBoolean("shiny", false)
            )
        }

        val unique = bosses.distinctBy { it.id }
        return RaidCatalog(
            bosses = unique.sortedWith(
                compareBy<RaidBoss> { raidCategoryOrder(it.category) }
                    .thenBy { it.name.lowercase() }
            ),
            updatedAt = updatedAt,
            dataChanged = dataChanged
        )
    }

    private fun createBoss(tier: String, pokemon: String, shiny: Boolean): RaidBoss {
        val isGigantamax = pokemon.endsWith("_GIGANTAMAX", ignoreCase = true)
        val isDynamax = tier.contains("_MAX", ignoreCase = true) && !isGigantamax
        val kind = when {
            isGigantamax -> "GIGANTAMAX"
            isDynamax -> "DYNAMAX"
            else -> "RAID"
        }
        return RaidBoss(
            id = "pokebattler:$tier:$pokemon",
            name = pokemon,
            category = categoryFor(tier, isGigantamax, isDynamax),
            types = emptyList(),
            normalMinCp = null,
            normalMaxCp = null,
            boostedMinCp = null,
            boostedMaxCp = null,
            shinyAvailable = shiny,
            isShadow = tier.contains("SHADOW", ignoreCase = true) ||
                pokemon.contains("SHADOW", ignoreCase = true),
            raidKind = kind,
            sourceTier = tier
        )
    }

    private fun categoryFor(tier: String, isGigantamax: Boolean, isDynamax: Boolean): String {
        if (isGigantamax) return "Gigamax"
        val level = tier.removePrefix("RAID_LEVEL_")
            .substringBefore("_MAX")
            .replace('_', '/')
        if (isDynamax) return "Dynamax · Nivel $level"
        if (tier.contains("MEGA", ignoreCase = true)) return "Mega"
        if (tier.contains("ULTRA_BEAST", ignoreCase = true)) return "Ultrabestias"
        if (tier.contains("ELITE", ignoreCase = true)) return "Élite"
        val shadow = tier.contains("SHADOW", ignoreCase = true)
        val normalLevel = tier.removePrefix("RAID_LEVEL_")
            .substringBefore("_SHADOW")
            .replace('_', '/')
        return (if (shadow) "Oscuras · " else "") + "Nivel $normalLevel"
    }

    private fun isInactiveTier(tier: String): Boolean =
        tier.equals("RAID_LEVEL_UNSET", ignoreCase = true) ||
            tier.endsWith("_FUTURE", ignoreCase = true) ||
            tier.endsWith("_LEGACY", ignoreCase = true)
}
