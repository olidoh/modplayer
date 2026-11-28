package de.olidoh.modplayer.data

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

@Entity(tableName = "tracks", indices = [Index("artist"), Index("album")])
data class Track(
    /** ID des OneDrive-Elements */
    @PrimaryKey val id: String,
    val fileName: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumArtist: String,
    val genre: String,
    val trackNo: Int,
    val discNo: Int,
    val year: Int,
    val durationMs: Long,
    val size: Long,
    val folderPath: String,
    /** ID des Ordners auf OneDrive (für Ordner-Cover) */
    @ColumnInfo(defaultValue = "''") val parentId: String = "",
    /** Pfad der heruntergeladenen Datei, falls offline verfügbar */
    val localPath: String?,
    val lastSeen: Long,
    /** Zeitpunkt, an dem die Datei auf OneDrive angelegt wurde („Zuletzt hinzugefügt“) */
    @ColumnInfo(defaultValue = "0") val addedAt: Long = 0,
    /** true, sobald Titel/Interpret direkt aus den Tags der Datei gelesen wurden */
    @ColumnInfo(defaultValue = "0") val tagsRead: Boolean = false,
)

object PlaylistType {
    const val USER = 0
    const val LIKED = 1
    /** Automatisch: meistgehörte Titel der letzten 30 Tage („Mag ich Deluxe“) */
    const val TOP = 2
}

@Entity(tableName = "playlists")
data class Playlist(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: Int = PlaylistType.USER,
    val offline: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    /** Geräteübergreifende ID für den Abgleich über OneDrive */
    @ColumnInfo(defaultValue = "''") val uid: String = UUID.randomUUID().toString(),
    @ColumnInfo(defaultValue = "0") val updatedAt: Long = System.currentTimeMillis(),
) {
    val isLiked: Boolean get() = type == PlaylistType.LIKED
    val isTop: Boolean get() = type == PlaylistType.TOP
}

/** Ein Abspielvorgang (zählt, sobald ein Titel mindestens 30 Sekunden bzw. zur Hälfte lief). */
@Entity(
    tableName = "plays",
    indices = [Index("trackId"), Index("playedAt")],
    foreignKeys = [ForeignKey(entity = Track::class, parentColumns = ["id"], childColumns = ["trackId"], onDelete = ForeignKey.CASCADE)],
)
data class Play(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val trackId: String,
    val playedAt: Long,
)

@Entity(
    tableName = "playlist_entries",
    primaryKeys = ["playlistId", "trackId"],
    indices = [Index("trackId")],
    foreignKeys = [
        ForeignKey(entity = Playlist::class, parentColumns = ["id"], childColumns = ["playlistId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = Track::class, parentColumns = ["id"], childColumns = ["trackId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class PlaylistEntry(
    val playlistId: Long,
    val trackId: String,
    val position: Long,
    val addedAt: Long = System.currentTimeMillis(),
)

data class PlaylistInfo(
    @Embedded val playlist: Playlist,
    val trackCount: Int,
    val downloadedCount: Int,
)

@Entity(tableName = "radio_stations")
data class RadioStation(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uuid: String?,
    val name: String,
    val streamUrl: String,
    val homepage: String = "",
    val favicon: String = "",
    val tags: String = "",
    val country: String = "",
    val position: Long = 0,
    @ColumnInfo(defaultValue = "''") val uid: String = UUID.randomUUID().toString(),
    @ColumnInfo(defaultValue = "0") val updatedAt: Long = System.currentTimeMillis(),
)

/** Gelöschte Playlist oder gelöschter Sender, damit das Löschen auf andere Geräte übertragen wird. */
@Entity(tableName = "deletions")
data class Deletion(
    @PrimaryKey val uid: String,
    val deletedAt: Long,
)

data class NameCount(
    val name: String,
    val sub: String?,
    val count: Int,
    val coverId: String? = null,
    val coverParent: String? = null,
)
