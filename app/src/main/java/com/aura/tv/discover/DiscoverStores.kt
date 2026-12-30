package com.aura.tv.discover

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object DiscoverPreferencesStore {
    private const val FILE = "aura_discover_preferences"

    fun load(context: Context): DiscoveryPreferences {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        fun readSet(key: String, fallback: Set<String>): Set<String> =
            prefs.getStringSet(key, fallback)?.toSet() ?: fallback

        return DiscoveryPreferences(
            subscriptions = readSet("subscriptions", emptySet()),
            contentTypes = readSet("contentTypes", setOf("MOVIE", "SERIES")),
            languages = readSet("languages", setOf("en", "hi", "ja", "ko")),
            includedGenres = readSet("includedGenres", emptySet()),
            excludedGenres = readSet("excludedGenres", emptySet()),
            moods = readSet("moods", emptySet()),
            preferredRating = prefs.getFloat("preferredRating", 7f).toDouble(),
            runtimePreference = prefs.getString("runtimePreference", "NO_PREFERENCE") ?: "NO_PREFERENCE",
            candidateCount = prefs.getInt("candidateCount", 8).let { if (it == 16) 16 else 8 },
            discoveryMode = prefs.getString("discoveryMode", "BALANCED") ?: "BALANCED"
        )
    }

    fun save(context: Context, preferences: DiscoveryPreferences) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putStringSet("subscriptions", preferences.subscriptions.toSet())
            .putStringSet("contentTypes", preferences.contentTypes.toSet())
            .putStringSet("languages", preferences.languages.toSet())
            .putStringSet("includedGenres", preferences.includedGenres.toSet())
            .putStringSet("excludedGenres", preferences.excludedGenres.toSet())
            .putStringSet("moods", preferences.moods.toSet())
            .putFloat("preferredRating", preferences.preferredRating.toFloat())
            .putString("runtimePreference", preferences.runtimePreference)
            .putInt("candidateCount", preferences.candidateCount)
            .putString("discoveryMode", preferences.discoveryMode)
            .apply()
    }
}

object DiscoverTournamentStore {
    private const val FILE = "aura_discover_tournament"
    private const val KEY_SESSION = "session"

    fun save(context: Context, session: TournamentSession) {
        val candidates = JSONArray().apply {
            session.candidates.forEach { put(DiscoverJson.titleToJson(it.withoutWatchmode())) }
        }
        val picks = JSONArray().apply {
            session.userPicks.forEach { put(it) }
        }
        val payload = JSONObject().apply {
            put("storageVersion", 2)
            put("candidates", candidates)
            put("picks", picks)
        }
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .edit().putString(KEY_SESSION, payload.toString()).apply()
    }

    fun load(context: Context): TournamentSession? {
        val raw = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY_SESSION, null)
            ?: return null
        return try {
            val json = JSONObject(raw)
            val candidatesJson = json.optJSONArray("candidates") ?: JSONArray()
            val candidates = buildList {
                for (index in 0 until candidatesJson.length()) {
                    val item = candidatesJson.optJSONObject(index) ?: continue
                    val parsed = DiscoverJson.parseTitle(item).withoutWatchmode()
                    // Old saved sessions lack field provenance. Keep picks/identity,
                    // but discard potentially temporary synopsis and runtime data.
                    add(if (json.optInt("storageVersion", 0) < 2)
                        parsed.copy(synopsis = "", runtimeMinutes = null) else parsed)
                }
            }
            if (candidates.size < 2) return null

            var session = TournamentEngine.create(candidates)
            val picks = json.optJSONArray("picks") ?: JSONArray()
            for (index in 0 until picks.length()) {
                val titleId = picks.optString(index)
                if (TournamentEngine.pendingMatch(session) != null) {
                    session = TournamentEngine.chooseWinner(session, titleId)
                }
            }
            if (json.optInt("storageVersion", 0) < 2) save(context, session)
            session
        } catch (_: Exception) {
            null
        }
    }

    fun clear(context: Context) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().remove(KEY_SESSION).apply()
    }
}
