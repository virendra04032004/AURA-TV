package com.aura.tv.discover

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class DiscoverApiClient(
    private val baseUrl: String = DiscoverConfig.API_BASE_URL
) {
    @Throws(IOException::class)
    fun discover(preferences: DiscoveryPreferences): DiscoveryResult =
        DiscoverJson.parseDiscovery(request("/discover", preferences.toRequestJson()))

    @Throws(IOException::class)
    fun providers(): List<StreamingService> =
        DiscoverJson.parseProviders(request("/providers"))

    @Throws(IOException::class)
    fun title(id: String): DiscoverTitle {
        val encoded = URLEncoder.encode(id, "UTF-8").replace("+", "%20")
        val title = DiscoverJson.parseTitle(request("/titles/$encoded").getJSONObject("title"))
        if (title.id != id) throw IOException("API returned a different title.")
        return title
    }

    private fun request(path: String, body: JSONObject? = null): JSONObject {
        val url = URL(baseUrl.trimEnd('/') + path)
        if (url.protocol != "https" || baseUrl.trimEnd('/') != DiscoverConfig.API_BASE_URL.trimEnd('/')) {
            throw IOException("AURA requires its configured HTTPS API.")
        }
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Authorization", "Bearer ${DiscoverConfig.API_ACCESS_TOKEN}")
            connection.requestMethod = if (body == null) "GET" else "POST"
            connection.connectTimeout = DiscoverConfig.CONNECT_TIMEOUT_MS
            connection.readTimeout = DiscoverConfig.READ_TIMEOUT_MS
            connection.setRequestProperty("Accept", "application/json")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                val payload = body.toString().toByteArray(Charsets.UTF_8)
                connection.setFixedLengthStreamingMode(payload.size)
                connection.outputStream.use { it.write(payload) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val responseBody = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                val message = try {
                    JSONObject(responseBody).optString("message").ifBlank {
                        JSONObject(responseBody).optString("error")
                    }
                } catch (_: Exception) {
                    "Request failed"
                }
                throw IOException("API error ($status): ${message.ifBlank { "Request failed" }}")
            }
            return JSONObject(responseBody)
        } finally {
            connection.disconnect()
        }
    }
}
