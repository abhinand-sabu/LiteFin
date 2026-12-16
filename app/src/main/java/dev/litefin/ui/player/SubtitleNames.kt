package dev.litefin.ui.player

private val extension = Regex("""(?i)\.(srt|vtt|ssa|ass|sub|smi|ttml)$""")
private val release = Regex("""(?i)\b(2160p|1080[pi]|720p|480p|web[ .-]?(dl|rip)|bluray|b[dr]rip|hdtv|x26[45]|h[ .]?26[45]|hevc|avc|10bit|eac3|aac|amzn|webrip|remux)\b.*""")

internal fun subtitleName(raw: String?, fallback: String = "Subtitle"): String {
    val base = raw.orEmpty().substringAfterLast('/').substringAfterLast('\\')
    val label = base.replace(extension, "").replace(Regex("""[._]+"""), " ")
        .replace(release, "").replace(Regex("""\s+"""), " ").trim(' ', '-', '·')
    val tags = listOf("SDH", "Forced", "English").filter {
        base.contains(it, true) && !label.contains(it, true)
    }
    return (listOf(label.ifBlank { fallback }) + tags).joinToString(" · ")
}
