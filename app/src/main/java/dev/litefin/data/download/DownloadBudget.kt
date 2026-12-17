package dev.litefin.data.download

import android.os.SystemClock
import kotlinx.coroutines.delay

// One paced queue across all original-file workers, with no catch-up burst after idle.
internal class BytePacer {
    private var nextUs = 0L
    @Synchronized fun reserve(nowMs: Long, bytes: Int, rate: Int): Long {
        val start = maxOf(nowMs * 1000, nextUs)
        nextUs = start + bytes * 1_000_000L / rate
        return (start - nowMs * 1000 + 999) / 1000
    }
}

internal object DownloadBudget {
    val queue = kotlinx.coroutines.sync.Semaphore(1)
    val pauses = java.util.concurrent.ConcurrentHashMap.newKeySet<java.util.UUID>()
    private val pacer = BytePacer()
    @Volatile var streaming = false
    suspend fun pace(bytes: Int, limit: Int) {
        delay(pacer.reserve(SystemClock.elapsedRealtime(), bytes, if (streaming) 1_000_000 else limit * 1_000_000))
    }
}
