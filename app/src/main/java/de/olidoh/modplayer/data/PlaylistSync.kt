package de.olidoh.modplayer.data

import androidx.room.withTransaction
import de.olidoh.modplayer.auth.AuthManager
import de.olidoh.modplayer.auth.NotSignedInException
import de.olidoh.modplayer.onedrive.GraphClient
import de.olidoh.modplayer.onedrive.GraphException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class SyncFile(
    val version: Int = 1,
    val playlists: List<SyncPlaylist> = emptyList(),
    val stations: List<SyncStation> = emptyList(),
    val deleted: List<SyncDeletion> = emptyList(),
)

@Serializable
data class SyncPlaylist(val uid: String, val name: String, val type: Int, val updatedAt: Long, val tracks: List<String>)

@Serializable
data class SyncStation(
    val uid: String,
    val name: String,
    val streamUrl: String,
    val homepage: String = "",
    val favicon: String = "",
    val tags: String = "",
    val country: String = "",
    val position: Long = 0,
    val radioBrowserId: String? = null,
    val updatedAt: Long,
)

@Serializable
data class SyncDeletion(val uid: String, val deletedAt: Long)

sealed interface SyncState {
    data object Idle : SyncState
    data object Running : SyncState
    data class Done(val time: Long) : SyncState
    data class Failed(val message: String) : SyncState
    /** Die Anmeldung stammt von vor dem Abgleich und hat noch keine Berechtigung für den App-Ordner. */
    data object NeedsLogin : SyncState
}

/**
 * Gleicht Playlists, „Mag ich“ und Radiosender über die Datei OneDrive/Apps/modplayer/playlists.json ab.
 * Pro Playlist bzw. Sender gewinnt die zuletzt geänderte Fassung; Löschungen werden mit übertragen.
 */
class PlaylistSync(
    private val db: AppDatabase,
    private val dao: MusicDao,
    private val graph: GraphClient,
    private val auth: AuthManager,
    private val settings: Settings,
    private val scope: CoroutineScope,
    private val onLocalChanged: () -> Unit,
) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }
    private val mutex = Mutex()
    private var pending: Job? = null

    private val _state = MutableStateFlow<SyncState>(
        if (settings.lastSync > 0) SyncState.Done(settings.lastSync) else SyncState.Idle
    )
    val state: StateFlow<SyncState> = _state

    /** Abgleich kurz nach einer Änderung (mehrere Änderungen werden zusammengefasst). */
    fun requestSync(delayMs: Long = 4000) {
        if (!settings.syncEnabled.value) return
        pending?.cancel()
        pending = scope.launch {
            delay(delayMs)
            syncNow()
        }
    }

    suspend fun syncNow() = mutex.withLock {
        if (!settings.syncEnabled.value || !auth.signedIn.value) return@withLock
        // Ohne eingelesene Bibliothek würden Playlists beim Abgleich leer erscheinen.
        if (dao.trackCountOnce() == 0) return@withLock
        _state.value = SyncState.Running
        try {
            val remote = graph.readAppFile(FILE_NAME)
                ?.let { runCatching { json.decodeFromString<SyncFile>(it) }.getOrNull() }
                ?: SyncFile()
            val merged = merge(local = buildLocal(), remote = remote)
            if (applyLocal(merged)) onLocalChanged()
            if (merged != normalize(remote)) graph.writeAppFile(FILE_NAME, json.encodeToString(merged))
            val now = System.currentTimeMillis()
            settings.lastSync = now
            _state.value = SyncState.Done(now)
        } catch (e: GraphException) {
            _state.value = if (e.code == 401 || e.code == 403) SyncState.NeedsLogin
            else SyncState.Failed(e.message ?: "Fehler ${e.code}")
        } catch (e: NotSignedInException) {
            _state.value = SyncState.NeedsLogin
        } catch (e: Exception) {
            _state.value = SyncState.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    private suspend fun buildLocal(): SyncFile = SyncFile(
        playlists = dao.allPlaylists().filter { it.type != PlaylistType.TOP }.map {
            SyncPlaylist(it.uid, it.name, it.type, it.updatedAt, dao.trackIdsOfPlaylist(it.id))
        },
        stations = dao.allStations().map {
            SyncStation(it.uid, it.name, it.streamUrl, it.homepage, it.favicon, it.tags, it.country, it.position, it.uuid, it.updatedAt)
        },
        deleted = dao.allDeletions().map { SyncDeletion(it.uid, it.deletedAt) },
    )

    private fun normalize(f: SyncFile) = f.copy(
        version = 1,
        playlists = f.playlists.sortedBy { it.uid },
        stations = f.stations.sortedBy { it.uid },
        deleted = f.deleted.sortedBy { it.uid },
    )

    /** Bei gleichem Zeitstempel gewinnt OneDrive, damit nur lokal fehlende Titel nicht verloren gehen. */
    private fun merge(local: SyncFile, remote: SyncFile): SyncFile {
        val cutoff = System.currentTimeMillis() - TOMBSTONE_MS
        val deletions = (remote.deleted + local.deleted)
            .groupBy { it.uid }
            .mapValues { (_, v) -> v.maxOf { it.deletedAt } }

        fun <T> winners(items: List<T>, uid: (T) -> String, updated: (T) -> Long): List<T> =
            items.groupBy(uid).values
                .map { group -> group.maxBy(updated) } // maxBy nimmt bei Gleichstand das erste (= OneDrive)
                .filter { item -> uid(item) == AppDatabase.LIKED_UID || (deletions[uid(item)] ?: Long.MIN_VALUE) < updated(item) }

        val playlists = winners(remote.playlists + local.playlists, { it.uid }, { it.updatedAt })
        val stations = winners(remote.stations + local.stations, { it.uid }, { it.updatedAt })
        val alive = (playlists.map { it.uid } + stations.map { it.uid }).toSet()
        val deleted = deletions
            .filter { (uid, time) -> uid !in alive && time > cutoff }
            .map { (uid, time) -> SyncDeletion(uid, time) }
        return normalize(SyncFile(1, playlists, stations, deleted))
    }

    /** Überträgt das Ergebnis in die lokale Datenbank. Gibt true zurück, wenn sich etwas geändert hat. */
    private suspend fun applyLocal(merged: SyncFile): Boolean = db.withTransaction {
        var changed = false
        val keepPlaylists = merged.playlists.map { it.uid }.toSet()
        val keepStations = merged.stations.map { it.uid }.toSet()

        for (p in merged.playlists) {
            if (p.uid == AppDatabase.TOP_UID) continue
            val existing = if (p.uid == AppDatabase.LIKED_UID) dao.playlistById(AppDatabase.LIKED_ID) else dao.playlistByUid(p.uid)
            val id = when {
                existing == null -> {
                    changed = true
                    dao.insertPlaylist(Playlist(name = p.name, type = PlaylistType.USER, uid = p.uid, updatedAt = p.updatedAt))
                }
                existing.updatedAt != p.updatedAt || existing.name != p.name -> {
                    dao.setPlaylistMeta(existing.id, p.name, p.updatedAt)
                    existing.id
                }
                else -> existing.id
            }
            val known = p.tracks.chunked(500).flatMap { dao.existingTrackIds(it) }.toSet()
            val wanted = p.tracks.filter { it in known }.distinct()
            if (dao.trackIdsOfPlaylist(id) != wanted) {
                changed = true
                dao.clearEntries(id)
                // „Mag ich“ nutzt fallende Positionen, damit Neues oben steht; die Reihenfolge bleibt gleich.
                val base = if (id == AppDatabase.LIKED_ID) -wanted.size.toLong() - 1 else 0L
                dao.insertEntries(wanted.mapIndexed { i, t -> PlaylistEntry(id, t, base + i + 1) })
            }
        }
        for (p in dao.allPlaylists()) {
            if (p.type == PlaylistType.USER && p.uid !in keepPlaylists) {
                dao.deletePlaylist(p.id); changed = true
            }
        }

        for (s in merged.stations) {
            val existing = dao.stationByUid(s.uid)
            val station = RadioStation(
                id = existing?.id ?: 0,
                uuid = s.radioBrowserId,
                name = s.name,
                streamUrl = s.streamUrl,
                homepage = s.homepage,
                favicon = s.favicon,
                tags = s.tags,
                country = s.country,
                position = s.position,
                uid = s.uid,
                updatedAt = s.updatedAt,
            )
            if (existing != station) {
                dao.upsertStation(station); changed = true
            }
        }
        for (s in dao.allStations()) {
            if (s.uid !in keepStations) {
                dao.deleteStation(s.id); changed = true
            }
        }

        dao.upsertDeletions(merged.deleted.map { Deletion(it.uid, it.deletedAt) })
        dao.pruneDeletions(System.currentTimeMillis() - TOMBSTONE_MS)
        changed
    }

    companion object {
        const val FILE_NAME = "playlists.json"
        private const val TOMBSTONE_MS = 180L * 24 * 60 * 60 * 1000
    }
}
