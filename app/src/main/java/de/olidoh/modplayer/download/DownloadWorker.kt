package de.olidoh.modplayer.download

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import de.olidoh.modplayer.ModplayerApp
import de.olidoh.modplayer.container
import java.io.File

/** Hält die Offline-Kopien der Titel aus Offline-Playlists aktuell. */
class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val c = applicationContext.container
        val dao = c.dao
        val dir = offlineDir(applicationContext)

        // Aufräumen: Dateien, die keine Offline-Playlist mehr braucht
        val wanted = dao.offlineTrackIds().toSet()
        for (t in dao.downloadedTracks()) {
            if (t.id !in wanted) {
                t.localPath?.let { File(it).delete() }
                dao.setLocalPath(t.id, null)
            }
        }

        val todo = dao.tracksToDownload()
        if (todo.isEmpty()) return Result.success()

        var failures = 0
        todo.forEachIndexed { index, track ->
            if (isStopped) return Result.retry()
            updateForeground(index, todo.size, track.title)
            try {
                val ext = track.fileName.substringAfterLast('.', "mp3")
                val target = File(dir, "${track.id}.$ext")
                if (!target.exists()) c.graph.download(track.id, target)
                dao.setLocalPath(track.id, target.absolutePath)
            } catch (e: Exception) {
                failures++
            }
        }
        return if (failures > 0) Result.retry() else Result.success()
    }

    private suspend fun updateForeground(done: Int, total: Int, title: String) {
        val notification = NotificationCompat.Builder(applicationContext, ModplayerApp.DOWNLOAD_CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Offline-Titel werden geladen (${done + 1}/$total)")
            .setContentText(title)
            .setProgress(total, done, false)
            .setOngoing(true)
            .setSilent(true)
            .build()
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
        // Kann fehlschlagen, wenn die App im Hintergrund ist; dann läuft der Download normal weiter.
        runCatching { setForeground(info) }
    }

    companion object {
        private const val WORK_NAME = "offline-sync"
        private const val NOTIFICATION_ID = 42

        fun offlineDir(context: Context): File = File(context.filesDir, "offline").apply { mkdirs() }

        fun enqueue(context: Context, wifiOnly: Boolean) {
            val request = OneTimeWorkRequestBuilder<DownloadWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                        .build()
                )
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, request)
        }
    }
}
