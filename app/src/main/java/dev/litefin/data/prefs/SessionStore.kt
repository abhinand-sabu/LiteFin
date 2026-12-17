package dev.litefin.data.prefs

import android.content.Context
import dev.litefin.data.api.normalize
import dev.litefin.data.api.repairPort
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal val Context.store by preferencesDataStore("session")

data class Session(val primary: String, val fallback: String, val user: String, val token: String,
                   internal val storageAlias: String? = null)

internal fun Session.repairAddresses(): Session {
    fun fix(value: String): String {
        if (repairPort(value) == value) return value
        return runCatching { normalize(value) }.getOrDefault(value)
    }
    val corrected = fix(primary)
    return copy(primary = corrected, fallback = fix(fallback),
        storageAlias = if (corrected != primary) account else storageAlias)
}

class SessionStore(private val context: Context) {
    private val browseKey = stringPreferencesKey("browsingOrientation")
    private val playKey = stringPreferencesKey("playbackOrientation")

    private val settings = stringPreferencesKey("preferences")
    suspend fun preferences(): Preferences {
        val p = context.store.data.first()
        return readPreferences(p[settings], p[browseKey], p[playKey])
    }

    suspend fun savePreferences(value: Preferences) {
        context.store.edit { it[settings] = Json.encodeToString(value) }
    }

    private val device = stringPreferencesKey("deviceId")
    private val primary = stringPreferencesKey("primary")
    private val fallback = stringPreferencesKey("fallback")
    private val user = stringPreferencesKey("userId")
    private val token = stringPreferencesKey("accessToken")

    suspend fun deviceId() = context.store.edit {
        if (it[device] == null) it[device] = UUID.randomUUID().toString()
    }[device]!!

    private val encryptedKey = stringPreferencesKey("token.aead.v1")

    suspend fun read(): Session? = withContext(Dispatchers.IO) {
        // Authenticate the original addresses before changing the token binding.
        // A single edit also protects against a concurrent worker or sign-out.
        var result: Session? = null
        context.store.edit { data ->
            val original = Session(data[primary] ?: return@edit, data[fallback].orEmpty(),
                data[user] ?: return@edit, "")
            val cipher = TokenCipher()
            val encoded = data[encryptedKey]
            val secret = if (encoded != null) cipher.open(original, encoded) else data[token] ?: return@edit
            val repaired = original.copy(token = secret).repairAddresses()
            val alias = stringPreferencesKey("accountAlias.${repaired.hostAccount}")
            if (repaired.storageAlias != null) data[alias] = repaired.storageAlias
            if (encoded == null || original.primary != repaired.primary || original.fallback != repaired.fallback) {
                data[primary] = repaired.primary
                data[fallback] = repaired.fallback
                data[encryptedKey] = cipher.seal(repaired)
            }
            data.remove(token)
            result = repaired.copy(storageAlias = data[alias])
        }
        result
    }

    suspend fun save(s: Session?) = withContext(Dispatchers.IO) {
        val encrypted = s?.let { TokenCipher().seal(it) }
        context.store.edit {
            it.remove(token)
            if (s == null) {
                it.remove(primary)
                it.remove(fallback)
                it.remove(user)
                it.remove(encryptedKey)
            } else {
                it[primary] = s.primary
                it[fallback] = s.fallback
                it[user] = s.user
                it[encryptedKey] = requireNotNull(encrypted)
            }
        }
    }
}
