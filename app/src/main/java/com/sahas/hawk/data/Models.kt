package com.sahas.hawk.data

import org.json.JSONArray
import org.json.JSONObject

enum class Platform(val label: String, val color: Long) {
    YOUTUBE("YouTube", 0xFFFF0033),
    TIKTOK("TikTok", 0xFF12B5AE),
    INSTAGRAM("Instagram", 0xFFE1306C),
    FACEBOOK("Facebook", 0xFF1877F2),
    OTHER("Web", 0xFF8A93A6);

    companion object {
        fun from(url: String): Platform {
            val host = runCatching { java.net.URI(url.trim()).host.orEmpty().lowercase() }.getOrDefault("")
            return when {
                host.endsWith("youtube.com") || host.endsWith("youtu.be") ||
                    host.endsWith("youtube-nocookie.com") -> YOUTUBE
                host.endsWith("tiktok.com") -> TIKTOK
                host.endsWith("instagram.com") || host.endsWith("instagr.am") -> INSTAGRAM
                host.endsWith("facebook.com") || host.endsWith("fb.watch") ||
                    host.endsWith("fb.com") -> FACEBOOK
                else -> OTHER
            }
        }
    }
}

enum class MediaKind { VIDEO, AUDIO, IMAGE }

/** What exactly to download. Serializable so a download can be retried after a restart. */
sealed interface Spec {
    /** [maxHeight] null means "the best there is". */
    data class Video(val maxHeight: Int?) : Spec

    /** [format] is "mp3" or "m4a"; [bitrateK] only applies to mp3. */
    data class Audio(val format: String, val bitrateK: Int?) : Spec

    /** Direct media files (photos, or the videos inside a mixed carousel). */
    data class Direct(val urls: List<String>, val referer: String) : Spec

    fun toJson(): JSONObject = when (this) {
        is Video -> JSONObject().put("t", "video").put("h", maxHeight ?: 0)
        is Audio -> JSONObject().put("t", "audio").put("f", format).put("b", bitrateK ?: 0)
        is Direct -> JSONObject().put("t", "direct").put("u", JSONArray(urls)).put("r", referer)
    }

    companion object {
        fun fromJson(o: JSONObject): Spec = when (o.optString("t")) {
            "audio" -> Audio(o.optString("f", "mp3"), o.optInt("b").takeIf { it > 0 })
            "direct" -> {
                val arr = o.optJSONArray("u") ?: JSONArray()
                Direct(List(arr.length()) { arr.getString(it) }, o.optString("r"))
            }
            else -> Video(o.optInt("h").takeIf { it > 0 })
        }
    }
}

data class DownloadOption(
    val kind: MediaKind,
    val title: String,
    val subtitle: String,
    val sizeBytes: Long?,
    val spec: Spec,
)

data class MediaInfo(
    val url: String,
    val platform: Platform,
    val title: String,
    val uploader: String?,
    val thumbnail: String?,
    val durationSec: Long?,
    val itemCount: Int,
    val options: List<DownloadOption>,
)

enum class Status { QUEUED, RUNNING, DONE, FAILED, CANCELED }

data class DownloadItem(
    val id: String,
    val url: String,
    val platform: Platform,
    val title: String,
    val thumbnail: String?,
    val kind: MediaKind,
    val label: String,
    val spec: Spec,
    val createdAt: Long,
    val status: Status = Status.QUEUED,
    val progress: Float = 0f,
    val etaSec: Long = 0,
    val stage: String? = null,
    val error: String? = null,
    val files: List<SavedFile> = emptyList(),
) {
    val active get() = status == Status.QUEUED || status == Status.RUNNING

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("url", url).put("platform", platform.name).put("title", title)
        .put("thumbnail", thumbnail ?: "").put("kind", kind.name).put("label", label)
        .put("spec", spec.toJson()).put("createdAt", createdAt).put("status", status.name)
        .put("error", error ?: "")
        .put("files", JSONArray(files.map { JSONObject().put("u", it.uri).put("m", it.mime).put("s", it.size) }))

    companion object {
        fun fromJson(o: JSONObject): DownloadItem {
            val files = o.optJSONArray("files") ?: JSONArray()
            return DownloadItem(
                id = o.getString("id"),
                url = o.getString("url"),
                platform = runCatching { Platform.valueOf(o.getString("platform")) }.getOrDefault(Platform.OTHER),
                title = o.optString("title"),
                thumbnail = o.optString("thumbnail").ifBlank { null },
                kind = runCatching { MediaKind.valueOf(o.getString("kind")) }.getOrDefault(MediaKind.VIDEO),
                label = o.optString("label"),
                spec = Spec.fromJson(o.getJSONObject("spec")),
                createdAt = o.optLong("createdAt"),
                status = runCatching { Status.valueOf(o.getString("status")) }.getOrDefault(Status.FAILED),
                error = o.optString("error").ifBlank { null },
                files = List(files.length()) {
                    val f = files.getJSONObject(it)
                    SavedFile(f.getString("u"), f.optString("m"), f.optLong("s"))
                },
            )
        }
    }
}

data class SavedFile(val uri: String, val mime: String, val size: Long)

fun formatBytes(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.2f GB".format(bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> "%.1f MB".format(bytes / (1L shl 20).toDouble())
    bytes >= 1L shl 10 -> "%.0f KB".format(bytes / (1L shl 10).toDouble())
    else -> "$bytes B"
}

fun formatDuration(sec: Long): String {
    val h = sec / 3600
    val m = (sec % 3600) / 60
    val s = sec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

private val urlRegex = Regex("""https?://[^\s<>"']+""")

/** Share sheets often send "Some title https://…" — pull out just the link. */
fun extractUrl(text: String?): String? =
    text?.let { urlRegex.find(it)?.value?.trimEnd('.', ',', ')', ']') }
