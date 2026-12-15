package dev.litefin.data.api

import android.content.Context
import androidx.datastore.preferences.core.*
import dev.litefin.data.prefs.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.*
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

@Serializable
internal data class ProviderLogin(val key: String, val username: String, val password: String)

private val providerHttp = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS)
    .followRedirects(false).followSslRedirects(false).build()
private const val BASE = "https://api.opensubtitles.com/api/v1"

internal fun parseMatches(body: String): List<RemoteSubtitle> =
    Json.parseToJsonElement(body).jsonObject["data"]!!.jsonArray.flatMap { row ->
        val a = row.jsonObject["attributes"]!!.jsonObject
        a["files"]!!.jsonArray.mapNotNull { file ->
            val id = file.jsonObject["file_id"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
            RemoteSubtitle(id.toString(), file.jsonObject["file_name"]?.jsonPrimitive?.contentOrNull,
                "OpenSubtitles", "srt", Forced = a["foreign_parts_only"]?.jsonPrimitive?.booleanOrNull,
                MachineTranslated = a["machine_translated"]?.jsonPrimitive?.booleanOrNull,
                AiTranslated = a["ai_translated"]?.jsonPrimitive?.booleanOrNull,
                DownloadCount = a["download_count"]?.jsonPrimitive?.intOrNull)
        }
    }

internal class DirectSubs(private val context: Context, account: String) {
    private val pref = stringPreferencesKey("opensubs.$account")
    private val binding = Session(BASE, "", account, "")

    suspend fun enabled() = context.store.data.first()[pref] != null
    suspend fun clear() { context.store.edit { it.remove(pref) } }
    suspend fun configure(login: ProviderLogin) = withContext(Dispatchers.IO) {
        authenticate(login)
        val encrypted = TokenCipher().seal(binding.copy(token = Json.encodeToString(login)))
        context.store.edit { it[pref] = encrypted }
        Unit
    }

    private suspend fun credentials(): ProviderLogin {
        val data = context.store.data.first()[pref] ?: error("Missing provider account")
        return Json.decodeFromString(TokenCipher().open(binding, data))
    }

    private fun call(login: ProviderLogin, url: String, payload: JsonObject? = null, token: String? = null): String {
        val request = Request.Builder().url(url).header("Api-Key", login.key)
            .header("User-Agent", "LiteFin v${dev.litefin.BuildConfig.VERSION_NAME}")
            .header("Accept", "application/json")
        if (token != null) request.header("Authorization", "Bearer $token")
        if (payload != null) request.post(payload.toString().toRequestBody("application/json".toMediaType()))
        return providerHttp.newCall(request.build()).execute().use {
            if (!it.isSuccessful) throw HttpError(it.code)
            val source = it.body?.source() ?: throw IOException()
            if (source.request(4L * 1024 * 1024 + 1)) throw IOException()
            source.readUtf8()
        }
    }

    private fun authenticate(login: ProviderLogin): String {
        val response = call(login, "$BASE/login", buildJsonObject {
            put("username", login.username)
            put("password", login.password)
        })
        return Json.parseToJsonElement(response).jsonObject["token"]!!.jsonPrimitive.content
    }

    suspend fun search(item: Item, code: String) = withContext(Dispatchers.IO) {
        val url = "$BASE/subtitles".toHttpUrl().newBuilder()
            .addQueryParameter("query", item.SeriesName ?: item.Name)
            .addQueryParameter("languages", code)
        item.ParentIndexNumber?.let { url.addQueryParameter("season_number", it.toString()) }
        item.IndexNumber?.let { url.addQueryParameter("episode_number", it.toString()) }
        parseMatches(call(credentials(), url.build().toString()))
    }

    suspend fun fetch(track: RemoteSubtitle) = withContext(Dispatchers.IO) {
        val login = credentials()
        val result = call(login, "$BASE/download", buildJsonObject {
            put("file_id", track.Id.toInt())
            put("sub_format", "srt")
        }, authenticate(login))
        val url = Json.parseToJsonElement(result).jsonObject["link"]!!.jsonPrimitive.content.toHttpUrl()
        require(url.isHttps && (url.host == "opensubtitles.com" || url.host.endsWith(".opensubtitles.com")))
        // Never send the API key, JWT or Jellyfin credentials to a file link.
        providerHttp.newCall(Request.Builder().url(url).build()).execute().use {
            if (!it.isSuccessful) throw HttpError(it.code)
            val source = it.body?.source() ?: throw IOException()
            if (source.request(4L * 1024 * 1024 + 1)) throw IOException()
            source.readByteArray()
        }
    }
}
