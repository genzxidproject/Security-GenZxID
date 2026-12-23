package com.example.data.transfer

import android.content.Context
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.example.data.worker.SftpUploadWorker
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex

// Separate WorkRequests allow cancellation without cancelling the next batch.
// The lock keeps transfers sequential while each request owns its notification and destination.
internal object UploadCoordinator {
    val lock = Mutex()
    private var observer: Job? = null

    @Synchronized fun observe(context: Context) {
        if (observer?.isActive == true) return
        val app = context.applicationContext
        observer = CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            DownloadNotifications.clearStale(app)
            TransferStore(app).use { store ->
                WorkManager.getInstance(app).getWorkInfosByTagFlow(SftpUploadWorker.TAG)
                    .map { work -> work.associate { it.id to it.state } }
                    .distinctUntilChanged()
                    .collect { states ->
                        val finished = states.filterValues { it.isFinished }.mapKeys { it.key.toString() }
                        store.read().filter { it.active }.forEach { batch ->
                            val state = finished[batch.workId] ?: return@forEach
                            store.finishInterrupted(batch.id, state == WorkInfo.State.CANCELLED, UploadIssue.UNKNOWN.name)
                        }
                        TransferNotifications.clearStale(app, states.filterValues { it == WorkInfo.State.RUNNING }.keys)
                        store.publishResults(finished.keys)
                    }
            }
        }
    }
}
