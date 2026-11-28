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
    data class Done(val tracks: Int, val imports: List<String> = emptyList()) : ScanState
    data class Failed(val message: String) : ScanState
}

class LibraryRepository(
    private val context: Context,
    private val dao: MusicDao,
    private val graph: GraphClient,
    private val settings: Settings,
    private val scope: CoroutineScope,
    private val requestSync: () -> Unit,
) {
    private val now: Long get() = System.currentTimeMillis()

    /** Nach jeder Änderung an Playlists oder Sendern: Abgleich über OneDrive anstoßen. */
    private fun changed() = requestSync()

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
    fun playlistIdsFor(trackId: String): Flow<Set<Long>> = dao.observePlaylistIdsFor(trackId).map { it.toSet() }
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
                val playlistFiles = mutableListOf<DriveItem>()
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
                            GraphClient.isPlaylistFile(item) -> playlistFiles += item
                        }
                    }
                    if (batch.isNotEmpty()) dao.upsertTracks(batch)
                    count += batch.size
                    _scan.value = ScanState.Running(folders, count)
                }
                // Titel, die es auf OneDrive nicht mehr gibt, entfernen
                dao.tracksNotSeen(scanTime).forEach { t -> t.localPath?.let { File(it).delete() } }
                dao.deleteNotSeen(scanTime)
                val imports = playlistFiles.mapNotNull { f -> runCatching { importOneDriveM3u(f) }.getOrNull() }
                    .map { "„${it.name}“: ${it.matched} von ${it.total} Titeln zugeordnet" }
                _scan.value = ScanState.Done(count, imports)
                syncOffline()
                requestSync()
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
        dao.touchPlaylist(AppDatabase.LIKED_ID, now)
        PlayerWidget.onLikeChanged(context, trackId, liked)
        syncOffline()
        changed()
    }

    suspend fun toggleLike(trackId: String) = setLiked(trackId, !dao.isLiked(trackId))

    // ---------- Mag ich Deluxe (meistgehört, 30 Tage) ----------

    suspend fun recordPlay(trackId: String) {
        dao.insertPlay(Play(trackId = trackId, playedAt = now))
        refreshTop()
    }

    /** Baut „Mag ich Deluxe“ neu auf: die 50 meistgehörten Titel der letzten 30 Tage. */
    suspend fun refreshTop() {
        val since = now - 30L * 24 * 60 * 60 * 1000
        dao.prunePlays(now - 90L * 24 * 60 * 60 * 1000)
        val ids = dao.topTrackIds(since, 50)
        if (dao.trackIdsOfPlaylist(AppDatabase.TOP_ID) == ids) return
        dao.clearEntries(AppDatabase.TOP_ID)
        dao.insertEntries(ids.mapIndexed { i, t -> PlaylistEntry(AppDatabase.TOP_ID, t, i + 1L) })
        dao.touchPlaylist(AppDatabase.TOP_ID, now)
        syncOffline()
    }

    // ---------- Playlists ----------

    suspend fun createPlaylist(name: String): Long =
        dao.insertPlaylist(Playlist(name = name.trim())).also { changed() }

    suspend fun renamePlaylist(id: Long, name: String) {
        dao.renamePlaylist(id, name.trim(), now)
        changed()
    }

    suspend fun deletePlaylist(id: Long) {
        val p = dao.playlistById(id) ?: return
        if (p.type != PlaylistType.USER) return
        dao.upsertDeletions(listOf(Deletion(p.uid, now)))
        dao.deletePlaylist(id)
        syncOffline()
        changed()
    }

    suspend fun addToPlaylist(playlistId: Long, trackIds: List<String>) {
        if (playlistId == AppDatabase.LIKED_ID) {
            trackIds.forEach { setLiked(it, true) }
            return
        }
        var pos = dao.maxPosition(playlistId)
        trackIds.forEach { dao.insertEntry(PlaylistEntry(playlistId, it, ++pos)) }
        dao.touchPlaylist(playlistId, now)
        syncOffline()
        changed()
    }

    /** Entfernt einen Titel und gibt den alten Eintrag zurück (für „Rückgängig“). */
    suspend fun removeFromPlaylist(playlistId: Long, trackId: String): PlaylistEntry? {
        val entry = dao.entry(playlistId, trackId)
        dao.removeEntry(playlistId, trackId)
        if (playlistId == AppDatabase.LIKED_ID) PlayerWidget.onLikeChanged(context, trackId, false)
        dao.touchPlaylist(playlistId, now)
        syncOffline()
        changed()
        return entry
    }

    /** Stellt einen entfernten Eintrag an alter Position wieder her (für „Rückgängig“). */
    suspend fun restoreEntry(entry: PlaylistEntry) {
        dao.insertEntry(entry)
        if (entry.playlistId == AppDatabase.LIKED_ID) PlayerWidget.onLikeChanged(context, entry.trackId, true)
        dao.touchPlaylist(entry.playlistId, now)
        syncOffline()
        changed()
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
        changed()
    }

    suspend fun addCustomStation(name: String, url: String) {
        dao.insertStation(RadioStation(uuid = null, name = name.trim(), streamUrl = url.trim(), position = dao.maxStationPosition() + 1))
        changed()
    }

    suspend fun removeStation(id: Long) {
        val s = dao.stationById(id) ?: return
        dao.upsertDeletions(listOf(Deletion(s.uid, now)))
        dao.deleteStation(id)
        changed()
    }

    suspend fun renameStation(id: Long, name: String) {
        dao.renameStation(id, name.trim(), now)
        changed()
    }

    // ---------- M3U-Import (z. B. Playlists aus CloudPlayer) ----------

    data class ImportResult(val name: String, val matched: Int, val total: Int)

    /** Importiert eine M3U-Datei aus dem OneDrive-Musikordner, einmalig pro Datei und auf allen Geräten nur einmal. */
    private suspend fun importOneDriveM3u(item: DriveItem): ImportResult? {
        val uid = "m3u-${item.id}"
        if (uid in settings.importedM3u()) return null
        if (dao.playlistByUid(uid) != null || dao.allDeletions().any { it.uid == uid }) {
            settings.markM3uImported(uid)
            return null
        }
        val text = M3u.decode(graph.fileBytes(item.id))
        val result = importM3u(item.name.substringBeforeLast('.'), text, uid)
        settings.markM3uImported(uid)
        return result
    }

    /** Legt aus dem Inhalt einer M3U-Datei eine Playlist an und ordnet die Einträge den Titeln der Bibliothek zu. */
    suspend fun importM3u(name: String, text: String, uid: String? = null): ImportResult {
        val entries = M3u.parse(text)
        val all = dao.allTracks()
        val byFile = all.groupBy { it.fileName.lowercase() }
        val byKey = all.groupBy { M3u.norm(it.artist) + "|" + M3u.norm(it.title) }
        val byTitle = all.groupBy { M3u.norm(it.title) }

        val ids = entries.mapNotNull { e ->
            val candidates = byFile[e.fileName.lowercase()].orEmpty()
            val match = when {
                candidates.size == 1 -> candidates[0]
                candidates.size > 1 -> candidates.firstOrNull { t ->
                    e.folderName.isNotBlank() && t.folderPath.endsWith(e.folderName, ignoreCase = true)
                } ?: candidates[0]
                else -> null
            }
            match ?: e.extTitle?.let { ext ->
                val artist = M3u.norm(ext.substringBefore(" - ", ""))
                val title = M3u.norm(ext.substringAfter(" - "))
                byKey["$artist|$title"]?.firstOrNull()
                    ?: byTitle[title]?.let { list ->
                        // gleicher Titel: Interpret muss passen (enthalten) oder der Titel ist eindeutig
                        list.firstOrNull { artist.isNotBlank() && (M3u.norm(it.artist).contains(artist) || artist.contains(M3u.norm(it.artist))) }
                            ?: list.singleOrNull()
                    }
            }
        }.map { it.id }.distinct()

        // Eine Datei namens „mag ich“ füllt die automatische „Mag ich“-Playlist statt eine neue anzulegen.
        if (M3u.norm(name).replace(" ", "") == "magich") {
            val existing = dao.trackIdsOfPlaylist(AppDatabase.LIKED_ID).toSet()
            // Reihenfolge der Datei beibehalten: erster Eintrag steht oben
            ids.filter { it !in existing }.asReversed().forEach { setLiked(it, true) }
            return ImportResult("Mag ich", ids.size, entries.size)
        }

        var finalName = name.trim().ifBlank { "Import" }
        if (dao.playlistsByName(finalName).isNotEmpty()) finalName += " (Import)"
        val playlist = if (uid != null) Playlist(name = finalName, uid = uid) else Playlist(name = finalName)
        val id = dao.insertPlaylist(playlist)
        dao.insertEntries(ids.mapIndexed { i, t -> PlaylistEntry(id, t, i + 1L) })
        syncOffline()
        changed()
        return ImportResult(finalName, ids.size, entries.size)
    }

    companion object {
        const val UNKNOWN_ARTIST = "Unbekannter Interpret"
    }
}
