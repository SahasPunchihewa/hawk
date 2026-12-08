package com.sahas.hawk.data

import android.content.Context
import android.content.SharedPreferences
import android.webkit.CookieManager
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

enum class ThemeMode { SYSTEM, LIGHT, DARK }

object Settings {
    private lateinit var prefs: SharedPreferences

    val themeMode = MutableStateFlow(ThemeMode.SYSTEM)
    val dynamicColor = MutableStateFlow(false)

    /**
     * A [DefaultQuality] key per platform; anything other than "ask" downloads straight away.
     * YouTube is deliberately absent: its quality range is too wide to pick blindly, so it always asks.
     */
    val defaultQualities = MutableStateFlow<Map<Platform, String>>(emptyMap())

    /** Platforms that can have a default, in the order Settings lists them. */
    val presetPlatforms = listOf(Platform.TIKTOK, Platform.INSTAGRAM, Platform.FACEBOOK, Platform.OTHER)

    fun init(context: Context) {
        prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        themeMode.value = runCatching { ThemeMode.valueOf(prefs.getString("theme", null)!!) }
            .getOrDefault(ThemeMode.SYSTEM)
        dynamicColor.value = prefs.getBoolean("dynamic", false)
        defaultQualities.value = presetPlatforms.mapNotNull { platform ->
            prefs.getString("defaultQuality_${platform.name}", null)?.let { platform to it }
        }.toMap()
    }

    fun setTheme(mode: ThemeMode) {
        themeMode.value = mode
        prefs.edit().putString("theme", mode.name).apply()
    }

    fun setDynamic(on: Boolean) {
        dynamicColor.value = on
        prefs.edit().putBoolean("dynamic", on).apply()
    }

    fun defaultQuality(platform: Platform): String =
        if (platform in presetPlatforms) defaultQualities.value[platform] ?: DefaultQuality.ASK else DefaultQuality.ASK

    fun setDefaultQuality(platform: Platform, key: String) {
        if (platform !in presetPlatforms) return
        defaultQualities.value = defaultQualities.value + (platform to key)
        prefs.edit().putString("defaultQuality_${platform.name}", key).apply()
    }

    /**
     * What was last downloaded from YouTube, so the picker can open on the same choice. The tab and
     * each tab's quality are kept separately: switching to Audio brings back the last audio format.
     */
    var youtubeLastKind: MediaKind?
        get() = prefs.getString("yt_kind", null)?.let { runCatching { MediaKind.valueOf(it) }.getOrNull() }
        private set(value) = prefs.edit().putString("yt_kind", value?.name).apply()

    /** A [DefaultQuality]-style key ("v:1080", "a:mp3:192", …), or null if nothing was picked yet. */
    fun youtubeLast(kind: MediaKind): String? = prefs.getString("yt_last_${kind.name}", null)

    fun rememberYoutubeChoice(option: DownloadOption) {
        val key = when (val spec = option.spec) {
            // Store the resolution itself, not "best": the top rung differs from video to video.
            is Spec.Video -> option.title.takeWhile(Char::isDigit).toIntOrNull()?.let { "v:$it" }
                ?: spec.maxHeight?.let { "v:$it" } ?: DefaultQuality.MAX
            else -> DefaultQuality.keyFor(option) ?: return
        }
        youtubeLastKind = option.kind
        prefs.edit().putString("yt_last_${option.kind.name}", key).apply()
    }

    /**
     * How long lookups for a platform have been taking, as a running average. A lookup reports no
     * progress of its own, so the loading bar paces itself against this.
     */
    fun expectedLookupMillis(platform: Platform): Long = prefs.getLong("lookup_ms_${platform.name}", 8_000)

    fun recordLookupMillis(platform: Platform, millis: Long) {
        val blended = (expectedLookupMillis(platform) * 0.6 + millis * 0.4).toLong().coerceIn(1_500, 60_000)
        prefs.edit().putLong("lookup_ms_${platform.name}", blended).apply()
    }

    var lastEngineUpdate: Long
        get() = prefs.getLong("engineUpdate", 0)
        set(value) = prefs.edit().putLong("engineUpdate", value).apply()
}

/**
 * Sign-ins happen in an in-app WebView against the real site; the resulting session cookies are
 * handed to the extractor so it can reach content that needs an account (stories, private posts).
 */
enum class Account(
    val label: String,
    val loginUrl: String,
    val domain: String,
    val sessionCookie: String,
    val hint: String,
) {
    INSTAGRAM(
        "Instagram", "https://www.instagram.com/accounts/login/", "instagram.com", "sessionid",
        "Needed for stories and private accounts you follow",
    ),
    FACEBOOK(
        "Facebook", "https://m.facebook.com/login/", "facebook.com", "c_user",
        "Needed for stories and friends-only videos",
    ),
    TIKTOK(
        "TikTok", "https://www.tiktok.com/login", "tiktok.com", "sessionid",
        "Only needed for private or age-restricted posts",
    );

    /** Where browsing starts once signed in. */
    val homeUrl: String get() = "https://" + loginUrl.removePrefix("https://").substringBefore('/') + "/"

    val cookies: String? get() = CookieManager.getInstance().getCookie("https://www.$domain")

    val signedIn: Boolean
        get() = cookies?.split(';')?.any { it.trim().startsWith("$sessionCookie=") } == true

    fun signOut() {
        val cm = CookieManager.getInstance()
        val names = cookies?.split(';')?.map { it.substringBefore('=').trim() }.orEmpty()
        for (name in names) {
            for (host in listOf(".$domain", "www.$domain", "m.$domain")) {
                cm.setCookie("https://www.$domain", "$name=; Max-Age=0; Domain=$host; Path=/")
            }
            cm.setCookie("https://www.$domain", "$name=; Max-Age=0; Path=/")
        }
        cm.flush()
    }
}

object Cookies {
    /** Writes WebView cookies in Netscape format for yt-dlp. Returns null when there is nothing to pass. */
    fun export(context: Context): File? {
        val expiry = System.currentTimeMillis() / 1000 + 180L * 24 * 3600
        val sb = StringBuilder("# Netscape HTTP Cookie File\n")
        var any = false
        for (account in Account.entries) {
            val raw = runCatching { account.cookies }.getOrNull() ?: continue
            for (pair in raw.split(';')) {
                val name = pair.substringBefore('=').trim()
                val value = pair.substringAfter('=', "").trim()
                if (name.isEmpty()) continue
                sb.append(".${account.domain}\tTRUE\t/\tTRUE\t$expiry\t$name\t$value\n")
                any = true
            }
        }
        if (!any) return null
        return File(context.filesDir, "cookies.txt").apply { writeText(sb.toString()) }
    }
}
