package de.olidoh.modplayer.onedrive

import de.olidoh.modplayer.auth.AuthManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

@Serializable
data class DriveItem(
    val id: String,
    val name: String,
    val size: Long = 0,
    val file: FileFacet? = null,
    val folder: FolderFacet? = null,
    val audio: AudioFacet? = null,
    val parentReference: ParentReference? = null,
    val createdDateTime: String? = null,
    @SerialName("@microsoft.graph.downloadUrl") val downloadUrl: String? = null,
)

@Serializable
data class FileFacet(val mimeType: String? = null)

@Serializable
data class FolderFacet(val childCount: Int = 0)

@Serializable
data class AudioFacet(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val albumArtist: String? = null,
    val genre: String? = null,
    val track: Int? = null,
    val disc: Int? = null,
    val year: Int? = null,
    val duration: Long? = null,
)

@Serializable
data class ParentReference(val path: String? = null)

@Serializable
private data class ThumbnailSet(val medium: Thumbnail? = null, val large: Thumbnail? = null, val small: Thumbnail? = null)

@Serializable
private data class Thumbnail(val url: String? = null)

@Serializable
private data class ThumbnailPage(val value: List<ThumbnailSet> = emptyList())

@Serializable
private data class ItemPage(
    val value: List<DriveItem> = emptyList(),
    @SerialName("@odata.nextLink") val nextLink: String? = null,
)

class GraphException(val code: Int, message: String) : IOException(message)

/** Zugriff auf OneDrive über Microsoft Graph. */
class GraphClient(private val http: OkHttpClient, private val auth: AuthManager) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Alle direkten Unterelemente eines Ordners (null = Stammordner). */
    suspend fun children(folderId: String?): List<DriveItem> {
        val base = if (folderId == null) "$GRAPH/me/drive/root/children" else "$GRAPH/me/drive/items/$folderId/children"
        var url: String? = base.toHttpUrl().newBuilder()
            .addQueryParameter("\$top", "999")
            .addQueryParameter("\$select", "id,name,size,file,folder,audio,parentReference,createdDateTime")
            .build().toString()
        val result = mutableListOf<DriveItem>()
        while (url != null) {
            val page = json.decodeFromString<ItemPage>(get(url))
            result += page.value
            url = page.nextLink
        }
        return result
    }

    suspend fun item(id: String): DriveItem = json.decodeFromString(get("$GRAPH/me/drive/items/$id"))

    /** Kurzlebige, vorab authentifizierte Download-URL (ca. 1 Stunde gültig). */
    suspend fun downloadUrl(id: String): String =
        item(id).downloadUrl ?: throw IOException("Keine Download-URL für $id")

    /** Für den Player: wird auf dessen Lade-Thread aufgerufen, nie auf dem Haupt-Thread. */
    fun downloadUrlBlocking(id: String): String = runBlocking { downloadUrl(id) }

    /** Lädt eine Datei vollständig in [target] herunter (erst in eine Temp-Datei, dann umbenennen). */
    suspend fun download(id: String, target: File) = withContext(Dispatchers.IO) {
        val url = downloadUrl(id)
        val tmp = File(target.parentFile, target.name + ".part")
        http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw GraphException(resp.code, "Download fehlgeschlagen (${resp.code})")
            val body = resp.body ?: throw IOException("Leere Antwort")
            tmp.outputStream().use { out -> body.byteStream().copyTo(out) }
        }
        if (!tmp.renameTo(target)) {
            tmp.delete()
            throw IOException("Datei konnte nicht gespeichert werden")
        }
    }

    /** URL des Vorschaubilds (z. B. eingebettetes Album-Cover) oder null, wenn es keins gibt. */
    suspend fun thumbnailUrl(id: String): String? {
        val body = try {
            get("$GRAPH/me/drive/items/$id/thumbnails")
        } catch (e: GraphException) {
            if (e.code == 404 || e.code == 400) return null else throw e
        }
        val set = json.decodeFromString<ThumbnailPage>(body).value.firstOrNull() ?: return null
        return (set.medium ?: set.large ?: set.small)?.url
    }

    /** Lädt eine bereits authentifizierte URL (ohne Token) in eine Datei. */
    suspend fun downloadPlain(url: String, target: File) = withContext(Dispatchers.IO) {
        val tmp = File(target.parentFile, target.name + ".part")
        http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw GraphException(resp.code, "Bild nicht ladbar (${resp.code})")
            tmp.outputStream().use { out -> resp.body!!.byteStream().copyTo(out) }
        }
        tmp.renameTo(target)
    }

    /** Liest eine Datei aus dem App-Ordner (OneDrive/Apps/modplayer). null, wenn es sie noch nicht gibt. */
    suspend fun readAppFile(name: String): String? = try {
        get("$GRAPH/me/drive/special/approot:/$name:/content")
    } catch (e: GraphException) {
        if (e.code == 404) null else throw e
    }

    /** Schreibt eine Datei in den App-Ordner. */
    suspend fun writeAppFile(name: String, content: String) {
        val token = auth.accessToken()
        withContext(Dispatchers.IO) {
            val req = Request.Builder()
                .url("$GRAPH/me/drive/special/approot:/$name:/content")
                .header("Authorization", "Bearer $token")
                .put(content.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw GraphException(resp.code, "Speichern fehlgeschlagen (${resp.code})")
            }
        }
    }

    /** Inhalt einer (kleinen) Datei, z. B. einer M3U-Playlist. */
    suspend fun fileBytes(id: String): ByteArray {
        val url = downloadUrl(id)
        return withContext(Dispatchers.IO) {
            http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (!resp.isSuccessful) throw GraphException(resp.code, "Download fehlgeschlagen (${resp.code})")
                resp.body!!.bytes()
            }
        }
    }

    private suspend fun get(url: String): String = retrying {
        val token = auth.accessToken()
        withContext(Dispatchers.IO) {
            val req = Request.Builder().url(url).header("Authorization", "Bearer $token").build()
            http.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw GraphException(resp.code, "OneDrive-Fehler ${resp.code}: ${body.take(200)}")
                body
            }
        }
    }

    /**
     * Wiederholt bei Netzaussetzern (Funkloch, WLAN-Wechsel, Drosselung durch OneDrive)
     * mit wachsender Wartezeit: 1, 2, 4, 8, 16 Sekunden.
     */
    private suspend fun <T> retrying(block: suspend () -> T): T {
        var wait = 1000L
        repeat(5) {
            try {
                return block()
            } catch (e: GraphException) {
                if (e.code != 429 && e.code < 500) throw e
            } catch (e: IOException) {
                // Netzwerkfehler: kurz warten und erneut versuchen
            }
            delay(wait)
            wait *= 2
        }
        return block()
    }

    companion object {
        private const val GRAPH = "https://graph.microsoft.com/v1.0"
        val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "aac", "flac", "ogg", "oga", "opus", "wav")
        val PLAYLIST_EXTENSIONS = setOf("m3u", "m3u8")

        fun isPlaylistFile(item: DriveItem): Boolean =
            item.file != null && item.name.substringAfterLast('.', "").lowercase() in PLAYLIST_EXTENSIONS

        fun isAudio(item: DriveItem): Boolean {
            if (item.file == null) return false
            val ext = item.name.substringAfterLast('.', "").lowercase()
            return ext in AUDIO_EXTENSIONS
        }
    }
}
