package de.olidoh.modplayer.data

import android.content.Context
import de.olidoh.modplayer.download.DownloadWorker
import de.olidoh.modplayer.onedrive.DriveItem
import de.olidoh.modplayer.onedrive.GraphClient
import de.olidoh.modplayer.radio.RadioBrowserStation
import de.olidoh.modplayer.widget.PlayerWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File

sealed interface ScanState {
    data object Idle : ScanState
    data class Running(val folders: Int, val tracks: Int) : ScanState
    data class Done(val tracks: Int) : ScanState
    data class Failed(val message: String) : ScanState
}

class LibraryRepository(
    private val context: Context,
    private val dao: MusicDao,
    private val graph: GraphClient,
    private val settings: Settings,
    private val scope: CoroutineScope,
) {
    val tracks: Flow<List<Track>> = dao.observeTracks()
    val trackCount: Flow<Int> = dao.observeTrackCount()
    val artists: Flow<List<NameCount>> = dao.observeArtists()
    val albums: Flow<List<NameCount>> = dao.observeAlbums()
    val playlists: Flow<List<PlaylistInfo>> = dao.observePlaylists()
    val stations: Flow<List<RadioStation>> = dao.observeStations()
    val likedIds: Flow<Set<String>> = dao.observeLikedIds().map { it.toSet() }

    fun search(q: String) = dao.searchTracks(q)
    fun tracksByArtist(a: String) = dao.tracksByArtist(a)
    fun tracksByAlbum(a: String) = dao.tracksByAlbum(a)
    fun playlist(id: Long) = dao.observePlaylist(id)
    fun playlistTracks(id: Long) = dao.observePlaylistTracks(id)

    // ---------- Bibliothek einlesen ----------

    private val _scan = MutableStateFlow<ScanState>(ScanState.Idle)
    val scan: StateFlow<ScanState> = _scan
    private var scanJob: Job? = null

    fun startScan() {
        if (scanJob?.isActive == true) return
        val folder = settings.folder.value ?: return
        scanJob = scope.launch {
            try {
                _scan.value = ScanState.Running(0, 0)
                val scanTime = System.currentTimeMillis()
                val existing = dao.allTracks().associateBy { it.id }
                val queue = ArrayDeque<Pair<String, String>>().apply { add(folder.id to folder.name) }
                var folders = 0
                var count = 0
                while (queue.isNotEmpty()) {
                    val (id, path) = queue.removeFirst()
                    val children = graph.children(id)
                    folders++
                    val batch = mutableListOf<Track>()
                    for (item in children) {
                        when {
                            item.folder != null -> queue.add(item.id to "$path/${item.name}")
                            GraphClient.isAudio(item) -> batch += item.toTrack(id, path, scanTime, existing[item.id]?.localPath)
                        }
                    }
                    if (batch.isNotEmpty()) dao.upsertTracks(batch)
                    count += batch.size
                    _scan.value = ScanState.Running(folders, count)
                }
                // Titel, die es auf OneDrive nicht mehr gibt, entfernen
                dao.tracksNotSeen(scanTime).forEach { t -> t.localPath?.let { File(it).delete() } }
                dao.deleteNotSeen(scanTime)
                _scan.value = ScanState.Done(count)
                syncOffline()
            } catch (e: Exception) {
                _scan.value = ScanState.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private fun DriveItem.toTrack(folderId: String, path: String, scanTime: Long, localPath: String?): Track {
        val a = audio
        val baseName = name.substringBeforeLast('.')
        return Track(
            id = id,
            fileName = name,
            title = a?.title?.takeIf { it.isNotBlank() } ?: baseName,
            artist = a?.artist?.takeIf { it.isNotBlank() } ?: a?.albumArtist?.takeIf { it.isNotBlank() } ?: UNKNOWN_ARTIST,
            album = a?.album?.takeIf { it.isNotBlank() } ?: path.substringAfterLast('/'),
            albumArtist = a?.albumArtist.orEmpty(),
            genre = a?.genre.orEmpty(),
            trackNo = a?.track ?: 0,
            discNo = a?.disc ?: 0,
            year = a?.year ?: 0,
            durationMs = a?.duration ?: 0,
            size = size,
            folderPath = path,
            parentId = folderId,
            localPath = localPath?.takeIf { File(it).exists() },
            lastSeen = scanTime,
        )
    }

    // ---------- Mag ich ----------

    suspend fun setLiked(trackId: String, liked: Boolean) {
        if (liked) {
            // Neueste Titel stehen oben
            val pos = dao.minPosition(AppDatabase.LIKED_ID) - 1
            dao.insertEntry(PlaylistEntry(AppDatabase.LIKED_ID, trackId, pos))
        } else {
            dao.removeEntry(AppDatabase.LIKED_ID, trackId)
        }
        PlayerWidget.onLikeChanged(context, trackId, liked)
        syncOffline()
    }

    suspend fun toggleLike(trackId: String) = setLiked(trackId, !dao.isLiked(trackId))

    // ---------- Playlists ----------

    suspend fun createPlaylist(name: String): Long = dao.insertPlaylist(Playlist(name = name.trim()))

    suspend fun renamePlaylist(id: Long, name: String) = dao.renamePlaylist(id, name.trim())

    suspend fun deletePlaylist(id: Long) {
        dao.deletePlaylist(id)
        syncOffline()
    }

    suspend fun addToPlaylist(playlistId: Long, trackIds: List<String>) {
        if (playlistId == AppDatabase.LIKED_ID) {
            trackIds.forEach { setLiked(it, true) }
            return
        }
        var pos = dao.maxPosition(playlistId)
        trackIds.forEach { dao.insertEntry(PlaylistEntry(playlistId, it, ++pos)) }
        syncOffline()
    }

    /** Entfernt einen Titel und gibt den alten Eintrag zurück (für „Rückgängig“). */
    suspend fun removeFromPlaylist(playlistId: Long, trackId: String): PlaylistEntry? {
        val entry = dao.entry(playlistId, trackId)
        dao.removeEntry(playlistId, trackId)
        if (playlistId == AppDatabase.LIKED_ID) PlayerWidget.onLikeChanged(context, trackId, false)
        syncOffline()
        return entry
    }

    /** Stellt einen entfernten Eintrag an alter Position wieder her (für „Rückgängig“). */
    suspend fun restoreEntry(entry: PlaylistEntry) {
        dao.insertEntry(entry)
        if (entry.playlistId == AppDatabase.LIKED_ID) PlayerWidget.onLikeChanged(context, entry.trackId, true)
        syncOffline()
    }

    suspend fun setOffline(playlistId: Long, offline: Boolean) {
        dao.setPlaylistOffline(playlistId, offline)
        syncOffline()
    }

    /** Lädt fehlende Titel aus Offline-Playlists und entfernt nicht mehr benötigte Dateien. */
    fun syncOffline() = DownloadWorker.enqueue(context, settings.wifiOnly.value)

    fun offlineBytes(): Long = DownloadWorker.offlineDir(context).listFiles()?.sumOf { it.length() } ?: 0

    // ---------- Radio ----------

    suspend fun addStation(s: RadioBrowserStation) {
        dao.insertStation(
            RadioStation(
                uuid = s.stationuuid.ifBlank { null },
                name = s.name.trim(),
                streamUrl = s.streamUrl,
                homepage = s.homepage,
                favicon = s.favicon,
                tags = s.tags,
                country = s.country,
                position = dao.maxStationPosition() + 1,
            )
        )
    }

    suspend fun addCustomStation(name: String, url: String) {
        dao.insertStation(RadioStation(uuid = null, name = name.trim(), streamUrl = url.trim(), position = dao.maxStationPosition() + 1))
    }

    suspend fun removeStation(id: Long) = dao.deleteStation(id)
    suspend fun renameStation(id: Long, name: String) = dao.renameStation(id, name.trim())

    companion object {
        const val UNKNOWN_ARTIST = "Unbekannter Interpret"
    }
}
