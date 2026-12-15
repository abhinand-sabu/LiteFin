package dev.litefin.data.prefs

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import java.util.UUID
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.store by preferencesDataStore("session")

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

    suspend fun read(): Session? {
        val p = context.store.data.first()
        return Session(p[primary] ?: return null, p[fallback].orEmpty(),
            p[user] ?: return null, p[token] ?: return null)
    }

    suspend fun save(s: Session?) {
        context.store.edit {
            if (s == null) {
                it.remove(primary)
                it.remove(fallback)
                it.remove(user)
                it.remove(token)
            } else {
                it[primary] = s.primary
                it[fallback] = s.fallback
                it[user] = s.user
                it[token] = s.token
            }
        }
    }
}
