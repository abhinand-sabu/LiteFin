package dev.litefin.data.api

import kotlinx.serialization.Serializable

@Serializable
data class UserData(val PlaybackPositionTicks: Long = 0, val Played: Boolean = false, val LastPlayedDate: String? = null)

@Serializable
data class Stream(
    val Type: String, val Index: Int, val DisplayTitle: String? = null,
    val Language: String? = null, val Codec: String? = null,
    val Profile: String? = null, val BitDepth: Int? = null, val Height: Int? = null,
    val BitRate: Int? = null, val IsTextSubtitleStream: Boolean? = null, val IsExternal: Boolean = false
) {
    val label get() = DisplayTitle ?: listOfNotNull(Language, Codec).joinToString(" · ").ifBlank { "Track $Index" }
}

@Serializable
data class Source(val Id: String, val MediaStreams: List<Stream>? = null, val Size: Long? = null, val Bitrate: Int? = null)

enum class Quality(val title: String, val height: Int, val bitrate: Int) {
    Original("Max", 0, 0),
    FullHD("8 Mb/s", 1080, 8000000),
    HD("4 Mb/s", 720, 4000000),
    SD("2 Mb/s", 540, 2000000),
    Low("1 Mb/s", 480, 1000000),
    Mobile("500 Kb/s", 360, 500000),
    Saver("250 Kb/s", 240, 250000)
}

@Serializable
data class PreviewGrid(val Width: Int = 0, val Height: Int = 0, val TileWidth: Int = 0,
    val TileHeight: Int = 0, val ThumbnailCount: Int = 0, val Interval: Int = 0)

@Serializable
data class Item(
    val MediaStreams: List<Stream>? = null,
    val MediaSources: List<Source>? = null,
    val Id: String,
    val Name: String = "",
    val Type: String = "",
    val Container: String? = null,
    val CollectionType: String? = null,
    val Overview: String? = null,
    val ProductionYear: Int? = null,
    val RunTimeTicks: Long? = null,
    val UserData: UserData? = null,
    val SeriesId: String? = null,
    val SeriesName: String? = null,
    val SeasonId: String? = null,
    val ParentIndexNumber: Int? = null,
    val IndexNumber: Int? = null,
    val ParentLogoItemId: String? = null,
    val ParentLogoImageTag: String? = null,
    val ParentBackdropItemId: String? = null,
    val ParentBackdropImageTags: List<String>? = null,
    val BackdropImageTags: List<String>? = null,
    val ImageTags: Map<String,String>? = null,
    val Trickplay: Map<String, Map<String, PreviewGrid>>? = null
) {
    val sourceId get() = MediaSources?.firstOrNull()?.Id ?: Id
    val streams get() = MediaSources?.firstOrNull()?.MediaStreams ?: MediaStreams.orEmpty()
    val position get() = (UserData?.PlaybackPositionTicks ?: 0) / 10_000
    val minutes get() = RunTimeTicks?.takeIf { it > 0 }?.let { "${it / 600_000_000} min" }.orEmpty()
    val code get() = if (Type == "Episode")
        "S${(ParentIndexNumber ?: 0).toString().padStart(2,'0')}E${(IndexNumber ?: 0).toString().padStart(2,'0')}"
        else ""
    val progress get() = (position * 10_000f / (RunTimeTicks ?: 1).coerceAtLeast(1)).coerceIn(0f,1f)
}

@Serializable internal data class Items(val Items: List<Item>, val TotalRecordCount: Int? = null)
@Serializable internal data class Auth(val AccessToken: String, val User: Item)
@Serializable internal data class Login(val Username: String, val Pw: String)
@Serializable internal data class PublicInfo(val Id: String)
@Serializable internal data class Report(
    val ItemId: String, val MediaSourceId: String, val PlaySessionId: String,
    val PositionTicks: Long, val IsPaused: Boolean, val CanSeek: Boolean = true,
    val PlayMethod: String = "DirectPlay"
)

data class Home(val resume: List<Item>, val next: List<Item>, val libraries: List<Item>)
data class Page(val list: List<Item>, val more: Boolean)

@Serializable internal data class DownloadUser(val Policy: DownloadPolicy)
@Serializable internal data class DownloadPolicy(
    val EnableContentDownloading: Boolean = false, val EnableVideoPlaybackTranscoding: Boolean = false
)
