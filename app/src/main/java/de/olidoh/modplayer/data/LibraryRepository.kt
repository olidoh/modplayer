package de.olidoh.modplayer.data

import android.content.Context
import de.olidoh.modplayer.download.DownloadWorker
import de.olidoh.modplayer.onedrive.DriveItem
import de.olidoh.modplayer.onedrive.GraphClient
import de.olidoh.modplayer.radio.RadioBrowserStation
import de.olidoh.modplayer.widget.PlayerWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger

sealed interface ScanState {
    data object Idle : ScanState
    data class Running(val folders: Int, val tracks: Int) : ScanState
    /** Interpret/Titel werden aus den Dateien gelesen, weil OneDrive sie nicht liefert. */
    data class ReadingTags(val done: Int, val total: Int) : ScanState
    data class Done(val tracks: Int, val imports: List<String> = emptyList()) : ScanState
    data class Failed(val message: String) : ScanState
    /** Verbindung weg: das Einlesen geht automatisch weiter, sobald wieder Netz da ist. */
    data class Waiting(val message: String) : ScanState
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

    /** Startet das Einlesen als Hintergrundarbeit, die Netzaussetzer übersteht und danach weitermacht. */
    fun startScan(restart: Boolean = true) {
        if (settings.folder.value == null) return
        ScanWorker.enqueue(context, full = true, restart = restart)
    }

    /** Für bestehende Bibliotheken nach dem Update: Tags nachlesen, ohne alles neu einzulesen. */
    fun startTagScan() = ScanWorker.enqueue(context, full = false, restart = false)

    internal fun setScanState(s: ScanState) { _scan.value = s }

    /** Die eigentliche Arbeit; läuft im [ScanWorker]. Wirft IOException bei Verbindungsproblemen. */
    suspend fun runScan(full: Boolean) {
        if (!full) {
            if (dao.countNeedingTags(UNKNOWN_ARTIST) == 0) return
            readMissingTags()
            _scan.value = ScanState.Done(dao.trackCountOnce())
            return
        }
        val folder = settings.folder.value ?: return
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
                    GraphClient.isAudio(item) -> batch += item.toTrack(id, path, scanTime, existing[item.id])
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
        readMissingTags()
        val imports = playlistFiles.mapNotNull { f -> runCatching { importOneDriveM3u(f) }.getOrNull() }
            .map { r ->
                "„${r.name}“: ${r.matched} von ${r.total} Titeln zugeordnet" +
                    if (r.missing.isEmpty()) "" else "\nNicht gefunden:\n" + r.missing.joinToString("\n") { "• $it" }
            }
        _scan.value = ScanState.Done(count, imports)
        syncOffline()
        requestSync()
    }

    private fun DriveItem.toTrack(folderId: String, path: String, scanTime: Long, old: Track?): Track {
        val a = audio
        val baseName = name.substringBeforeLast('.')
        val localPath = old?.localPath?.takeIf { File(it).exists() }
        val added = createdDateTime?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
            ?: old?.addedAt?.takeIf { it > 0 } ?: scanTime
        val graphArtist = a?.artist?.takeIf { it.isNotBlank() } ?: a?.albumArtist?.takeIf { it.isNotBlank() }
        // OneDrive liefert keine Tags, aber wir haben sie früher schon aus der Datei gelesen: behalten
        if (graphArtist == null && old != null && old.tagsRead) {
            return old.copy(fileName = name, size = size, folderPath = path, parentId = folderId,
                localPath = localPath, lastSeen = scanTime, addedAt = added)
        }
        val fromName = if (graphArtist == null) TagReader.fromFileName(name) else null
        return Track(
            id = id,
            fileName = name,
            title = a?.title?.takeIf { it.isNotBlank() } ?: fromName?.second ?: baseName,
            artist = graphArtist ?: fromName?.first ?: UNKNOWN_ARTIST,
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
            localPath = localPath,
            lastSeen = scanTime,
            addedAt = added,
            // Ohne Tags von OneDrive lesen wir die Datei selbst (readMissingTags)
            tagsRead = graphArtist != null && (a?.duration ?: 0) > 0,
        )
    }

    /**
     * Liest Tags direkt aus den Dateien, wenn OneDrive keine geliefert hat
     * (bei vielen Konten ist die Audio-Info von OneDrive leer). Holt dabei auch eingebettete Cover.
     */
    suspend fun readMissingTags() = coroutineScope {
        val todo = dao.tracksNeedingTags(UNKNOWN_ARTIST)
        if (todo.isEmpty()) return@coroutineScope
        val coverDir = File(context.filesDir, "covers").apply { mkdirs() }
        val done = AtomicInteger(0)
        val failuresInRow = AtomicInteger(0)
        val gate = Semaphore(4)
        _scan.value = ScanState.ReadingTags(0, todo.size)
        todo.map { t ->
            launch(Dispatchers.IO) {
                gate.withPermit {
                    val source = t.localPath?.takeIf { File(it).exists() }
                        ?: runCatching { graph.downloadUrl(t.id) }.getOrNull()
                    val tags = source?.let { TagReader.read(it) }
                    if (tags == null) {
                        // Vermutlich Verbindungsproblem: nicht als gelesen markieren, beim nächsten Lauf erneut.
                        // Viele Fehler hintereinander: abbrechen, der Hintergrundjob setzt später fort.
                        if (failuresInRow.incrementAndGet() >= 15) throw IOException("Verbindung zu OneDrive unterbrochen")
                    } else {
                        failuresInRow.set(0)
                        val updated = t.copy(
                            title = tags.title ?: t.title,
                            artist = tags.artist ?: tags.albumArtist ?: t.artist,
                            album = tags.album ?: t.album,
                            albumArtist = tags.albumArtist ?: t.albumArtist,
                            genre = tags.genre ?: t.genre,
                            trackNo = tags.trackNo.takeIf { it > 0 } ?: t.trackNo,
                            discNo = tags.discNo.takeIf { it > 0 } ?: t.discNo,
                            year = tags.year.takeIf { it > 0 } ?: t.year,
                            durationMs = tags.durationMs.takeIf { it > 0 } ?: t.durationMs,
                            tagsRead = true,
                        )
                        dao.upsertTracks(listOf(updated))
                        tags.picture?.let { pic ->
                            val f = File(coverDir, "${t.id}.jpg")
                            if (f.length() == 0L) runCatching { f.writeBytes(pic); File(coverDir, "${t.id}.none").delete() }
                        }
                    }
                    _scan.value = ScanState.ReadingTags(done.incrementAndGet(), todo.size)
                }
            }
        }.joinAll()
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

    /**
     * Titel aus „Mag ich Deluxe“ nur kurz angehört (übersprungen): wieder aus der Liste nehmen.
     * Dazu werden seine gezählten Wiedergaben verworfen; hört man ihn später wieder richtig, kommt er zurück.
     */
    suspend fun dropFromTopIfListed(trackId: String) {
        if (trackId !in dao.trackIdsOfPlaylist(AppDatabase.TOP_ID)) return
        dao.deletePlaysOf(trackId)
        refreshTop()
    }

    /** Baut „Mag ich Deluxe“ neu auf: die 100 meistgehörten Titel der letzten 30 Tage. */
    suspend fun refreshTop() {
        val since = now - 30L * 24 * 60 * 60 * 1000
        dao.prunePlays(now - 90L * 24 * 60 * 60 * 1000)
        val ids = dao.topTrackIds(since, 100)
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
    /**
     * Offline-Dateien abgleichen. Nicht mehr benötigte Dateien (Titel aus allen Offline-Playlists entfernt,
     * Playlist gelöscht oder nicht mehr offline) werden sofort vom Handy gelöscht, auch ohne WLAN;
     * neue Titel lädt der Download-Job, sobald das Netz passt.
     */
    fun syncOffline() {
        scope.launch { runCatching { cleanupOffline() } }
        DownloadWorker.enqueue(context, settings.wifiOnly.value)
    }

    suspend fun cleanupOffline() = DownloadWorker.cleanup(context, dao)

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

    data class ImportResult(val name: String, val matched: Int, val total: Int, val missing: List<String> = emptyList())

    /** Importiert eine M3U-Datei aus dem OneDrive-Musikordner (einmal pro Datei; „erneut importieren“ setzt das zurück). */
    private suspend fun importOneDriveM3u(item: DriveItem): ImportResult? {
        val uid = "m3u-${item.id}"
        if (uid in settings.importedM3u()) return null
        if (dao.allDeletions().any { it.uid == uid }) {
            settings.markM3uImported(uid)
            return null
        }
        val text = M3u.decode(graph.fileBytes(item.id))
        val result = importM3u(item.name.substringBeforeLast('.'), text, uid)
        settings.markM3uImported(uid)
        return result
    }

    private data class Prepared(val track: Track, val artist: String, val title: String, val file: String, val path: String)

    /** Sucht den passendsten Titel der Bibliothek für einen Playlist-Eintrag. */
    private fun findTrack(e: M3u.Entry, lib: List<Prepared>, byFile: Map<String, List<Track>>): Track? {
        val candidates = byFile[e.fileName.lowercase()].orEmpty()
        if (candidates.size == 1) return candidates[0]
        if (candidates.size > 1) {
            return candidates.firstOrNull { t -> e.folderName.isNotBlank() && t.folderPath.endsWith(e.folderName, ignoreCase = true) }
                ?: candidates[0]
        }
        val ext = e.extTitle ?: e.fileName.substringBeforeLast('.')
        val hasArtist = " - " in ext
        val artistFull = if (hasArtist) M3u.norm(ext.substringBefore(" - ")) else ""
        val title = M3u.norm(if (hasArtist) ext.substringAfter(" - ") else ext)
        if (title.isBlank()) return null
        // Erster genannter Interpret („A & B“, „A, B“, „A feat. B“ → A)
        val artist = M3u.norm(ext.substringBefore(" - ", "").split(Regex(",|&| x | X | feat\\.? | ft\\.? ", RegexOption.IGNORE_CASE)).first())

        fun artistOk(p: Prepared): Boolean = artist.isBlank() ||
            p.artist.contains(artist) || (p.artist.isNotBlank() && artistFull.contains(p.artist)) ||
            p.file.contains(artist) || p.path.contains(artist)

        var best: Track? = null
        var bestScore = 0
        for (p in lib) {
            val score = when {
                p.title == title && artistOk(p) -> 100
                p.title == title -> 70
                title.length >= 4 && (p.title.startsWith(title) || title.startsWith(p.title) && p.title.length >= 4) && artistOk(p) -> 60
                title.length >= 4 && p.file.contains(title) && artistOk(p) -> 55
                else -> 0
            }
            if (score > bestScore) { bestScore = score; best = p.track }
        }
        // Nur über den Titel (ohne passenden Interpreten) nur, wenn er eindeutig ist
        if (bestScore == 70 && lib.count { it.title == title } > 1) return null
        return best
    }

    /** Legt aus dem Inhalt einer M3U-Datei eine Playlist an (oder aktualisiert sie) und ordnet die Einträge der Bibliothek zu. */
    suspend fun importM3u(name: String, text: String, uid: String? = null): ImportResult {
        val entries = M3u.parse(text)
        val all = dao.allTracks()
        val byFile = all.groupBy { it.fileName.lowercase() }
        val lib = all.map {
            Prepared(it, M3u.norm(it.artist), M3u.norm(it.title), M3u.norm(it.fileName.substringBeforeLast('.')), M3u.norm(it.folderPath))
        }

        val missing = mutableListOf<String>()
        val ids = entries.mapNotNull { e ->
            findTrack(e, lib, byFile) ?: run { missing += (e.extTitle ?: e.fileName); null }
        }.map { it.id }.distinct()

        // Eine Datei namens „mag ich“ füllt die automatische „Mag ich“-Playlist statt eine neue anzulegen.
        if (M3u.norm(name).replace(" ", "") == "magich") {
            val existing = dao.trackIdsOfPlaylist(AppDatabase.LIKED_ID).toSet()
            // Reihenfolge der Datei beibehalten: erster Eintrag steht oben
            ids.filter { it !in existing }.asReversed().forEach { setLiked(it, true) }
            return ImportResult("Mag ich", ids.size, entries.size, missing)
        }

        val existing = uid?.let { dao.playlistByUid(it) }
        val id: Long
        val finalName: String
        if (existing != null) {
            // Erneuter Import derselben Datei: Inhalt ersetzen
            id = existing.id
            finalName = existing.name
            dao.clearEntries(id)
            dao.touchPlaylist(id, now)
        } else {
            var n = name.trim().ifBlank { "Import" }
            if (dao.playlistsByName(n).isNotEmpty()) n += " (Import)"
            finalName = n
            id = dao.insertPlaylist(if (uid != null) Playlist(name = n, uid = uid) else Playlist(name = n))
        }
        dao.insertEntries(ids.mapIndexed { i, t -> PlaylistEntry(id, t, i + 1L) })
        syncOffline()
        changed()
        return ImportResult(finalName, ids.size, entries.size, missing)
    }

    /** M3U-Dateien beim nächsten Einlesen erneut importieren. */
    fun reimportM3u() {
        settings.clearImportedM3u()
        startScan()
    }

    companion object {
        const val UNKNOWN_ARTIST = "Unbekannter Interpret"
    }
}
