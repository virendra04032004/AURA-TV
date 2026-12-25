package com.aura.tv.discover

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

data class ProviderAvailability(
    val providerId: String,
    val providerName: String,
    val region: String,
    val availability: String,
    val verified: Boolean,
    val source: String = "UNKNOWN",
    val checkedAt: String? = null,
    val availableUntil: String? = null
) {
    fun isCurrentSubscription(now: Long = System.currentTimeMillis()): Boolean {
        if (!verified || region != "IN" || availability != "SUBSCRIPTION") return false
        if (source != "WATCHMODE" && source != "MOVIE_OF_THE_NIGHT" && source != "MANUAL" && source != "JUSTWATCH") return false
        if ((source == "MANUAL" || source == "JUSTWATCH") && checkedAt.isNullOrBlank()) return true
        val ending = parseInstant(availableUntil)
        if (ending != null && ending <= now) return false
        val checked = parseInstant(checkedAt) ?: return false
        return checked <= now && now - checked < WATCHMODE_TTL_MS
    }
}

private const val WATCHMODE_TTL_MS = 25L * 24 * 60 * 60 * 1000
private fun parseInstant(value: String?): Long? =
    try { value?.let { Instant.parse(it.replace("+00:00", "Z")).toEpochMilli() } } catch (_: Exception) { null }

data class StreamingService(
    val id: String,
    val name: String,
    val availabilitySupported: Boolean
)

data class WatchmodeMetadata(
    val expiresAt: String?,
    val metadataFields: Set<String>
) {
    fun isCurrent(now: Long = System.currentTimeMillis()): Boolean =
        parseInstant(expiresAt)?.let { now < it } == true
}

data class DiscoverTitle(
    val id: String,
    val title: String,
    val originalTitle: String,
    val contentType: String,
    val originalLanguage: String,
    val genres: List<String>,
    val isAnime: Boolean,
    val releaseYear: Int,
    val synopsis: String,
    val rating: Double,
    val ratingSource: String,
    val popularity: Int,
    val runtimeMinutes: Int?,
    val seasons: Int?,
    val episodes: Int?,
    val providers: List<ProviderAvailability>,
    val posterUrl: String? = null,
    val backdropUrl: String? = null,
    val watchmode: WatchmodeMetadata? = null
) {
    // Keep only permanent catalogue data in shared preferences.
    fun withoutWatchmode(): DiscoverTitle = copy(
        synopsis = if ("synopsis" in watchmode?.metadataFields.orEmpty()) "" else synopsis,
        runtimeMinutes = if ("runtimeMinutes" in watchmode?.metadataFields.orEmpty()) null else runtimeMinutes,
        rating = if (ratingSource.equals("Watchmode", ignoreCase = true) ||
            "rating" in watchmode?.metadataFields.orEmpty()) 0.0 else rating,
        ratingSource = if (ratingSource.equals("Watchmode", ignoreCase = true) ||
            "rating" in watchmode?.metadataFields.orEmpty()) "UNKNOWN" else ratingSource,
        providers = emptyList(),
        watchmode = null
    )

    fun currentForDisplay(): DiscoverTitle {
        val current = if (watchmode != null && !watchmode.isCurrent()) withoutWatchmode() else this
        return current.copy(providers = current.providers.filter { it.isCurrentSubscription() })
    }

    fun ratingLabel(): String = if (rating.isFinite() && rating > 0.0 && rating <= 10.0 &&
        ratingSource.isNotBlank() && ratingSource.uppercase() !in setOf("UNKNOWN", "NULL", "MOCK")) {
        "★ $rating/10 ($ratingSource)"
    } else "Not rated"

    fun typeLabel(): String = when {
        isAnime && contentType == "MOVIE" -> "ANIME FILM"
        isAnime -> "ANIME SERIES"
        contentType == "MOVIE" -> "MOVIE"
        else -> "SERIES"
    }

    fun languageLabel(): String = when (originalLanguage) {
        "en" -> "English"
        "hi" -> "Hindi"
        "ja" -> "Japanese"
        "ko" -> "Korean"
        "de" -> "German"
        else -> originalLanguage.uppercase()
    }
}

data class RecommendedTitle(
    val title: DiscoverTitle,
    val score: Double,
    val reasons: List<String>
)

data class DiscoveryResult(
    val sessionId: String,
    val requestedCount: Int,
    val availableCount: Int,
    val seed: Int,
    val titles: List<RecommendedTitle>,
    val warnings: List<String>
)

data class DiscoveryPreferences(
    val subscriptions: Set<String> = emptySet(),
    val contentTypes: Set<String> = setOf("MOVIE", "SERIES"),
    val languages: Set<String> = setOf("en", "hi", "ja", "ko"),
    val includedGenres: Set<String> = emptySet(),
    val excludedGenres: Set<String> = emptySet(),
    val moods: Set<String> = emptySet(),
    val preferredRating: Double = 7.0,
    val runtimePreference: String = "NO_PREFERENCE",
    val candidateCount: Int = 8,
    val discoveryMode: String = "BALANCED"
) {
    fun toRequestJson(): JSONObject = JSONObject().apply {
        put("subscriptions", JSONArray(subscriptions.sorted()))
        put("contentTypes", JSONArray(contentTypes.sorted()))
        put("languages", JSONArray(languages.sorted()))
        put("includedGenres", JSONArray(includedGenres.sorted()))
        put("excludedGenres", JSONArray(excludedGenres.sorted()))
        put("moods", JSONArray(moods.sorted()))
        put("preferredRating", preferredRating)
        put("runtimePreference", runtimePreference)
        put("excludeWatched", false)
        put("excludedTitles", JSONArray())
        put("discoveryMode", discoveryMode)
        put("candidateCount", candidateCount)
        put("region", "IN")
    }
}

object DiscoverJson {
    fun parseProviders(root: JSONObject): List<StreamingService> {
        require(root.optString("region") == "IN") { "Unexpected provider region." }
        val items = root.getJSONArray("providers")
        return buildList {
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                val id = item.optString("id")
                if (id.isBlank() || item.optString("region") != "IN") continue
                add(StreamingService(id, item.optString("name", id),
                    item.optBoolean("availabilitySupported", false)))
            }
        }.distinctBy { it.id }
    }

    fun parseDiscovery(root: JSONObject): DiscoveryResult {
        val resultItems = root.optJSONArray("titles") ?: JSONArray()
        val recommendations = buildList {
            for (index in 0 until resultItems.length()) {
                val item = resultItems.optJSONObject(index) ?: continue
                val titleObject = item.optJSONObject("title") ?: continue
                val reasonsJson = item.optJSONArray("reasons") ?: JSONArray()
                val reasons = buildList {
                    for (reasonIndex in 0 until reasonsJson.length()) {
                        reasonsJson.optString(reasonIndex).takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
                add(
                    RecommendedTitle(
                        title = parseTitle(titleObject),
                        score = item.optDouble("score", 0.0),
                        reasons = reasons
                    )
                )
            }
        }

        val warningJson = root.optJSONArray("warnings") ?: JSONArray()
        val warnings = buildList {
            for (index in 0 until warningJson.length()) {
                warningJson.optString(index).takeIf { it.isNotBlank() }?.let(::add)
            }
        }

        return DiscoveryResult(
            sessionId = root.optString("sessionId", ""),
            requestedCount = root.optInt("requestedCount", recommendations.size),
            availableCount = root.optInt("availableCount", recommendations.size),
            seed = root.optInt("seed", 0),
            titles = recommendations,
            warnings = warnings
        )
    }

    fun parseTitle(json: JSONObject): DiscoverTitle {
        val genresJson = json.optJSONArray("genres") ?: JSONArray()
        val genres = buildList {
            for (index in 0 until genresJson.length()) {
                genresJson.optString(index).takeIf { it.isNotBlank() }?.let(::add)
            }
        }

        val providersJson = json.optJSONArray("providers") ?: JSONArray()
        val providers = buildList {
            for (index in 0 until providersJson.length()) {
                val provider = providersJson.optJSONObject(index) ?: continue
                add(
                    ProviderAvailability(
                        providerId = provider.optString("providerId", ""),
                        providerName = provider.optString("providerName", ""),
                        region = provider.optString("region", "IN"),
                        availability = provider.optString("availability", "UNKNOWN"),
                        verified = provider.optBoolean("verified", false),
                        source = provider.optString("source", "UNKNOWN"),
                        checkedAt = provider.optString("checkedAt").takeIf { it.isNotBlank() && it != "null" },
                        availableUntil = provider.optString("availableUntil").takeIf { it.isNotBlank() && it != "null" }
                    )
                )
            }
        }

        val watchmode = json.optJSONObject("watchmode")?.let { stamp ->
            val fields = stamp.optJSONArray("metadataFields") ?: JSONArray()
            WatchmodeMetadata(
                stamp.optString("expiresAt").takeIf { it.isNotBlank() && it != "null" },
                buildSet { for (i in 0 until fields.length()) add(fields.optString(i)) }
            )
        }

        return DiscoverTitle(
            id = json.optString("id", ""),
            title = json.optString("title", "Untitled"),
            originalTitle = json.optString("originalTitle", ""),
            contentType = json.optString("contentType", "MOVIE"),
            originalLanguage = json.optString("originalLanguage", "en"),
            genres = genres,
            isAnime = json.optBoolean("isAnime", false),
            releaseYear = json.optInt("releaseYear", 0),
            synopsis = json.optString("synopsis", "").takeUnless { json.isNull("synopsis") } ?: "",
            posterUrl = json.optString("posterUrl").takeIf { it.isNotBlank() && it != "null" },
            backdropUrl = json.optString("backdropUrl").takeIf { it.isNotBlank() && it != "null" },
            rating = json.optDouble("rating", 0.0),
            ratingSource = json.optString("ratingSource", "UNKNOWN").takeUnless { json.isNull("ratingSource") } ?: "UNKNOWN",
            popularity = json.optInt("popularity", 0),
            runtimeMinutes = json.intOrNull("runtimeMinutes"),
            seasons = json.intOrNull("seasons"),
            episodes = json.intOrNull("episodes"),
            providers = providers,
            watchmode = watchmode
        )
    }

    fun titleToJson(title: DiscoverTitle): JSONObject = JSONObject().apply {
        put("id", title.id)
        put("title", title.title)
        put("originalTitle", title.originalTitle)
        put("contentType", title.contentType)
        put("originalLanguage", title.originalLanguage)
        put("genres", JSONArray(title.genres))
        put("isAnime", title.isAnime)
        put("releaseYear", title.releaseYear)
        put("synopsis", title.synopsis)
        put("posterUrl", title.posterUrl ?: JSONObject.NULL)
        put("backdropUrl", title.backdropUrl ?: JSONObject.NULL)
        put("rating", if (title.ratingLabel() == "Not rated") JSONObject.NULL else title.rating)
        put("ratingSource", title.ratingSource)
        put("popularity", title.popularity)
        put("runtimeMinutes", title.runtimeMinutes ?: JSONObject.NULL)
        put("seasons", title.seasons ?: JSONObject.NULL)
        put("episodes", title.episodes ?: JSONObject.NULL)
        put("providers", JSONArray().apply {
            title.providers.forEach { provider ->
                put(JSONObject().apply {
                    put("providerId", provider.providerId)
                    put("providerName", provider.providerName)
                    put("region", provider.region)
                    put("availability", provider.availability)
                    put("verified", provider.verified)
                    put("source", provider.source)
                    put("checkedAt", provider.checkedAt ?: JSONObject.NULL)
                    put("availableUntil", provider.availableUntil ?: JSONObject.NULL)
                })
            }
        })
    }

    private fun JSONObject.intOrNull(key: String): Int? =
        if (isNull(key) || !has(key)) null else optInt(key)
}
