package com.sahas.hawk.data

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import android.util.Base64
import android.util.Log
import java.math.BigInteger
import java.net.URLDecoder
import java.net.URLEncoder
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

    private val shortLink = Regex(
        """^https?://(?:(?:vm|vt)\.tiktok\.com/|(?:www\.|m\.)?tiktok\.com/t/|(?:www\.)?instagram\.com/share/|""" +
            """(?:www\.|m\.|web\.)?facebook\.com/share/|fb\.watch/)""",
    )

    /** Share sheets hand out short links; everything downstream wants the address they lead to. */
    fun resolve(url: String): String {
        if (!shortLink.containsMatchIn(url)) return url
        val req = Request.Builder().url(url).header("User-Agent", UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Sec-Fetch-Mode", "navigate").header("Sec-Fetch-Dest", "document")
            .build()
        return runCatching { client.newCall(req).execute().use { it.request.url.toString() } }.getOrDefault(url)
    }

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
 * yt-dlp only deals in video and audio, and has no working answer for stories. Photo posts (TikTok
 * slideshows, Instagram photos and carousels) and Instagram/Facebook stories are resolved here to
 * direct file URLs instead.
 */
object PhotoExtractor {

    private val igPost = Regex("""instagram\.com/(?:[^/]+/)?p/""")
    private val igStory = Regex("""instagram\.com/(?:stories/([^/?#]+)(?:/(\d+))?|s/([A-Za-z0-9_=-]+))""")
    private val fbStory = Regex("""facebook\.com/stories\b(?:/(\d+)(?:/([^/?#]+))?)?""")

    /** Stories never go to yt-dlp: it either can't read them or returns the wrong ones. */
    fun isStory(url: String, platform: Platform): Boolean = when (platform) {
        Platform.INSTAGRAM -> igStory.containsMatchIn(url)
        Platform.FACEBOOK -> fbStory.containsMatchIn(url)
        else -> false
    }

    /** Links worth trying here before yt-dlp gets a turn. */
    fun goesFirst(url: String, platform: Platform): Boolean = isStory(url, platform) || when (platform) {
        Platform.TIKTOK -> "/photo/" in url
        Platform.INSTAGRAM -> igPost.containsMatchIn(url)
        else -> false
    }

    /**
     * Returns null when the link holds nothing we handle here (a plain video, say).
     * Throws [Explained] when we know exactly why it can't be fetched.
     */
    suspend fun extract(url: String, platform: Platform): MediaInfo? = when (platform) {
        Platform.TIKTOK -> tiktok(url)
        Platform.INSTAGRAM -> if (igStory.containsMatchIn(url)) instagramStory(url) else instagram(url)
        Platform.FACEBOOK -> if (fbStory.containsMatchIn(url)) facebookStory(url) else null
        else -> null
    }

    // ---- TikTok -------------------------------------------------------------------------

    /**
     * TikTok answers plain requests with a JavaScript puzzle, so the page is opened in [Browser].
     * Photo posts keep their data under the /video/ address; the /photo/ one comes back empty.
     */
    private val tiktokScript = """
        (function () {
          var e = document.getElementById('__UNIVERSAL_DATA_FOR_REHYDRATION__');
          if (!e) return null;
          try {
            var scope = JSON.parse(e.textContent).__DEFAULT_SCOPE__ || {};
            for (var k in scope) {
              var item = scope[k] && scope[k].itemInfo && scope[k].itemInfo.itemStruct;
              if (item && item.id) return JSON.stringify(item);
            }
          } catch (x) {}
          var m = location.pathname.match(/\/photo\/(\d+)/);
          if (m && !window.name) { window.name = 'hawk'; location.replace('/@_/video/' + m[1]); return null; }
          return document.readyState === 'complete' ? 'NONE' : null;
        })()
    """.trimIndent()

    private suspend fun tiktok(url: String): MediaInfo? {
        val id = Regex("""/photo/(\d+)""").find(url)?.groupValues?.get(1)
        val page = if (id != null) "https://www.tiktok.com/@_/video/$id" else url
        val json = Browser.read(page, tiktokScript, Browser.desktopAgent)?.takeIf { it != "NONE" } ?: return null
        val item = JSONObject(json)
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
    private const val IG = "https://www.instagram.com"
    private val igHeaders = mapOf("X-IG-App-ID" to "936619743392459", "X-Requested-With" to "XMLHttpRequest")

    /** Signed-in Instagram data, asked for from inside the same browser session that signed in. */
    private suspend fun igApi(path: String): JSONObject? =
        Browser.fetch(IG, path, igHeaders)?.takeIf { it.first in 200..299 }
            ?.let { runCatching { JSONObject(it.second) }.getOrNull() }

    private fun JSONObject.items(key: String): List<JSONObject> =
        optJSONArray(key)?.let { arr -> List(arr.length()) { arr.getJSONObject(it) } }.orEmpty()

    /** The largest rendition in an API list of {url, width, height}. */
    private fun largest(node: JSONObject?, key: String): String? =
        node?.items(key)?.maxByOrNull { it.optLong("width") * it.optLong("height") }
            ?.optString("url")?.takeIf { it.startsWith("http") }

    private fun apiVideo(node: JSONObject) = largest(node, "video_versions")
    private fun apiImage(node: JSONObject) = largest(node.optJSONObject("image_versions2"), "candidates")

    private suspend fun instagram(url: String): MediaInfo? {
        val code = igShortcode.find(url)?.groupValues?.get(1) ?: return null
        if (Account.INSTAGRAM.signedIn) {
            runCatching { instagramApi(url, code) }
                .onFailure { Log.w("Hawk", "Instagram signed-in lookup failed", it) }
                .getOrNull()?.let { return it }
        }
        return instagramEmbed(url, code)
    }

    /** Signed-in path: full-resolution photos and videos, in carousel order. */
    private suspend fun instagramApi(url: String, code: String): MediaInfo? {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        var pk = BigInteger.ZERO
        for (c in code.take(11)) pk = pk * BigInteger.valueOf(64) + BigInteger.valueOf(alphabet.indexOf(c).toLong())
        val item = igApi("/api/v1/media/$pk/info/")?.items("items")?.firstOrNull() ?: return null
        val nodes = item.items("carousel_media").ifEmpty { listOf(item) }
        var videos = 0
        val urls = nodes.mapNotNull { node -> apiVideo(node)?.also { videos++ } ?: apiImage(node) }
        // A lone video is better handled by yt-dlp (quality choice, audio extraction).
        if (urls.isEmpty() || (urls.size == 1 && videos == 1)) return null
        return photoInfo(
            url, Platform.INSTAGRAM,
            title = item.optJSONObject("caption")?.optString("text").orEmpty().ifBlank { "Instagram post" },
            uploader = item.optJSONObject("user")?.optString("username")?.takeIf { it.isNotBlank() }?.let { "@$it" },
            urls = urls, videoCount = videos, thumbnail = apiImage(nodes.first()),
            referer = "$IG/",
        )
    }

    private class StoryItem(val pk: String, val reel: String, val video: String?, val image: String?) {
        val file get() = video ?: image
        val names get() = listOfNotNull(video, image).map { it.substringBefore('?').substringAfterLast('/') }
    }

    /**
     * Instagram ships a story page with its data already inside, as JSON next to the markup. This
     * reads every story item out of such a document: the best video and image of each, and which
     * reel (a person's story, or one highlight) it belongs to.
     */
    private val storyItemsJs = """
        function hawkItems(doc) {
          var out = [], seen = {}, owner = '';
          function best(list) {
            var pick = null, area = -1;
            (list || []).forEach(function (c) {
              var a = (c.width || 0) * (c.height || 0);
              if (c && c.url && a > area) { area = a; pick = c.url; }
            });
            return pick;
          }
          function walk(o, depth) {
            if (!o || typeof o !== 'object' || depth > 60) return;
            if (!Array.isArray(o) && Array.isArray(o.items)) {
              o.items.forEach(function (it) {
                if (!it || typeof it !== 'object' || !it.image_versions2) return;
                var pk = String(it.pk || it.id || '').split('_')[0];
                if (!pk || seen[pk]) return;
                seen[pk] = 1;
                var user = o.user || it.user || it.owner;
                if (!owner && user && user.username) owner = user.username;
                out.push({ pk: pk, r: String(o.id || o.pk || ''), v: best(it.video_versions), i: best(it.image_versions2.candidates) });
              });
            }
            for (var k in o) walk(o[k], depth + 1);
          }
          var scripts = doc.querySelectorAll('script[type="application/json"]');
          for (var i = 0; i < scripts.length; i++) {
            var text = scripts[i].textContent;
            if (text.indexOf('image_versions2') < 0) continue;
            try { walk(JSON.parse(text), 0); } catch (e) {}
          }
          return JSON.stringify({ owner: owner, items: out });
        }
    """.trimIndent()

    private fun storyItems(json: String?, notes: MutableList<String>, how: String): Pair<String?, List<StoryItem>> {
        val root = json?.takeIf { it.startsWith("{") }?.let { runCatching { JSONObject(it) }.getOrNull() }
        val items = root?.items("items").orEmpty().map {
            StoryItem(
                it.optString("pk"), it.optString("r"),
                it.optString("v").takeIf { u -> u.startsWith("http") },
                it.optString("i").takeIf { u -> u.startsWith("http") },
            )
        }.filter { it.file != null }
        notes.add("$how ${if (root == null) json?.take(40) ?: "no answer" else "${items.size} items"}")
        return root?.optString("owner")?.takeIf { it.isNotBlank() } to items
    }

    /**
     * Stories only exist for signed-in viewers. A link names either one story (…/stories/user/123/),
     * a person's whole current story (…/stories/user/) or a highlight.
     */
    private suspend fun instagramStory(link: String): MediaInfo {
        val notes = ArrayList<String>()
        if (!Account.INSTAGRAM.signedIn) throw SignInRequired(Platform.INSTAGRAM, "stories")
        // The in-app browser adds the file names of what was on screen, to pick it out of a highlight.
        val hints = link.substringAfter("#hawk=", "").split(',').filter { it.isNotEmpty() }.toSet()
        val url = link.substringBefore("#hawk=")
        val match = igStory.find(url)!!
        val user = match.groupValues[1].takeIf { it.isNotEmpty() }
        val token = match.groupValues[3].takeIf { it.isNotEmpty() }
            ?.let { runCatching { String(Base64.decode(it, Base64.URL_SAFE)) }.getOrNull() }
        val pk = match.groupValues[2].takeIf { it.isNotEmpty() && user != "highlights" }
            ?: Regex("""[?&]story_media_id=(\d+)""").find(url)?.groupValues?.get(1)
        val highlight = when {
            user == "highlights" -> "highlight:${match.groupValues[2]}"
            token?.startsWith("highlight:") == true -> token
            else -> null
        }

        // The data only comes with the page when it is opened the way a browser opens it. The check
        // on the address keeps us from reading the blank page a browser starts on.
        val open = "(function () { $storyItemsJs" +
            " if (location.host !== 'www.instagram.com' || document.readyState === 'loading') return null;" +
            " if (/^\\/accounts\\/login/.test(location.pathname)) return 'LOGIN';" +
            " var found = hawkItems(document);" +
            " return found.indexOf('\"pk\"') > 0 || document.readyState === 'complete' ? found : null; })()"
        val raw = Browser.read(url, open)
        if (raw == "LOGIN") throw SignInRequired(Platform.INSTAGRAM, "stories")
        val (owner, all) = storyItems(raw, notes, "page")
        // The page may carry neighbouring reels too; keep to the one that was asked for.
        val reel = all.filter { highlight != null && it.reel == highlight }.ifEmpty { all }
        val items = reel.filter { pk != null && it.pk == pk }
            .ifEmpty { reel.filter { item -> item.names.any { it in hints } } }
            .ifEmpty { reel }
            .take(40)
        if (items.isEmpty()) {
            // The sign-in cookie can outlive the session it belongs to.
            throw Explained(
                "This story couldn't be opened. It may have expired, or the Instagram account signed in " +
                    "under Settings → Accounts can't see it (try signing out and in again). " +
                    "[${notes.joinToString(", ")}]",
            )
        }
        val name = owner ?: user?.takeIf { it != "highlights" }
        return photoInfo(
            url, Platform.INSTAGRAM,
            title = name?.let { "Story by $it" } ?: "Instagram story",
            uploader = name?.let { "@$it" },
            urls = items.map { it.file!! }, videoCount = items.count { it.video != null },
            thumbnail = items.first().image,
            referer = "$IG/",
        )
    }

    /**
     * Instagram only fills the embed page with post data for requests that look like a browser
     * navigating to it; anything else gets an empty app shell.
     */
    private val browserNavigation = mapOf(
        "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
        "Sec-Fetch-Mode" to "navigate",
        "Sec-Fetch-Dest" to "document",
    )

    /**
     * The still-escaped JSON string the embed page stores under "contextJSON". Scanned by hand: on
     * a big carousel it runs to hundreds of kilobytes, which is more than a regex will match.
     */
    private fun contextJson(html: String): String? {
        val key = html.indexOf("\"contextJSON\"")
        if (key < 0) return null
        val colon = html.indexOf(':', key)
        val start = html.indexOf('"', colon + 1)
        if (colon < 0 || start < 0 || html.substring(colon + 1, start).isNotBlank()) return null
        var i = start + 1
        while (i < html.length) {
            when (html[i]) {
                '\\' -> i += 2
                '"' -> return html.substring(start + 1, i)
                else -> i++
            }
        }
        return null
    }

    /** Signed-out path: the public embed page. A lone video is left to yt-dlp. */
    private suspend fun instagramEmbed(url: String, code: String): MediaInfo? {
        val page = "$IG/p/$code/embed/captioned/"
        val quick = runCatching { Http.get(page, browserNavigation) }.getOrNull()
        if (quick != null && hasEmbedMedia(quick)) return parseEmbed(url, quick)
        // Sometimes the plain request is fobbed off with an empty shell; a real browser is not.
        val rendered = Browser.read(
            page,
            "document.readyState === 'complete' ? document.documentElement.outerHTML : null",
        )
        return (rendered ?: quick)?.let { parseEmbed(url, it) }
    }

    private fun hasEmbedMedia(html: String) =
"\"contextJSON\"" in html || "EmbeddedMediaImage" in html || "EmbeddedMediaVideo" in html

    private fun parseEmbed(url: String, html: String): MediaInfo? {
        val user = Regex("""class="UsernameText">([^<]+)<""").find(html)?.groupValues?.get(1)

        // Carousels (and some single posts) carry the full post as a JSON string inside the page.
        val media = contextJson(html)?.let { escaped ->
            runCatching {
                val text = JSONTokener("\"$escaped\"").nextValue() as String
                JSONObject(text).optJSONObject("gql_data")?.optJSONObject("shortcode_media")
            }.getOrNull()
        }
        if (media != null) {
            val edges = media.optJSONObject("edge_sidecar_to_children")?.optJSONArray("edges")
            val nodes = edges?.let { arr -> List(arr.length()) { arr.getJSONObject(it).getJSONObject("node") } }
                ?: listOf(media)
            var videos = 0
            val urls = nodes.mapNotNull { node ->
                val video = node.optString("video_url").takeIf { node.optBoolean("is_video") && it.startsWith("http") }
                // A video whose file isn't exposed still has a cover image; better that than a hole.
                video?.also { videos++ } ?: node.optString("display_url").takeIf { it.startsWith("http") }
            }
            if (urls.isEmpty() || (nodes.size == 1 && videos == 1)) return null
            val caption = media.optJSONObject("edge_media_to_caption")?.optJSONArray("edges")
                ?.optJSONObject(0)?.optJSONObject("node")?.optString("text").orEmpty()
            val owner = media.optJSONObject("owner")?.optString("username")?.takeIf { it.isNotBlank() } ?: user
            return photoInfo(
                url, Platform.INSTAGRAM,
                title = caption.ifBlank { owner?.let { "Instagram post by $it" } ?: "Instagram post" },
                uploader = owner?.let { "@$it" },
                urls = urls, videoCount = videos,
                thumbnail = nodes.first().optString("display_url").takeIf { it.startsWith("http") },
                referer = "$IG/",
            )
        }

        // Plain single photos only have the rendered <img>; take its largest candidate.
        if (html.contains("EmbeddedMediaVideo") || html.contains("Sprite PlayButtonSprite")) return null
        val img = Regex("""<img[^>]*class="EmbeddedMediaImage"[^>]*>""").find(html)?.value ?: return null
        fun attr(name: String) = Regex("""\b$name="([^"]+)"""").find(img)?.groupValues?.get(1)?.replace("&amp;", "&")
        val best = attr("srcset")?.split(',')
            ?.mapNotNull { part ->
                val bits = part.trim().split(' ')
                val width = bits.getOrNull(1)?.removeSuffix("w")?.toIntOrNull() ?: return@mapNotNull null
                bits[0] to width
            }
            ?.maxByOrNull { it.second }?.first
            ?: attr("src") ?: return null
        return photoInfo(
            url, Platform.INSTAGRAM,
            title = user?.let { "Instagram post by $it" } ?: "Instagram post",
            uploader = user?.let { "@$it" },
            urls = listOf(best), videoCount = 0,
            referer = "$IG/",
        )
    }

    // ---- Facebook -----------------------------------------------------------------------

    /**
     * Runs inside the story page. Facebook ships the story as JSON next to the markup; this walks
     * it for the attachments of the card named in the link (or every card, if that one isn't found)
     * and returns [{v: is video, u: file, p: preview image}].
     */
    private fun facebookScript(card: String) = """
        (function () {
          if (/^\/(login|checkpoint)/.test(location.pathname) || document.querySelector('#login_form')) return 'LOGIN';
          if (document.readyState !== 'complete') return null;
          window.__hawkTries = (window.__hawkTries || 0) + 1;
          var card = ${JSONObject.quote(card)};
          var found = [], seen = {};
          function media(m) {
            if (!m || typeof m !== 'object') return;
            var legacy = m.videoDeliveryLegacyFields || {};
            var video = legacy.browser_native_hd_url || m.browser_native_hd_url || m.playable_url_quality_hd;
            if (!video) {
              var list = ((m.videoDeliveryResponseFragment || {}).videoDeliveryResponseResult || {}).progressive_urls || [];
              for (var i = 0; i < list.length; i++) {
                var hd = (list[i].metadata || {}).quality === 'HD';
                if (list[i].progressive_url && (!video || hd)) video = list[i].progressive_url;
              }
            }
            video = video || legacy.browser_native_sd_url || m.browser_native_sd_url || m.playable_url;
            var image = null, area = -1;
            for (var k in m) {
              var c = m[k];
              if (c && typeof c === 'object' && typeof c.uri === 'string' && /^https?:/.test(c.uri)) {
                var a = (c.width || 0) * (c.height || 0);
                if (a > area) { image = c.uri; area = a; }
              }
            }
            var url = video || image;
            if (url && !seen[url]) { seen[url] = 1; found.push({ v: !!video, u: url, p: image }); }
          }
          function walk(o, inside) {
            if (!o || typeof o !== 'object') return;
            if (Array.isArray(o)) { for (var i = 0; i < o.length; i++) walk(o[i], inside); return; }
            var here = inside || !card || o.id === card;
            if (here && Array.isArray(o.attachments)) {
              for (var j = 0; j < o.attachments.length; j++) if (o.attachments[j]) media(o.attachments[j].media);
            }
            for (var k in o) walk(o[k], here);
          }
          var scripts = document.querySelectorAll('script[type="application/json"]');
          function pass() {
            for (var i = 0; i < scripts.length; i++) {
              var text = scripts[i].textContent;
              if (text.indexOf('"attachments"') < 0) continue;
              try { walk(JSON.parse(text), false); } catch (e) {}
            }
          }
          pass();
          if (!found.length && card) { card = ''; pass(); }
          if (found.length) return JSON.stringify(found);
          return window.__hawkTries > 16 ? 'NONE' : null;
        })()
    """.trimIndent()

    private suspend fun facebookStory(url: String): MediaInfo {
        if (!Account.FACEBOOK.signedIn) throw SignInRequired(Platform.FACEBOOK, "stories")
        val raw2 = fbStory.find(url)?.groupValues?.getOrNull(2).orEmpty()
        val card = runCatching { URLDecoder.decode(raw2, "UTF-8") }.getOrDefault(raw2)
        // The desktop page is the one that carries full-quality files.
        val page = url.replace(Regex("""^https?://[^/]+"""), "https://www.facebook.com")
        val raw = Browser.read(page, facebookScript(card), Browser.desktopAgent, timeoutMs = 40_000)
        if (raw == "LOGIN") throw SignInRequired(Platform.FACEBOOK, "stories")
        val found = raw?.takeIf { it.startsWith("[") }?.let { JSONArray(it) }
        if (found == null || found.length() == 0) {
            throw Explained(
                "This story couldn't be opened. It may have expired, or the Facebook account signed in " +
                    "under Settings → Accounts can't see it.",
            )
        }
        val items = List(found.length()) { found.getJSONObject(it) }.take(25)
        return photoInfo(
            url, Platform.FACEBOOK,
            title = "Facebook story", uploader = null,
            urls = items.map { it.getString("u") }, videoCount = items.count { it.optBoolean("v") },
            thumbnail = items.first().optString("p").takeIf { it.startsWith("http") },
            referer = "https://www.facebook.com/",
        )
    }

    /** One file picked straight off the page the person is looking at in the in-app browser. */
    fun captured(pageUrl: String, mediaUrl: String, isVideo: Boolean, preview: String?): MediaInfo {
        val platform = Platform.from(pageUrl)
        val origin = pageUrl.split('/').take(3).joinToString("/") + "/"
        return photoInfo(
            pageUrl, platform,
            title = "${platform.label} story", uploader = null,
            urls = listOf(mediaUrl), videoCount = if (isVideo) 1 else 0,
            referer = origin, thumbnail = preview?.takeIf { it.startsWith("http") },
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
            uploader = uploader,
            // A video's own address is no picture; history then shows a frame of the saved file.
            thumbnail = thumbnail ?: urls.first().takeIf { videoCount == 0 }, durationSec = null,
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
