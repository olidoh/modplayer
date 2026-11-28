package de.olidoh.modplayer.radio

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

@Serializable
data class RadioBrowserStation(
    val stationuuid: String = "",
    val name: String = "",
    val url: String = "",
    val url_resolved: String = "",
    val homepage: String = "",
    val favicon: String = "",
    val tags: String = "",
    val country: String = "",
    val countrycode: String = "",
    val codec: String = "",
    val bitrate: Int = 0,
) {
    val streamUrl: String get() = url_resolved.ifBlank { url }
}

/** Sendersuche über das freie Verzeichnis radio-browser.info. */
class RadioBrowserClient(private val http: OkHttpClient) {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    private val servers = listOf(
        "https://de1.api.radio-browser.info",
        "https://de2.api.radio-browser.info",
        "https://nl1.api.radio-browser.info",
        "https://at1.api.radio-browser.info",
    )

    /** Leere Suche liefert die beliebtesten Sender aus Deutschland. */
    suspend fun search(query: String): List<RadioBrowserStation> = withContext(Dispatchers.IO) {
        var lastError: Exception? = null
        for (server in servers) {
            try {
                val url = "$server/json/stations/search".toHttpUrl().newBuilder().apply {
                    if (query.isBlank()) addQueryParameter("countrycode", "DE")
                    else addQueryParameter("name", query.trim())
                    addQueryParameter("limit", "60")
                    addQueryParameter("hidebroken", "true")
                    addQueryParameter("order", "clickcount")
                    addQueryParameter("reverse", "true")
                }.build()
                val req = Request.Builder().url(url).header("User-Agent", "modplayer/0.1").build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                    return@withContext json.decodeFromString<List<RadioBrowserStation>>(resp.body!!.string())
                        .filter { it.streamUrl.isNotBlank() }
                }
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IOException("Radio-Verzeichnis nicht erreichbar")
    }
}
