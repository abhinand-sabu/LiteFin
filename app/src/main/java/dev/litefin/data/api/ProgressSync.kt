package dev.litefin.data.api

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.work.*
import dev.litefin.data.prefs.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.*
import kotlinx.serialization.json.Json
import java.util.UUID
import java.util.concurrent.TimeUnit

@Serializable
internal data class Checkpoint(val report: Report, val process: String?, val savedAt: Long)

internal class ProgressSync(private val context: Context, private val account: String) {
    private val prefix = "pending.$account."
    private fun key(id: String) = stringPreferencesKey(prefix + id)
    private fun bookmark(id: String) = longPreferencesKey("position.$account.$id")
    suspend fun position(id: String) = context.store.data.first()[bookmark(id)]

    suspend fun pending() = context.store.data.first().asMap()
        .filterKeys { it.name.startsWith(prefix) }.values.map { Json.decodeFromString<Checkpoint>(it as String) }

    fun schedule(delay: Long = 0) {
        val work = OneTimeWorkRequestBuilder<ProgressWorker>()
            .setInputData(workDataOf("account" to account))
            .setInitialDelay(delay, TimeUnit.SECONDS)
            .setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.SECONDS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("progress.$account", ExistingWorkPolicy.REPLACE, work)
    }

    suspend fun checkpoint(report: Report, path: String) {
        val stopped = path == "/Stopped"
        val value = Checkpoint(report, if (stopped) null else processId, System.currentTimeMillis())
        context.store.edit {
            it[key(report.ItemId)] = Json.encodeToString(value)
            it[bookmark(report.ItemId)] = report.PositionTicks / 10_000
        }
        if (path.isEmpty() || stopped) schedule(if (stopped) 8 else 30)
    }

    suspend fun acknowledge(report: Report) {
        context.store.edit {
            val k = key(report.ItemId)
            val current = it[k]?.let { raw -> Json.decodeFromString<Checkpoint>(raw) }
            if (current?.report == report && current.process == null) it.remove(k)
        }
    }

    suspend fun flush(api: Jellyfin): Boolean {
        var pending = false
        for ((key, raw) in context.store.data.first().asMap()) {
            if (!key.name.startsWith(prefix)) continue
            val saved = Json.decodeFromString<Checkpoint>(raw as String)
            if (saved.process == processId) {
                pending = true
                continue
            }
            val event = saved.report
            val last = try { api.detail(event.ItemId).UserData?.LastPlayedDate }
            catch (e: HttpError) {
                if (e.status != 404) throw e
                context.store.edit {
                    val k = stringPreferencesKey(key.name)
                    if (it[k] == raw) it.remove(k)
                }
                continue
            }
            if (context.store.data.first()[stringPreferencesKey(key.name)] != raw) continue
            if (shouldReplay(saved.savedAt, last)) api.sendReport("/Stopped", event)
            context.store.edit {
                val k = stringPreferencesKey(key.name)
                if (it[k] == raw) it.remove(k)
            }
        }
        return pending
    }

    companion object {
        val processId = UUID.randomUUID().toString()
        val network = Mutex()
    }
}

internal fun shouldReplay(savedAt: Long, date: String?): Boolean {
    val server = date?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() }
    return server == null || server <= savedAt + 2000
}

class ProgressWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val store = SessionStore(applicationContext)
        return try {
            val session = store.read() ?: return Result.success()
            if (session.account != inputData.getString("account")) return Result.success()
            val sync = ProgressSync(applicationContext, session.account)
            val pendingReports = sync.pending()
            if (pendingReports.isEmpty()) return Result.success()
            if (pendingReports.all { it.process == ProgressSync.processId }) return Result.retry()
            val api = connect(session.primary, session.fallback, store.deviceId(), session)
            val pending = ProgressSync.network.withLock { sync.flush(api) }
            if (pending) Result.retry() else Result.success()
        } catch (e: CancellationException) { throw e }
        catch (e: HttpError) { if (e.status in listOf(401,403,404)) Result.failure() else Result.retry() }
        catch (_: java.io.IOException) { Result.retry() }
    }
}
