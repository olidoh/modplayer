package de.olidoh.modplayer.onedrive

import android.content.Context
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.key.Keyer
import coil.request.Options
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** Cover eines Titels: erst das eingebettete Bild der Datei, sonst das Ordnerbild (z. B. folder.jpg). */
data class Cover(val itemId: String, val parentId: String = "")

/** Lädt Cover von OneDrive und speichert sie dauerhaft auf dem Gerät. */
class CoverStore(context: Context, private val graph: GraphClient) {
    val dir: File = File(context.filesDir, "covers").apply { mkdirs() }
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val parallel = Semaphore(4)

    private fun file(id: String) = File(dir, "$id.jpg")
    private fun missFile(id: String) = File(dir, "$id.none")

    /** Bereits geladenes Cover, ohne Netzwerk. */
    fun cached(cover: Cover): File? =
        file(cover.itemId).takeIf { it.length() > 0 }
            ?: cover.parentId.takeIf { it.isNotBlank() }?.let { file(it) }?.takeIf { it.length() > 0 }

    suspend fun get(cover: Cover): File? {
        cached(cover)?.let { return it }
        own(cover.itemId)?.let { return it }
        if (cover.parentId.isNotBlank()) own(cover.parentId)?.let { return it }
        return null
    }

    private suspend fun own(id: String): File? {
        val f = file(id)
        val miss = missFile(id)
        if (f.length() > 0) return f
        if (miss.exists() && System.currentTimeMillis() - miss.lastModified() < RETRY_MS) return null
        val lock = locks.getOrPut(id) { Mutex() }
        return lock.withLock {
            if (f.length() > 0) return@withLock f
            parallel.withPermit {
                val url = runCatching { graph.thumbnailUrl(id) }.getOrNull()
                if (url == null) {
                    miss.createNewFile(); miss.setLastModified(System.currentTimeMillis())
                    null
                } else {
                    runCatching { graph.downloadPlain(url, f) }
                    f.takeIf { it.length() > 0 }
                }
            }
        }
    }

    private companion object {
        const val RETRY_MS = 7L * 24 * 60 * 60 * 1000
    }
}

class CoverKeyer : Keyer<Cover> {
    override fun key(data: Cover, options: Options): String = "cover:${data.itemId}"
}

class CoverFetcher(private val data: Cover, private val store: CoverStore) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val file = store.get(data) ?: throw IOException("Kein Cover")
        return SourceResult(
            source = ImageSource(file.toOkioPath(), FileSystem.SYSTEM),
            mimeType = null,
            dataSource = DataSource.DISK,
        )
    }

    class Factory(private val store: () -> CoverStore) : Fetcher.Factory<Cover> {
        override fun create(data: Cover, options: Options, imageLoader: ImageLoader): Fetcher = CoverFetcher(data, store())
    }
}
