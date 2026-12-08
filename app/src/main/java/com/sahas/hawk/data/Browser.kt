package com.sahas.hawk.data

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume

/**
 * A real browser engine without a screen. Some pages only hand over their data to something that
 * runs their JavaScript (TikTok's bot check) or that carries the signed-in session exactly as the
 * sign-in page left it (Instagram and Facebook stories). Sign-ins use the same setup, so the sites
 * see one consistent browser.
 */
object Browser {
    private lateinit var app: Context

    fun init(context: Context) {
        app = context.applicationContext
        // Debug builds can be inspected from a computer (chrome://inspect); release builds cannot.
        if (app.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            WebView.setWebContentsDebuggingEnabled(true)
        }
    }

    /**
     * The stock WebView user agent announces an embedded browser ("; wv"), which some sign-in
     * providers turn away. This is the same engine described the way Chrome describes itself.
     */
    val mobileAgent: String by lazy {
        val stock = runCatching { WebSettings.getDefaultUserAgent(app) }.getOrDefault("")
        val chrome = Regex("""Chrome/(\d+)""").find(stock)?.groupValues?.get(1) ?: "131"
        "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/$chrome.0.0.0 Mobile Safari/537.36"
    }

    val desktopAgent: String get() = Http.UA

    @SuppressLint("SetJavaScriptEnabled")
    fun configure(view: WebView, agent: String = mobileAgent) {
        // Without an explicit size a WebView sizes itself to its content, and pages built on
        // "height: 100%" (Instagram's sign-in, for one) collapse to nothing and show up blank.
        view.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
        )
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            userAgentString = agent
            if (agent == desktopAgent) {
                useWideViewPort = true
                loadWithOverviewMode = true
                builtInZoomControls = true
                displayZoomControls = false
            }
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
    }

    /** Keeps app links (fb://, intent://, market://) from replacing the page with an error. */
    open class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
            request.url.scheme?.lowercase() !in setOf("http", "https")
    }

    /**
     * Opens [url] off screen and runs [script] a couple of times a second until it returns a
     * non-empty string, which is the result. The script decides when the page is ready. Null when
     * the page never gets there within [timeoutMs].
     */
    suspend fun read(
        url: String,
        script: String,
        agent: String = mobileAgent,
        timeoutMs: Long = 30_000,
    ): String? = withContext(Dispatchers.Main) {
        val view = WebView(app)
        try {
            configure(view, agent)
            view.settings.mediaPlaybackRequiresUserGesture = true
            view.webViewClient = Client()
            view.layout(0, 0, 1080, 1920)
            view.loadUrl(url)
            withTimeoutOrNull(timeoutMs) {
                var result: String? = null
                while (result == null) {
                    delay(500)
                    val raw = suspendCancellableCoroutine { cont ->
                        view.evaluateJavascript(script) { if (cont.isActive) cont.resume(it) }
                    }
                    result = runCatching { JSONTokener(raw ?: "null").nextValue() as? String }.getOrNull()
                        ?.takeIf { it.isNotEmpty() }
                }
                result
            }.also { if (it == null) Log.w("Hawk", "Browser gave up on $url") }
        } finally {
            view.stopLoading()
            view.destroy()
        }
    }

    private var calls = 0

    /**
     * Wraps [promise], a JavaScript expression that resolves to a string, so that the first run
     * starts it and later runs hand back its result ("!…" if it threw). Only runs on [host].
     */
    private fun asyncScript(host: String, promise: String): String {
        val slot = "__hawk${++calls}"
        return """
            (function () {
              if (location.host !== ${JSONObject.quote(host)}) return null;
              var slot = window.$slot || (window.$slot = {});
              if (slot.done !== undefined) return slot.done;
              if (!slot.busy) {
                slot.busy = true;
                try {
                  Promise.resolve($promise)
                    .then(function (t) { slot.done = String(t) || ' '; })
                    .catch(function (e) { slot.done = '!' + e; });
                } catch (e) { slot.done = '!' + e; }
              }
              return null;
            })()
        """.trimIndent()
    }

    /** Runs [promise] on a blank page of [origin], with that site's signed-in session. */
    suspend fun run(origin: String, promise: String): String? {
        val host = origin.substringAfter("://").substringBefore('/')
        // robots.txt is the cheapest page on any site that still puts us on its origin.
        return read("$origin/robots.txt", asyncScript(host, promise))
    }

    /** Runs [promise] in a page the person already has open in [view]. */
    suspend fun runIn(view: WebView, promise: String): String? = withContext(Dispatchers.Main) {
        val host = view.url.orEmpty().substringAfter("://").substringBefore('/')
        val script = asyncScript(host, promise)
        withTimeoutOrNull(25_000) {
            var result: String? = null
            while (result == null) {
                val answer = suspendCancellableCoroutine { cont ->
                    view.evaluateJavascript(script) { if (cont.isActive) cont.resume(it) }
                }
                result = runCatching { JSONTokener(answer ?: "null").nextValue() as? String }.getOrNull()
                if (result == null) delay(300)
            }
            result
        }
    }

    /** A same-site request, sent the way the site's own pages send theirs; resolves to "status\nbody". */
    private fun fetchPromise(path: String, headers: Map<String, String>) = """
        (function () {
          var headers = ${JSONObject(headers)};
          var token = document.cookie.match(/(?:^|;\s*)csrftoken=([^;]+)/);
          if (token) headers['X-CSRFToken'] = token[1];
          return fetch(${JSONObject.quote(path)}, { credentials: 'include', headers: headers })
            .then(function (r) { return r.text().then(function (t) { return r.status + '\n' + t; }); });
        })()
    """.trimIndent()

    private fun parse(path: String, raw: String?): Pair<Int, String>? {
        if (raw == null || raw.startsWith("!")) return null
        val status = raw.substringBefore('\n').toIntOrNull() ?: 0
        val body = raw.substringAfter('\n')
        if (status !in 200..299) Log.w("Hawk", "Browser fetch $path -> HTTP $status ${body.take(120).replace('\n', ' ')}")
        return status to body
    }

    /** Status and body of a signed-in request to [origin], or null if it never completed. */
    suspend fun fetch(origin: String, path: String, headers: Map<String, String> = emptyMap()): Pair<Int, String>? =
        parse(path, run(origin, fetchPromise(path, headers)))

    /** The same request, made from a page the person already has open in [view]. */
    suspend fun fetchIn(view: WebView, path: String, headers: Map<String, String>): Pair<Int, String>? =
        parse(path, runIn(view, fetchPromise(path, headers)))
}

/** A failure whose message is already written for the person using the app. */
open class Explained(message: String) : Exception(message)

/** The site only answers signed-in visitors, and nobody is signed in (or the session has expired). */
class SignInRequired(platform: Platform, what: String = "this") : Explained(
    "${platform.label} only shows $what to signed-in accounts. Sign in under Settings → Accounts, then try again.",
)
