package dev.litefin.data.api

internal data class HomeRows(val hero: List<Item>, val continuing: List<Item>,
                             val next: List<Item>, val recent: List<Item>)

internal fun homeRows(resume: List<Item>, next: List<Item>, recent: List<Item>, count: Int = 3): HomeRows {
    // Preserve Jellyfin's recency order. Another episode of the same series is still a distinct video.
    val seen = mutableSetOf<String>()
    val active = resume.filter { seen.add(it.Id) }
    val upcoming = next.filter { seen.add(it.Id) }
    val series = (active + upcoming).mapNotNull { it.SeriesId }.toSet()
    val additions = recent.filter { it.Id !in series && seen.add(it.Id) }
    return if (active.isEmpty()) HomeRows(additions.take(count), emptyList(), upcoming, additions.drop(count))
    else HomeRows(active.take(count), active.drop(count), upcoming, additions)
}
