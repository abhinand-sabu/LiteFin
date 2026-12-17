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

    private val episodes = stringPreferencesKey("episodes.$account")
    suspend fun episodes() = context.store.data.first()[episodes]?.let {
        Json.decodeFromString<List<EpisodeStart>>(it)
    }.orEmpty()

    private val movies = stringPreferencesKey("movies.$account")
    suspend fun movies(): List<MovieBookmark> = context.store.data.first()[movies]?.let {
        Json.decodeFromString<List<MovieBookmark>>(it)
    }.orEmpty()

    suspend fun checkpoint(report: Report, path: String, item: Item?) {
        val stopped = path == "/Stopped"
        val value = Checkpoint(report, if (stopped) null else processId, System.currentTimeMillis())
        context.store.edit {
            if (item?.Type == "Movie") {
                val old = it[movies]?.let { raw -> Json.decodeFromString<List<MovieBookmark>>(raw) }.orEmpty()
                it[movies] = Json.encodeToString(updatedMovies(old, item, report.PositionTicks / 10000, value.savedAt))
            }
            // Short sessions can be absent from both Resume and DatePlayed.
            if (item?.Type == "Episode" && item.SeriesId != null && report.PositionTicks >= 100_000_000L) {
                val old = it[episodes]?.let { raw -> Json.decodeFromString<List<EpisodeStart>>(raw) }.orEmpty()
                val position = report.PositionTicks / 10000
                val duration = (item.RunTimeTicks ?: 0L) / 10000
                val finished = duration > 0 && position >= duration * .90
                val start = EpisodeStart(item.Id, item.SeriesId, item.ParentIndexNumber, item.IndexNumber,
                    value.savedAt, if (finished) 0 else position, finished)
                it[episodes] = Json.encodeToString((listOf(start) + old.filterNot { e -> e.series == start.series }).take(12))
            }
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

@Serializable
internal data class MovieBookmark(val id: String, val ms: Long, val savedAt: Long)

internal fun updatedMovies(old: List<MovieBookmark>, item: Item, position: Long, now: Long): List<MovieBookmark> {
    val duration = (item.RunTimeTicks ?: 0L) / 10000
    if (item.Type != "Movie" || duration <= 0) return old
    val remaining = old.filterNot { it.id == item.Id }
    return when {
        position >= duration * .90 -> remaining
        position < 10000 -> old
        else -> (listOf(MovieBookmark(item.Id, position, now)) + remaining).take(12)
    }
}

internal fun Item.withBookmark(mark: MovieBookmark?): Item {
    if (Type != "Movie" || mark == null || mark.id != Id || position > 0 ||
        !shouldReplay(mark.savedAt, UserData?.LastPlayedDate)) return this
    val duration = (RunTimeTicks ?: 0L) / 10000
    if (mark.ms !in 10000L until (duration * .90).toLong()) return this
    return copy(UserData = (UserData ?: dev.litefin.data.api.UserData()).copy(
        PlaybackPositionTicks = mark.ms * 10000, Played = false))
}
