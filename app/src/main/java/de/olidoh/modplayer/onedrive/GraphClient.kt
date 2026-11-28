package de.olidoh.modplayer.onedrive

import de.olidoh.modplayer.auth.AuthManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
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
            .addQueryParameter("\$select", "id,name,size,file,folder,audio,parentReference")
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

    private suspend fun get(url: String): String {
        val token = auth.accessToken()
        return withContext(Dispatchers.IO) {
            val req = Request.Builder().url(url).header("Authorization", "Bearer $token").build()
            http.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw GraphException(resp.code, "OneDrive-Fehler ${resp.code}: ${body.take(200)}")
                body
            }
        }
    }

    companion object {
        private const val GRAPH = "https://graph.microsoft.com/v1.0"
        val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "aac", "flac", "ogg", "oga", "opus", "wav")

        fun isAudio(item: DriveItem): Boolean {
            if (item.file == null) return false
            val ext = item.name.substringAfterLast('.', "").lowercase()
            return ext in AUDIO_EXTENSIONS
        }
    }
}
