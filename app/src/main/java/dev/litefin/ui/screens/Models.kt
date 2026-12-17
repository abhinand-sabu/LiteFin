package dev.litefin.ui.screens

import android.app.Application
import androidx.compose.runtime.*
import androidx.lifecycle.*
import dev.litefin.data.api.*
import dev.litefin.data.prefs.*
import kotlinx.coroutines.*

private fun Exception.messageForUser() = when {
    this is java.security.GeneralSecurityException -> "Saved credentials unavailable. Please sign in again."
    this is HttpError && status == 401 -> "Sign-in failed or session expired. Check your credentials."
    this is HttpError && status == 403 -> "Your account doesn’t have access to this item."
    this is HttpError && status == 404 -> "Item unavailable. Refresh your library and try again."
    this is java.net.SocketTimeoutException -> "Jellyfin took too long to respond. Check Wi-Fi or Tailscale and retry."
    this is java.net.UnknownHostException -> "Server name unavailable. Check DNS or your VPN."
    this is java.net.ConnectException -> "Can’t reach Jellyfin. Check your network and server port."
    this is HttpError -> "Server returned HTTP $status."
    this is IllegalArgumentException && this !is kotlinx.serialization.SerializationException ->
        "Enter a full http:// or https:// server address."
    else -> "Couldn’t load Jellyfin. Check the server address and connection."
}

class SessionModel(app: Application) : AndroidViewModel(app) {
    private val store = SessionStore(app)
    var api by mutableStateOf<Jellyfin?>(null)
        private set
    var busy by mutableStateOf(true)
    var error by mutableStateOf<String?>(null)
    var saved by mutableStateOf<Session?>(null)

    var offline by mutableStateOf(false)
        private set

    private fun useServer(server: Jellyfin, disconnected: Boolean = false) {
        val sync = ProgressSync(getApplication(), server.account)
        server.sync = sync
        sync.schedule()
        offline = disconnected
        api = server
    }

    var restoring by mutableStateOf(true)
        private set
    var preferences by mutableStateOf(Preferences())
        private set

    fun update(value: Preferences) {
        preferences = value
        viewModelScope.launch {
            try { store.savePreferences(value) }
            catch (_: java.io.IOException) { error = "Couldn’t save preferences." }
        }
    }

    init { restore() }

    private fun runTask(task: suspend () -> Unit) {
        busy = true
        error = null
        viewModelScope.launch {
            try { task() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.messageForUser() }
            finally { busy = false; restoring = false }
        }
    }

    fun restore() = runTask {
        restoring = true
        preferences = store.preferences()
        saved = store.read()
        saved?.let {
            val device = store.deviceId()
            try { useServer(connect(it.primary, it.fallback, device, it)) }
            catch (_: java.io.IOException) { useServer(Jellyfin(it.primary, device, it), true) }
        }
    }

    fun login(url: String, secondary: String, name: String, password: String) = runTask {
        val primary = normalize(url)
        val fallback = if (secondary.isBlank()) "" else normalize(secondary)
        val device = store.deviceId()
        val server = connect(primary, fallback, device)
        val session = server.login(primary, fallback, name.trim(), password)
        store.save(session)
        val stored = requireNotNull(store.read())
        saved = stored
        useServer(Jellyfin(server.base, device, stored, server.connectedId))
    }

    var networkRevision by mutableIntStateOf(0)
        private set

    suspend fun networkChanged() {
        val current = api ?: return
        val session = saved ?: return
        if (offline) {
            val live = try { connect(session.primary, session.fallback, store.deviceId(), session) }
                catch (_: java.io.IOException) { return }
            if (api !== current || saved != session) return
            useServer(live)
        } else if (!current.reconnect() || api !== current) return
        networkRevision++
    }

    fun logout() = runTask {
        saved?.let { androidx.work.WorkManager.getInstance(getApplication()).cancelAllWorkByTag("files.${it.account}") }
        saved?.let { DirectSubs(getApplication(), it.account).clear() }
        store.save(null)
        api?.close()
        api = null
        saved = null
    }

    override fun onCleared() { api?.close() }
}

class ContentModel<T> : ViewModel() {
    var value by mutableStateOf<T?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    private var job: Job? = null
    private var lastKey: Any? = null
    fun matches(key: Any) = lastKey == key

    fun load(key: Any, force: Boolean = false, retain: Boolean = false, fetch: suspend () -> T) {
        if (!force && lastKey == key) return
        job?.cancel()
        if (!retain && key != lastKey) value = null
        lastKey = key
        error = null
        loading = true
        job = viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.Default) { fetch() }
                ensureActive()
                value = result
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.messageForUser() }
            finally { if (isActive) loading = false }
        }
    }
}
