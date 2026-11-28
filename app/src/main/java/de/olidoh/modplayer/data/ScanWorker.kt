package de.olidoh.modplayer.data

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import de.olidoh.modplayer.ModplayerApp
import de.olidoh.modplayer.auth.NotSignedInException
import de.olidoh.modplayer.container
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Liest die Bibliothek im Hintergrund ein. Läuft als Vordergrund-Job weiter, wenn die App
 * geschlossen wird, und macht nach einem Verbindungsabbruch automatisch weiter, sobald wieder Netz da ist.
 * Bereits gelesene Tags bleiben erhalten, es wird nur nachgeholt, was noch fehlt.
 */
class ScanWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = coroutineScope {
        val repo = applicationContext.container.repo
        val full = inputData.getBoolean(KEY_FULL, true)
        val progress = launch {
            repo.scan.collectLatest { s ->
                when (s) {
                    is ScanState.Running -> notify("Bibliothek wird eingelesen", "${s.tracks} Titel in ${s.folders} Ordnern", 0, 0)
                    is ScanState.ReadingTags -> notify("Interpreten und Titel werden gelesen", "${s.done} von ${s.total}", s.done, s.total)
                    else -> {}
                }
            }
        }
        try {
            repo.runScan(full)
            Result.success()
        } catch (e: NotSignedInException) {
            repo.setScanState(ScanState.Failed(e.message ?: "Nicht angemeldet"))
            Result.failure()
        } catch (e: IOException) {
            if (e is de.olidoh.modplayer.onedrive.GraphException && e.code in 400..499 && e.code != 429) {
                repo.setScanState(ScanState.Failed(e.message ?: "OneDrive-Fehler"))
                Result.failure()
            } else {
                repo.setScanState(ScanState.Waiting("Verbindung unterbrochen. Das Einlesen geht automatisch weiter, sobald wieder Netz da ist."))
                Result.retry()
            }
        } catch (e: Exception) {
            if (isStopped) Result.retry()
            else {
                repo.setScanState(ScanState.Failed(e.message ?: e.javaClass.simpleName))
                Result.failure()
            }
        } finally {
            progress.cancel()
        }
    }

    private suspend fun notify(title: String, text: String, done: Int, total: Int) {
        val n = NotificationCompat.Builder(applicationContext, ModplayerApp.DOWNLOAD_CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setProgress(total, done, total == 0)
            .setOngoing(true)
            .setSilent(true)
            .build()
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, n)
        }
        runCatching { setForeground(info) }
    }

    companion object {
        private const val WORK_NAME = "library-scan"
        private const val KEY_FULL = "full"
        private const val NOTIFICATION_ID = 43

        fun enqueue(context: Context, full: Boolean, restart: Boolean) {
            val request = OneTimeWorkRequestBuilder<ScanWorker>()
                .setInputData(workDataOf(KEY_FULL to full))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            // „Neu einlesen“ ersetzt einen laufenden Job; automatische Starts lassen ihn weiterlaufen
            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME, if (restart) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, request,
            )
        }
    }
}
