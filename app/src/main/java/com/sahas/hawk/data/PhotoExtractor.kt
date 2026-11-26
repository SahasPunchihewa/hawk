package com.sahas.hawk.data

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.math.BigInteger
import java.util.concurrent.TimeUnit

object Http {
    const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    /** Keeps cookies for the lifetime of the process (TikTok hands out a visitor token on first hit). */
    private val jar = object : CookieJar {
        private val store = HashMap<String, MutableList<Cookie>>()

        @Synchronized
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            val list = store.getOrPut(url.topPrivateDomain() ?: url.host) { mutableListOf() }
            list.removeAll { old -> cookies.any { it.name == old.name } }
            list.addAll(cookies)
        }

        @Synchronized
        override fun loadForRequest(url: HttpUrl): List<Cookie> =
            store[url.topPrivateDomain() ?: url.host].orEmpty().filter { it.matches(url) }
    }

    val client: OkHttpClient = OkHttpClient.Builder()
        .cookieJar(jar)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    fun get(url: String, headers: Map<String, String> = emptyMap()): String {
        val req = Request.Builder().url(url).header("User-Agent", UA)
            .header("Accept-Language", "en-US,en;q=0.9")
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            return resp.body?.string().orEmpty()
        }
    }
}

/**
 * yt-dlp only deals in video and audio. Photo posts (TikTok slideshows, Instagram photos and
 * carousels) are resolved here to direct file URLs instead.
 */
object PhotoExtractor {

    fun isPhotoCandidate(url: String, platform: Platform): Boolean = when (platform) {
        Platform.TIKTOK -> "/photo/" in url
        Platform.INSTAGRAM -> Regex("""instagram\.com/(?:[^/]+/)?p/""").containsMatchIn(url)
        else -> false
    }

    /** Returns null when the post has no photos we can reach. */
    fun extract(url: String, platform: Platform): MediaInfo? = when (platform) {
        Platform.TIKTOK -> tiktok(url)
        Platform.INSTAGRAM -> instagram(url)
        else -> null
    }

    // ---- TikTok -------------------------------------------------------------------------

    private val tiktokData = Regex(
        """<script[^>]+id="__UNIVERSAL_DATA_FOR_REHYDRATION__"[^>]*>(.*?)</script>""",
        RegexOption.DOT_MATCHES_ALL,
    )

    private fun tiktok(url: String): MediaInfo? {
        val html = Http.get(url)
        val json = tiktokData.find(html)?.groupValues?.get(1) ?: return null
        val item = JSONObject(json).optJSONObject("__DEFAULT_SCOPE__")
            ?.optJSONObject("webapp.video-detail")
            ?.optJSONObject("itemInfo")?.optJSONObject("itemStruct") ?: return null
        val images = item.optJSONObject("imagePost")?.optJSONArray("images") ?: return null
        val urls = (0 until images.length()).mapNotNull { i ->
            images.getJSONObject(i).optJSONObject("imageURL")?.optJSONArray("urlList")
                ?.optString(0)?.takeIf { it.isNotBlank() }
        }
        if (urls.isEmpty()) return null
        val author = item.optJSONObject("author")?.optString("uniqueId")?.takeIf { it.isNotBlank() }
        return photoInfo(
            url, Platform.TIKTOK,
            title = item.optString("desc").ifBlank { "TikTok photos" },
            uploader = author?.let { "@$it" },
            urls = urls, videoCount = 0,
            referer = "https://www.tiktok.com/",
        )
    }

    // ---- Instagram ----------------------------------------------------------------------

    private val igShortcode = Regex("""instagram\.com/(?:[^/]+/)?(?:p|reel|reels|tv)/([A-Za-z0-9_-]+)""")
    private const val IG_APP_ID = "936619743392459"

    private fun instagram(url: String): MediaInfo? {
        val code = igShortcode.find(url)?.groupValues?.get(1) ?: return null
        if (Account.INSTAGRAM.signedIn) {
            runCatching { instagramApi(url, code) }.getOrNull()?.let { return it }
        }
        return instagramEmbed(url, code)
    }

    /** Signed-in path: full-resolution photos and videos, in carousel order. */
    private fun instagramApi(url: String, code: String): MediaInfo? {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        var pk = BigInteger.ZERO
        for (c in code.take(11)) pk = pk * BigInteger.valueOf(64) + BigInteger.valueOf(alphabet.indexOf(c).toLong())
        val cookies = Account.INSTAGRAM.cookies.orEmpty()
        val csrf = cookies.split(';').map { it.trim() }.firstOrNull { it.startsWith("csrftoken=") }
            ?.substringAfter('=').orEmpty()
        val body = Http.get(
            "https://www.instagram.com/api/v1/media/$pk/info/",
            mapOf(
                "Cookie" to cookies, "X-IG-App-ID" to IG_APP_ID, "X-CSRFToken" to csrf,
                "X-Requested-With" to "XMLHttpRequest", "Referer" to "https://www.instagram.com/p/$code/",
            ),
        )
        val item = JSONObject(body).optJSONArray("items")?.optJSONObject(0) ?: return null
        val nodes = item.optJSONArray("carousel_media")?.let { arr -> List(arr.length()) { arr.getJSONObject(it) } }
            ?: listOf(item)
        var videos = 0
        val urls = nodes.mapNotNull { node ->
            val video = node.optJSONArray("video_versions")?.optJSONObject(0)?.optString("url")
            if (!video.isNullOrBlank()) {
                videos++
                video
            } else {
                node.optJSONObject("image_versions2")?.optJSONArray("candidates")
                    ?.optJSONObject(0)?.optString("url")?.takeIf { it.isNotBlank() }
            }
        }
        // A lone video is better handled by yt-dlp (quality choice, audio extraction).
        if (urls.isEmpty() || (urls.size == 1 && videos == 1)) return null
        val thumb = nodes.first().optJSONObject("image_versions2")?.optJSONArray("candidates")
            ?.optJSONObject(0)?.optString("url")
        return photoInfo(
            url, Platform.INSTAGRAM,
            title = item.optJSONObject("caption")?.optString("text").orEmpty().ifBlank { "Instagram post" },
            uploader = item.optJSONObject("user")?.optString("username")?.takeIf { it.isNotBlank() }?.let { "@$it" },
            urls = urls, videoCount = videos, thumbnail = thumb,
            referer = "https://www.instagram.com/",
        )
    }

    /** Signed-out path: the public embed page. Photos only; anything with video is left to yt-dlp. */
    private fun instagramEmbed(url: String, code: String): MediaInfo? {
        val html = Http.get("https://www.instagram.com/p/$code/embed/captioned/")
            .replace("\\\\/", "/").replace("\\/", "/")
            .replace("\\\\u0026", "&").replace("\\u0026", "&")
            .replace("\\\"", "\"")
        if (html.contains("\"is_video\":true") || html.contains("\"video_url\":\"http")) return null
        var urls = Regex(""""display_url":"(https://[^"]+)"""").findAll(html)
            .map { it.groupValues[1] }.distinctBy { it.substringBefore('?') }.toList()
        if (urls.isEmpty()) {
            if (html.contains("EmbeddedMediaVideo") || html.contains("Sprite PlayButtonSprite")) return null
            urls = Regex("""class="EmbeddedMediaImage"[^>]*?src="([^"]+)"""").findAll(html)
                .map { it.groupValues[1].replace("&amp;", "&") }.toList()
        }
        if (urls.isEmpty()) return null
        val user = Regex("""class="UsernameText">([^<]+)<""").find(html)?.groupValues?.get(1)
        return photoInfo(
            url, Platform.INSTAGRAM,
            title = user?.let { "Instagram post by $it" } ?: "Instagram post",
            uploader = user?.let { "@$it" },
            urls = urls, videoCount = 0,
            referer = "https://www.instagram.com/",
        )
    }

    private fun photoInfo(
        url: String, platform: Platform, title: String, uploader: String?,
        urls: List<String>, videoCount: Int, referer: String, thumbnail: String? = null,
    ): MediaInfo {
        val photos = urls.size - videoCount
        val parts = buildList {
            if (photos > 0) add(if (photos == 1) "1 photo" else "$photos photos")
            if (videoCount > 0) add(if (videoCount == 1) "1 video" else "$videoCount videos")
        }
        return MediaInfo(
            url = url, platform = platform, title = title.lineSequence().first().take(120),
            uploader = uploader, thumbnail = thumbnail ?: urls.first(), durationSec = null,
            itemCount = urls.size,
            options = listOf(
                DownloadOption(
                    kind = MediaKind.IMAGE,
                    title = parts.joinToString(" · "),
                    subtitle = "Original quality",
                    sizeBytes = null,
                    spec = Spec.Direct(urls, referer),
                ),
            ),
        )
    }
}
