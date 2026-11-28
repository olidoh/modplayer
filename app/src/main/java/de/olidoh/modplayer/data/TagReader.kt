package de.olidoh.modplayer.data

import android.media.MediaMetadataRetriever
import java.io.File

/** Tags, die direkt aus der Audiodatei gelesen wurden. */
data class FileTags(
    val title: String?,
    val artist: String?,
    val album: String?,
    val albumArtist: String?,
    val genre: String?,
    val trackNo: Int,
    val discNo: Int,
    val year: Int,
    val durationMs: Long,
    val picture: ByteArray?,
)

/**
 * Liest ID3-/MP4-/Vorbis-Tags über den Android-eigenen MediaMetadataRetriever.
 * Bei einer OneDrive-URL lädt er nur die Teile der Datei, die er braucht (Range-Requests).
 */
object TagReader {
    fun read(source: String): FileTags? {
        val r = MediaMetadataRetriever()
        return try {
            if (source.startsWith("http")) r.setDataSource(source, HashMap()) else r.setDataSource(File(source).absolutePath)
            fun s(key: Int) = r.extractMetadata(key)?.trim()?.takeIf { it.isNotEmpty() }
            fun n(key: Int) = s(key)?.substringBefore('/')?.filter { it.isDigit() }?.take(4)?.toIntOrNull() ?: 0
            FileTags(
                title = s(MediaMetadataRetriever.METADATA_KEY_TITLE),
                artist = s(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                album = s(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                albumArtist = s(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST),
                genre = s(MediaMetadataRetriever.METADATA_KEY_GENRE),
                trackNo = n(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER),
                discNo = n(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER),
                year = n(MediaMetadataRetriever.METADATA_KEY_YEAR),
                durationMs = s(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0,
                picture = runCatching { r.embeddedPicture }.getOrNull(),
            )
        } catch (e: Exception) {
            null
        } finally {
            runCatching { r.release() }
        }
    }

    private val leadingNumber = Regex("^\\s*\\d{1,3}\\s*[-._)]?\\s+")

    /**
     * Notlösung ohne Tags: „Interpret - Titel.mp3“ bzw. „01 - Interpret - Titel.mp3“.
     * Liefert (Interpret, Titel) oder null, wenn der Name kein Muster erkennen lässt.
     */
    fun fromFileName(fileName: String): Pair<String, String>? {
        val base = fileName.substringBeforeLast('.').replace('_', ' ').replace(leadingNumber, "").trim()
        val parts = base.split(" - ", " – ").map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size < 2) return null
        return parts.first() to parts.drop(1).joinToString(" - ")
    }
}
