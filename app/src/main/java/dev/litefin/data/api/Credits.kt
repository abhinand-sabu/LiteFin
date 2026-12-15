package dev.litefin.data.api

import kotlinx.serialization.Serializable

// Keep credits out of the download catalog and the hot playback path.
data class TitleDetails(val item: Item, val info: TitleInfo)

@Serializable
data class Credit(
    val Name: String = "",
    val Id: String? = null,
    val Role: String? = null,
    val Type: String? = null,
    val PrimaryImageTag: String? = null
) {
    val performer get() = Type in setOf("Actor", "GuestStar", "VoiceActor")
    val description get() = Role?.takeIf { it.isNotBlank() } ?: when (Type) {
        "GuestStar" -> "Guest star"
        "VoiceActor" -> "Voice actor"
        else -> Type.orEmpty()
    }
}

@Serializable
data class TitleInfo(
    val People: List<Credit>? = null,
    val Genres: List<String>? = null,
    val CommunityRating: Double? = null,
    val CriticRating: Double? = null,
    val OfficialRating: String? = null,
    val Studios: List<Credit>? = null,
    val ProductionLocations: List<String>? = null,
    val Status: String? = null,
    val Taglines: List<String>? = null,
    val PremiereDate: String? = null,
    val EndDate: String? = null,
    val OriginalTitle: String? = null
) {
    val credits get() = People.orEmpty().filter { it.Name.isNotBlank() }
        .distinctBy { Triple(it.Id ?: it.Name, it.Type, it.Role) }
        .sortedByDescending { it.performer }
}
