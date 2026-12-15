package dev.litefin.ui.player

import android.util.AtomicFile
import dev.litefin.data.api.RemoteSubtitle
import java.io.*
import java.util.UUID
import kotlinx.serialization.json.Json

/** One validated subtitle per account and item, shared by streaming and local playback. */
internal class CaptionCache(root: File, account: String, item: String) {
    private val dir = File(root, "online-captions")
    private val file = AtomicFile(File(dir, UUID.nameUUIDFromBytes("$account/$item".toByteArray()).toString()))

    fun read() = runCatching {
        DataInputStream(file.openRead()).use { input ->
            val track = Json.decodeFromString<RemoteSubtitle>(input.readUTF())
            track to parseRemote(track, input.readBytes())
        }
    }.getOrNull()

    fun forget() = file.delete()

    fun save(track: RemoteSubtitle, bytes: ByteArray) {
        dir.mkdirs()
        val out = file.startWrite()
        try {
            DataOutputStream(out).apply {
                writeUTF(Json.encodeToString(track))
                write(bytes)
                flush()
            }
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
        dir.listFiles()?.filter { it.name.length == 36 }?.sortedByDescending { it.lastModified() }
            ?.drop(40)?.forEach { it.delete() }
    }
}
