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

    /** A [DefaultQuality] key; anything other than "ask" downloads straight away. */
    val defaultQuality = MutableStateFlow(DefaultQuality.ASK)

    fun init(context: Context) {
        prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        themeMode.value = runCatching { ThemeMode.valueOf(prefs.getString("theme", null)!!) }
            .getOrDefault(ThemeMode.SYSTEM)
        dynamicColor.value = prefs.getBoolean("dynamic", false)
        defaultQuality.value = prefs.getString("defaultQuality", null) ?: DefaultQuality.ASK
    }

    fun setTheme(mode: ThemeMode) {
        themeMode.value = mode
        prefs.edit().putString("theme", mode.name).apply()
    }

    fun setDynamic(on: Boolean) {
        dynamicColor.value = on
        prefs.edit().putBoolean("dynamic", on).apply()
    }

    fun setDefaultQuality(key: String) {
        defaultQuality.value = key
        prefs.edit().putString("defaultQuality", key).apply()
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
        "Needed for stories, photo posts and private accounts you follow",
    ),
    FACEBOOK(
        "Facebook", "https://m.facebook.com/login/", "facebook.com", "c_user",
        "Needed for stories and friends-only videos",
    ),
    TIKTOK(
        "TikTok", "https://www.tiktok.com/login", "tiktok.com", "sessionid",
        "Only needed for private or age-restricted posts",
    );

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
