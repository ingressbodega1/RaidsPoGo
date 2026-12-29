package com.zeajeison.raidspogo.data.raids

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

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
    val eventEnd: String? = null
)

data class RaidCatalog(
    val bosses: List<RaidBoss>,
    val updatedAt: String?,
    val dataChanged: Boolean = false,
    val source: String = "Leak Duck"
)

/** Orden descendente de dificultad/nivel de las incursiones. */
internal fun raidCategoryOrder(category: String): Int = when (category.trim().lowercase()) {
    "super mega" -> 0
    "5-star raids" -> 1
    "mega raids" -> 2
    "3-star raids" -> 3
    "1-star raids" -> 4
    else -> 5
}

class RaidCatalogRepository(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences("raid_catalog_cache", Context.MODE_PRIVATE)

    companion object {
        private const val RAID_URL =
            "https://raw.githubusercontent.com/pokelitee/leak-duck/data/raid_bosses.json"
        private const val EVENTS_URL =
            "https://raw.githubusercontent.com/pokelitee/leak-duck/data/events.json"
        private const val MANIFEST_URL =
            "https://raw.githubusercontent.com/pokelitee/leak-duck/data/manifest.json"
        private const val CACHE_RAIDS = "raid_bosses_json"
        private const val CACHE_EVENTS = "raid_events_json"
        private const val CACHE_UPDATED = "catalog_updated_at"
        private const val CONNECT_TIMEOUT = 12000
        private const val READ_TIMEOUT = 18000
    }

    fun loadCached(): RaidCatalog? {
        val raidsJson = preferences.getString(CACHE_RAIDS, null) ?: return null
        return runCatching {
            val eventsJson = preferences.getString(CACHE_EVENTS, null).orEmpty()
            parseCatalog(
                raidsJson,
                eventsJson,
                preferences.getString(CACHE_UPDATED, null),
                dataChanged = false
            )
        }.getOrNull()
    }

    fun downloadCatalog(): RaidCatalog {
        val manifestText = download(MANIFEST_URL)
        val manifest = JSONObject(manifestText)
        val files = manifest.optJSONObject("files")
        val raidHash = files?.optJSONObject("raid_bosses.json")?.optString("sha256")
        val eventsHash = files?.optJSONObject("events.json")?.optString("sha256")
        val cachedRaidText = preferences.getString(CACHE_RAIDS, null)
        val cachedEventsText = preferences.getString(CACHE_EVENTS, null)
        val currentRaidHash = preferences.getString("raid_hash", null)
        val currentEventsHash = preferences.getString("events_hash", null)

        val raidsText = if (raidHash != null && raidHash == currentRaidHash) {
            preferences.getString(CACHE_RAIDS, null) ?: download(RAID_URL)
        } else {
            download(RAID_URL)
        }
        val eventsText = if (eventsHash != null && eventsHash == currentEventsHash) {
            preferences.getString(CACHE_EVENTS, null) ?: download(EVENTS_URL)
        } else {
            download(EVENTS_URL)
        }

        val dataChanged = raidsText != cachedRaidText || eventsText != cachedEventsText
        val updatedAt = listOf(
            files?.optJSONObject("raid_bosses.json")?.optString("updated_at"),
            files?.optJSONObject("events.json")?.optString("updated_at")
        ).filterNotNull().filter { it.isNotBlank() }.maxOrNull()
        val catalog = parseCatalog(raidsText, eventsText, updatedAt, dataChanged)

        preferences.edit()
            .putString(CACHE_RAIDS, raidsText)
            .putString(CACHE_EVENTS, eventsText)
            .putString(CACHE_UPDATED, updatedAt)
            .putString("raid_hash", raidHash)
            .putString("events_hash", eventsHash)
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
                throw IllegalStateException("El servidor respondió HTTP $status")
            }
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun parseCatalog(
        raidsText: String,
        eventsText: String,
        updatedAt: String?,
        dataChanged: Boolean
    ): RaidCatalog {
        val bosses = mutableListOf<RaidBoss>()
        val raidsRoot = JSONObject(raidsText)
        val keys = raidsRoot.keys()
        while (keys.hasNext()) {
            val category = keys.next()
            val items = raidsRoot.optJSONArray(category) ?: continue
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                val name = item.optString("name").takeIf { it.isNotBlank() } ?: continue
                val cp = item.optJSONObject("cp_range")
                val boosted = item.optJSONObject("boosted_cp_range")
                val typesArray = item.optJSONArray("types")
                val types = buildList {
                    if (typesArray != null) {
                        for (i in 0 until typesArray.length()) {
                            typesArray.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                        }
                    }
                }
                bosses += RaidBoss(
                    id = "raid:$category:$name",
                    name = name,
                    category = category,
                    types = types,
                    normalMinCp = cp?.optIntOrNull("min"),
                    normalMaxCp = cp?.optIntOrNull("max"),
                    boostedMinCp = boosted?.optIntOrNull("min"),
                    boostedMaxCp = boosted?.optIntOrNull("max"),
                    shinyAvailable = item.optBoolean("shiny_available", false),
                    isShadow = item.optBoolean("is_shadow", false)
                )
            }
        }

        val eventBosses = parseActiveSuperMegaEvents(eventsText, System.currentTimeMillis())
        val unique = (bosses + eventBosses).distinctBy { it.id }
        return RaidCatalog(
            bosses = unique.sortedWith(
                compareBy<RaidBoss> { raidCategoryOrder(it.category) }
                    .thenBy { it.name.lowercase() }
            ),
            updatedAt = updatedAt,
            dataChanged = dataChanged
        )
    }

    private fun parseActiveSuperMegaEvents(
        eventsText: String,
        nowMillis: Long
    ): List<RaidBoss> {
        val result = mutableListOf<RaidBoss>()
        collectActiveSuperMegaEvents(JSONObject(eventsText), result, nowMillis)
        return result
    }

    private fun collectActiveSuperMegaEvents(
        value: Any?,
        result: MutableList<RaidBoss>,
        nowMillis: Long
    ) {
        when (value) {
            is JSONArray -> {
                for (index in 0 until value.length()) {
                    collectActiveSuperMegaEvents(value.opt(index), result, nowMillis)
                }
            }
            is JSONObject -> {
                val title = value.optString("title")
                if (title.contains("super mega", ignoreCase = true)) {
                    val startText = value.optString("start_time").takeIf { it.isNotBlank() }
                    val endText = value.optString("end_time").takeIf { it.isNotBlank() }
                    val localTime = value.optBoolean("is_local_time", false)
                    val startMillis = startText?.let { parseEventTime(it, localTime) }
                    val endMillis = endText?.let { parseEventTime(it, localTime) }
                    val active = startMillis != null && endMillis != null &&
                        nowMillis >= startMillis && nowMillis <= endMillis

                    if (active) {
                        val raids = value.optJSONObject("details")?.optJSONArray("raids")
                        if (raids != null) {
                            for (index in 0 until raids.length()) {
                                val raid = raids.optJSONObject(index) ?: continue
                                val name = raid.optString("name").takeIf { it.isNotBlank() } ?: continue
                                result += RaidBoss(
                                    id = "supermega:$title:$name",
                                    name = name,
                                    category = "Super Mega",
                                    types = emptyList(),
                                    normalMinCp = null,
                                    normalMaxCp = null,
                                    boostedMinCp = null,
                                    boostedMaxCp = null,
                                    shinyAvailable = raid.optBoolean("shiny_available", false),
                                    isShadow = false,
                                    isSuperMega = true,
                                    eventTitle = title,
                                    eventStart = startText,
                                    eventEnd = endText
                                )
                            }
                        }
                    }
                }
                val keys = value.keys()
                while (keys.hasNext()) {
                    collectActiveSuperMegaEvents(value.opt(keys.next()), result, nowMillis)
                }
            }
        }
    }

    private fun parseEventTime(value: String, isLocalTime: Boolean): Long? {
        return try {
            java.time.Instant.parse(value).toEpochMilli()
        } catch (_: java.time.format.DateTimeParseException) {
            try {
                val dateTime = java.time.LocalDateTime.parse(value)
                val zone = if (isLocalTime) java.time.ZoneId.systemDefault()
                    else java.time.ZoneOffset.UTC
                dateTime.atZone(zone).toInstant().toEpochMilli()
            } catch (_: java.time.format.DateTimeParseException) {
                null
            }
        }
    }

    private fun JSONObject.optIntOrNull(key: String): Int? =
        if (has(key) && !isNull(key)) optInt(key) else null
}
