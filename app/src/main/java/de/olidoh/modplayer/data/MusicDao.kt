package de.olidoh.modplayer.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

private const val TRACK_ORDER = "artist COLLATE NOCASE, album COLLATE NOCASE, discNo, trackNo, title COLLATE NOCASE"
private const val PLAYLIST_INFO = """
    SELECT p.*,
      (SELECT COUNT(*) FROM playlist_entries e WHERE e.playlistId = p.id) AS trackCount,
      (SELECT COUNT(*) FROM playlist_entries e JOIN tracks t ON t.id = e.trackId
         WHERE e.playlistId = p.id AND t.localPath IS NOT NULL) AS downloadedCount
    FROM playlists p
"""

@Dao
interface MusicDao {
    // --- Titel ---
    @Query("SELECT * FROM tracks ORDER BY $TRACK_ORDER")
    fun observeTracks(): Flow<List<Track>>

    @Query(
        "SELECT * FROM tracks WHERE title LIKE '%' || :q || '%' OR artist LIKE '%' || :q || '%' " +
            "OR album LIKE '%' || :q || '%' ORDER BY $TRACK_ORDER"
    )
    fun searchTracks(q: String): Flow<List<Track>>

    @Query("SELECT artist AS name, NULL AS sub, COUNT(*) AS count, MIN(id) AS coverId, MIN(parentId) AS coverParent " +
            "FROM tracks GROUP BY artist ORDER BY artist COLLATE NOCASE")
    fun observeArtists(): Flow<List<NameCount>>

    @Query(
        "SELECT album AS name, MIN(CASE WHEN albumArtist != '' THEN albumArtist ELSE artist END) AS sub, " +
            "COUNT(*) AS count, MIN(id) AS coverId, MIN(parentId) AS coverParent " +
            "FROM tracks GROUP BY album ORDER BY album COLLATE NOCASE"
    )
    fun observeAlbums(): Flow<List<NameCount>>

    @Query("SELECT * FROM tracks WHERE artist = :artist ORDER BY album COLLATE NOCASE, discNo, trackNo")
    fun tracksByArtist(artist: String): Flow<List<Track>>

    @Query("SELECT * FROM tracks WHERE album = :album ORDER BY discNo, trackNo, title COLLATE NOCASE")
    fun tracksByAlbum(album: String): Flow<List<Track>>

    @Query("SELECT COUNT(*) FROM tracks")
    fun observeTrackCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM tracks WHERE parentId = ''")
    suspend fun countMissingParent(): Int

    @Query("SELECT COUNT(*) FROM tracks WHERE addedAt = 0")
    suspend fun countMissingAdded(): Int

    @Query("SELECT * FROM tracks")
    suspend fun allTracks(): List<Track>

    @Query("SELECT * FROM tracks WHERE tagsRead = 0 AND (artist = :unknown OR durationMs = 0)")
    suspend fun tracksNeedingTags(unknown: String): List<Track>

    @Query("SELECT COUNT(*) FROM tracks WHERE tagsRead = 0 AND (artist = :unknown OR durationMs = 0)")
    suspend fun countNeedingTags(unknown: String): Int

    @Query("UPDATE tracks SET tagsRead = 1 WHERE id = :id")
    suspend fun markTagsRead(id: String)

    @Query("SELECT * FROM tracks WHERE id IN (:ids)")
    suspend fun tracksByIds(ids: List<String>): List<Track>

    @Query("SELECT t.* FROM tracks t JOIN playlist_entries e ON e.trackId = t.id WHERE e.playlistId = :id ORDER BY e.position")
    suspend fun playlistTracksOnce(id: Long): List<Track>

    @Upsert
    suspend fun upsertTracks(tracks: List<Track>)

    @Query("SELECT * FROM tracks WHERE lastSeen < :scan")
    suspend fun tracksNotSeen(scan: Long): List<Track>

    @Query("DELETE FROM tracks WHERE lastSeen < :scan")
    suspend fun deleteNotSeen(scan: Long)

    /** Blockierend; nur vom Player-Lade-Thread aufrufen. */
    @Query("SELECT localPath FROM tracks WHERE id = :id")
    fun localPath(id: String): String?

    @Query("UPDATE tracks SET localPath = :path WHERE id = :id")
    suspend fun setLocalPath(id: String, path: String?)

    @Query("SELECT * FROM tracks WHERE localPath IS NOT NULL")
    suspend fun downloadedTracks(): List<Track>

    @Query("SELECT DISTINCT e.trackId FROM playlist_entries e JOIN playlists p ON p.id = e.playlistId WHERE p.offline = 1")
    suspend fun offlineTrackIds(): List<String>

    @Query(
        "SELECT DISTINCT t.* FROM tracks t JOIN playlist_entries e ON e.trackId = t.id " +
            "JOIN playlists p ON p.id = e.playlistId WHERE p.offline = 1 AND t.localPath IS NULL"
    )
    suspend fun tracksToDownload(): List<Track>

    // --- Playlists ---
    @Query("$PLAYLIST_INFO ORDER BY CASE p.type WHEN 1 THEN 0 WHEN 2 THEN 1 ELSE 2 END, p.name COLLATE NOCASE")
    fun observePlaylists(): Flow<List<PlaylistInfo>>

    @Query("$PLAYLIST_INFO WHERE p.id = :id")
    fun observePlaylist(id: Long): Flow<PlaylistInfo?>

    @Query("SELECT t.* FROM tracks t JOIN playlist_entries e ON e.trackId = t.id WHERE e.playlistId = :id ORDER BY e.position")
    fun observePlaylistTracks(id: Long): Flow<List<Track>>

    @Insert
    suspend fun insertPlaylist(p: Playlist): Long

    @Query("UPDATE playlists SET name = :name, updatedAt = :time WHERE id = :id")
    suspend fun renamePlaylist(id: Long, name: String, time: Long)

    @Query("UPDATE playlists SET offline = :offline WHERE id = :id")
    suspend fun setPlaylistOffline(id: Long, offline: Boolean)

    @Query("DELETE FROM playlists WHERE id = :id AND type = 0")
    suspend fun deletePlaylist(id: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertEntry(e: PlaylistEntry)

    @Query("SELECT * FROM playlist_entries WHERE playlistId = :playlistId AND trackId = :trackId")
    suspend fun entry(playlistId: Long, trackId: String): PlaylistEntry?

    @Query("DELETE FROM playlist_entries WHERE playlistId = :playlistId AND trackId = :trackId")
    suspend fun removeEntry(playlistId: Long, trackId: String)

    @Query("SELECT COALESCE(MAX(position), 0) FROM playlist_entries WHERE playlistId = :playlistId")
    suspend fun maxPosition(playlistId: Long): Long

    @Query("SELECT COALESCE(MIN(position), 0) FROM playlist_entries WHERE playlistId = :playlistId")
    suspend fun minPosition(playlistId: Long): Long

    @Query("SELECT playlistId FROM playlist_entries WHERE trackId = :trackId")
    fun observePlaylistIdsFor(trackId: String): Flow<List<Long>>

    @Query("SELECT trackId FROM playlist_entries WHERE playlistId = ${AppDatabase.LIKED_ID}")
    fun observeLikedIds(): Flow<List<String>>

    @Query("SELECT EXISTS(SELECT 1 FROM playlist_entries WHERE playlistId = ${AppDatabase.LIKED_ID} AND trackId = :trackId)")
    suspend fun isLiked(trackId: String): Boolean

    // --- Abgleich ---
    @Query("SELECT * FROM playlists")
    suspend fun allPlaylists(): List<Playlist>

    @Query("SELECT * FROM playlists WHERE uid = :uid")
    suspend fun playlistByUid(uid: String): Playlist?

    @Query("SELECT * FROM playlists WHERE id = :id")
    suspend fun playlistById(id: Long): Playlist?

    @Query("UPDATE playlists SET updatedAt = :time WHERE id = :id")
    suspend fun touchPlaylist(id: Long, time: Long)

    @Query("UPDATE playlists SET name = :name, updatedAt = :updatedAt WHERE id = :id")
    suspend fun setPlaylistMeta(id: Long, name: String, updatedAt: Long)

    @Query("SELECT trackId FROM playlist_entries WHERE playlistId = :id ORDER BY position")
    suspend fun trackIdsOfPlaylist(id: Long): List<String>

    @Query("DELETE FROM playlist_entries WHERE playlistId = :id")
    suspend fun clearEntries(id: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertEntries(entries: List<PlaylistEntry>)

    @Query("SELECT id FROM tracks WHERE id IN (:ids)")
    suspend fun existingTrackIds(ids: List<String>): List<String>

    @Query("SELECT COUNT(*) FROM tracks")
    suspend fun trackCountOnce(): Int

    @Query("SELECT * FROM radio_stations")
    suspend fun allStations(): List<RadioStation>

    @Query("SELECT * FROM radio_stations WHERE uid = :uid")
    suspend fun stationByUid(uid: String): RadioStation?

    @Query("SELECT * FROM radio_stations WHERE id = :id")
    suspend fun stationById(id: Long): RadioStation?

    @Upsert
    suspend fun upsertStation(s: RadioStation)

    @Query("SELECT * FROM deletions")
    suspend fun allDeletions(): List<Deletion>

    @Upsert
    suspend fun upsertDeletions(d: List<Deletion>)

    @Query("DELETE FROM deletions WHERE deletedAt < :before")
    suspend fun pruneDeletions(before: Long)

    @Query("SELECT * FROM playlists WHERE name = :name AND type = 0")
    suspend fun playlistsByName(name: String): List<Playlist>

    // --- Wiedergabe-Statistik ---
    @Insert
    suspend fun insertPlay(p: Play)

    @Query(
        "SELECT trackId FROM plays WHERE playedAt >= :since GROUP BY trackId " +
            "ORDER BY COUNT(*) DESC, MAX(playedAt) DESC LIMIT :limit"
    )
    suspend fun topTrackIds(since: Long, limit: Int): List<String>

    @Query("DELETE FROM plays WHERE playedAt < :before")
    suspend fun prunePlays(before: Long)

    @Query("DELETE FROM plays WHERE trackId = :trackId")
    suspend fun deletePlaysOf(trackId: String)

    // --- Radio ---
    @Query("SELECT * FROM radio_stations ORDER BY position, name COLLATE NOCASE")
    fun observeStations(): Flow<List<RadioStation>>

    /** Sender in der Reihenfolge wie auf dem Startbildschirm (für „Nächster Sender“ im Widget). */
    @Query("SELECT * FROM radio_stations ORDER BY position, name COLLATE NOCASE")
    suspend fun stationsOrdered(): List<RadioStation>

    @Insert
    suspend fun insertStation(s: RadioStation): Long

    @Query("DELETE FROM radio_stations WHERE id = :id")
    suspend fun deleteStation(id: Long)

    @Query("UPDATE radio_stations SET name = :name, updatedAt = :time WHERE id = :id")
    suspend fun renameStation(id: Long, name: String, time: Long)

    @Query("SELECT COALESCE(MAX(position), 0) FROM radio_stations")
    suspend fun maxStationPosition(): Long
}
