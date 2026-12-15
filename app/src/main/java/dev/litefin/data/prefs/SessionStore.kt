package dev.litefin.data.prefs

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal val Context.store by preferencesDataStore("session")

data class Session(val primary: String, val fallback: String, val user: String, val token: String)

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
        // Upgrade old installs in one transaction. Never fall back to writing plaintext.
        val p = context.store.edit { data ->
            val old = data.remove(token)
            if (old != null && data[encryptedKey] == null) {
                val session = Session(data[primary] ?: return@edit, data[fallback].orEmpty(),
                    data[user] ?: return@edit, old)
                data[encryptedKey] = TokenCipher().seal(session)
            }
        }
        val session = Session(p[primary] ?: return@withContext null, p[fallback].orEmpty(),
            p[user] ?: return@withContext null, "")
        val encoded = p[encryptedKey] ?: return@withContext null
        session.copy(token = TokenCipher().open(session, encoded))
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
