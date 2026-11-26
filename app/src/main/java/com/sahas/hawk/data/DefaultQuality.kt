package com.sahas.hawk.data

/**
 * The quality Hawk uses without asking. Stored as a small key:
 * "ask", "max", "v:<resolution>", "a:m4a" or "a:mp3:<kbps>".
 */
object DefaultQuality {
    const val ASK = "ask"
    const val MAX = "max"

    val choices: List<Pair<String, String>> = listOf(
        ASK to "Ask every time",
        MAX to "Maximum available",
        "v:2160" to "2160p · 4K",
        "v:1440" to "1440p · 2K",
        "v:1080" to "1080p · Full HD",
        "v:720" to "720p · HD",
        "v:480" to "480p",
        "v:360" to "360p",
        "a:m4a" to "Audio · M4A",
        "a:mp3:320" to "Audio · MP3 320 kbps",
        "a:mp3:192" to "Audio · MP3 192 kbps",
        "a:mp3:128" to "Audio · MP3 128 kbps",
    )

    fun label(key: String): String = choices.firstOrNull { it.first == key }?.second
        ?: key.removePrefix("v:").toIntOrNull()?.let { "${it}p" }
        ?: "Ask every time"

    /** The key that would reproduce [option] next time, or null if it can't be a default (photos). */
    fun keyFor(option: DownloadOption): String? = when (val spec = option.spec) {
        is Spec.Video -> spec.maxHeight?.let { "v:$it" } ?: MAX
        is Spec.Audio -> if (spec.format == "m4a") "a:m4a" else "a:mp3:${spec.bitrateK ?: 192}"
        is Spec.Direct -> null
    }

    /**
     * Resolves the saved default against what a link actually offers. A specific resolution means
     * "that, or the closest one below it"; null means the user wants to be asked.
     */
    /** Position within [options] (all of one kind) that best matches [key], or null for no match. */
    fun indexIn(options: List<DownloadOption>, key: String?): Int? {
        if (key == null || options.isEmpty()) return null
        fun res(o: DownloadOption) = o.title.takeWhile(Char::isDigit).toIntOrNull()
        val index = when {
            key == MAX -> 0
            key.startsWith("v:") -> {
                val target = key.removePrefix("v:").toIntOrNull() ?: return null
                options.indexOfFirst { (res(it) ?: 0) <= target }.takeIf { it >= 0 } ?: options.lastIndex
            }
            else -> options.indexOfFirst { keyFor(it) == key }
        }
        return index.takeIf { it >= 0 }
    }

    fun pick(info: MediaInfo, key: String): DownloadOption? {
        if (key == ASK) return null
        val videos = info.options.filter { it.kind == MediaKind.VIDEO }
        val audios = info.options.filter { it.kind == MediaKind.AUDIO }
        // Photo posts only ever have one choice.
        if (videos.isEmpty() && audios.isEmpty()) return info.options.firstOrNull()
        return when {
            key == MAX -> videos.firstOrNull()
            key.startsWith("v:") -> {
                val target = key.removePrefix("v:").toIntOrNull() ?: Int.MAX_VALUE
                fun res(o: DownloadOption) = o.title.takeWhile(Char::isDigit).toIntOrNull()
                // Options are listed best-first; an unlabelled "Best quality" entry is the only one there is.
                videos.firstOrNull { (res(it) ?: 0) <= target } ?: videos.lastOrNull()
            }
            key.startsWith("a:") -> audios.firstOrNull { keyFor(it) == key } ?: audios.firstOrNull()
            else -> null
        } ?: info.options.firstOrNull()
    }
}
