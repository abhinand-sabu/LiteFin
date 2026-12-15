package dev.litefin.data.api

import kotlinx.serialization.Serializable

@Serializable
data class RemoteSubtitle(
    val Id: String,
    val Name: String? = null,
    val ProviderName: String? = null,
    val Format: String? = null,
    val ThreeLetterISOLanguageName: String? = null,
    val IsHashMatch: Boolean? = null,
    val Forced: Boolean? = null,
    val HearingImpaired: Boolean? = null,
    val CommunityRating: Float? = null,
    val DownloadCount: Int? = null,
    val MachineTranslated: Boolean? = null,
    val AiTranslated: Boolean? = null
) {
    val normalizedFormat get() = Format.orEmpty().lowercase().removePrefix(".")
    val supported get() = normalizedFormat in setOf("srt","subrip","vtt","webvtt","ssa","ass")
    val translated get() = MachineTranslated == true || AiTranslated == true
}

fun rankSubtitles(results: List<RemoteSubtitle>, language: String): List<RemoteSubtitle> =
    results.filter { it.supported && it.Id.isNotBlank() && it.Id != "." && it.Id != ".." &&
        (it.ThreeLetterISOLanguageName.isNullOrBlank() || it.ThreeLetterISOLanguageName.equals(language, true)) }
        .distinctBy { it.Id }
        .sortedWith(compareBy<RemoteSubtitle> { it.Forced == true }
            .thenByDescending { it.IsHashMatch == true }
            .thenBy { it.translated }
            .thenByDescending { it.CommunityRating ?: 0f }
            .thenByDescending { it.DownloadCount ?: 0 })
