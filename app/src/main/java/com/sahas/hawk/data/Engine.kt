package com.sahas.hawk.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import kotlin.coroutines.coroutineContext

/** Thin layer over yt-dlp + ffmpeg (video/audio) and [PhotoExtractor] (photos). */
object Engine {
    sealed interface State {
        data object Starting : State
        data object Ready : State
        data class Failed(val message: String) : State
    }

    val state = MutableStateFlow<State>(State.Starting)
    val version = MutableStateFlow<String?>(null)
    val updating = MutableStateFlow(false)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var app: Context

    fun init(context: Context) {
        app = context.applicationContext
        scope.launch {
            try {
                YoutubeDL.getInstance().init(app)
                FFmpeg.getInstance().init(app)
                version.value = YoutubeDL.getInstance().versionName(app)
                state.value = State.Ready
            } catch (e: Throwable) {
                state.value = State.Failed(e.message ?: "Could not start the download engine")
                return@launch
            }
            // Sites change constantly; a stale extractor is the #1 cause of failed downloads.
            if (System.currentTimeMillis() - Settings.lastEngineUpdate > 24 * 3600_000L) {
                runCatching { update() }
            }
        }
    }

    /** Pulls the latest yt-dlp release. Returns true when a newer version was installed. */
    suspend fun update(): Boolean = withContext(Dispatchers.IO) {
        awaitReady()
        updating.value = true
        try {
            val status = YoutubeDL.getInstance().updateYoutubeDL(app, YoutubeDL.UpdateChannel.STABLE)
            Settings.lastEngineUpdate = System.currentTimeMillis()
            version.value = YoutubeDL.getInstance().versionName(app)
            status == YoutubeDL.UpdateStatus.DONE
        } finally {
            updating.value = false
        }
    }

    private suspend fun awaitReady() {
        when (val s = state.first { it != State.Starting }) {
            is State.Failed -> error(s.message)
            else -> Unit
        }
    }

    // ---- Lookup -------------------------------------------------------------------------

    suspend fun fetch(link: String): MediaInfo = withContext(Dispatchers.IO) {
        var url = Http.resolve(link)
        if ("instagram.com/share/" in url) {
            // Instagram's share links only redirect for a browser.
            Browser.read(url, "location.pathname.indexOf('/share/') < 0 ? location.href : null", timeoutMs = 15_000)
                ?.let { url = it }
        }
        val platform = Platform.from(url)
        val own = platform == Platform.TIKTOK || platform == Platform.INSTAGRAM
        if (PhotoExtractor.goesFirst(url, platform)) {
            extractOwn(url, platform)?.let { return@withContext it }
            if (PhotoExtractor.isStory(url, platform)) error("This story couldn't be opened")
        }
        awaitReady()
        val video = runCatching { videoInfo(url, platform) }
        video.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        video.getOrNull()?.let { info ->
            // A TikTok slideshow looks like an audio-only post to yt-dlp.
            val slideshow = own && info.options.none { it.kind == MediaKind.VIDEO }
            if (!slideshow) return@withContext info
        }
        if (own && !PhotoExtractor.goesFirst(url, platform)) {
            extractOwn(url, platform)?.let { return@withContext it }
        }
        video.getOrElse { throw IllegalStateException(friendlyError(it, platform)) }
    }

    /** Null means "not ours, let yt-dlp try"; a known reason for failure goes straight to the user. */
    private suspend fun extractOwn(url: String, platform: Platform): MediaInfo? = try {
        PhotoExtractor.extract(url, platform)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Explained) {
        throw IllegalStateException(e.message)
    } catch (e: Throwable) {
        android.util.Log.w("Hawk", "Own extractor failed for $url", e)
        null
    }

    private fun baseRequest(url: String, platform: Platform) = YoutubeDLRequest(url).apply {
        addOption("--no-warnings")
        addOption("--socket-timeout", "20")
        addOption("--playlist-end", "25")
        if (platform == Platform.YOUTUBE) addOption("--no-playlist")
        Cookies.export(app)?.let { addOption("--cookies", it.absolutePath) }
    }

    private fun videoInfo(url: String, platform: Platform): MediaInfo {
        val response = YoutubeDL.getInstance().execute(baseRequest(url, platform).apply { addOption("-J") })
        val root = JSONObject(response.out.trim())
        val entries = root.optJSONArray("entries")
        val isList = root.optString("_type") == "playlist"
        val first = if (isList) entries?.optJSONObject(0) ?: error("Nothing downloadable found at this link") else root
        val count = if (isList) entries!!.length() else 1

        val duration = first.optDouble("duration", 0.0).let { if (it.isNaN()) 0 else it.toLong() }

        data class Fmt(val res: Int, val fps: Int, val tbr: Double, val size: Long, val hasAudio: Boolean)

        val videos = ArrayList<Fmt>()
        var bestAudioSize = 0L
        var anyAudio = false
        val formats = first.optJSONArray("formats")
        for (i in 0 until (formats?.length() ?: 0)) {
            val f = formats!!.getJSONObject(i)
            if (f.optString("ext") == "mhtml") continue
            val vcodec = f.optString("vcodec", "")
            val acodec = f.optString("acodec", "")
            val size = f.optLong("filesize").takeIf { it > 0 } ?: f.optLong("filesize_approx")
            if (acodec != "none") anyAudio = true
            if (vcodec == "none") {
                if (acodec != "none" && size > bestAudioSize) bestAudioSize = size
                continue
            }
            val w = f.optInt("width")
            val h = f.optInt("height")
            val res = if (w > 0 && h > 0) minOf(w, h) else h
            videos += Fmt(res, f.optDouble("fps", 0.0).let { if (it.isNaN()) 0 else it.toInt() },
                f.optDouble("tbr", 0.0).let { if (it.isNaN()) 0.0 else it }, size, acodec != "none")
        }
        val directVideo = formats == null && first.optString("url").isNotBlank() &&
            first.optString("vcodec") != "none"

        val options = ArrayList<DownloadOption>()
        val byRes = videos.filter { it.res > 0 }.groupBy { it.res }.toSortedMap(reverseOrder())
        if (byRes.isNotEmpty()) {
            byRes.entries.take(9).forEachIndexed { index, (res, list) ->
                val best = list.maxBy { it.tbr }
                val fps = list.maxOf { it.fps }
                // Streaming formats don't announce a size; bitrate × duration is a fair stand-in.
                val videoSize = best.size.takeIf { it > 0 }
                    ?: (best.tbr * 125 * duration).toLong().takeIf { it > 0 }
                val size = videoSize?.let { it + if (best.hasAudio) 0 else bestAudioSize }
                options += DownloadOption(
                    kind = MediaKind.VIDEO,
                    title = "${res}p" + (if (fps > 30) "$fps" else ""),
                    subtitle = listOfNotNull(resolutionName(res), "MP4", "Best available".takeIf { index == 0 })
                        .joinToString(" · "),
                    sizeBytes = size?.times(count)?.takeIf { count == 1 },
                    spec = Spec.Video(if (index == 0) null else res),
                )
            }
        } else if (videos.isNotEmpty() || directVideo) {
            options += DownloadOption(MediaKind.VIDEO, "Best quality", "MP4", null, Spec.Video(null))
        }
        if (anyAudio || videos.isNotEmpty() || directVideo) {
            fun est(kbps: Int) = duration.takeIf { it > 0 && count == 1 }?.let { it * kbps * 1000L / 8 }
            options += DownloadOption(
                MediaKind.AUDIO, "M4A", "Original quality · no re-encoding loss",
                bestAudioSize.takeIf { it > 0 && count == 1 }, Spec.Audio("m4a", null),
            )
            for ((kbps, note) in listOf(320 to "Highest", 192 to "Balanced", 128 to "Small file")) {
                options += DownloadOption(MediaKind.AUDIO, "MP3 · $kbps kbps", note, est(kbps), Spec.Audio("mp3", kbps))
            }
        }
        if (options.isEmpty()) error("Nothing downloadable found at this link")

        val thumbs = first.optJSONArray("thumbnails")
        val thumbnail = first.optString("thumbnail").ifBlank {
            thumbs?.optJSONObject(thumbs.length() - 1)?.optString("url").orEmpty()
        }.ifBlank { null }
        return MediaInfo(
            url = url,
            platform = platform,
            title = first.optString("title").ifBlank { root.optString("title") }.ifBlank { "Untitled" },
            uploader = listOf("uploader", "channel", "creator").firstNotNullOfOrNull { k ->
                first.optString(k).takeIf { it.isNotBlank() && it != "null" }
            },
            thumbnail = thumbnail,
            durationSec = duration.takeIf { it > 0 },
            itemCount = count,
            options = options,
        )
    }

    private fun resolutionName(res: Int) = when {
        res >= 4320 -> "8K"
        res >= 2160 -> "4K"
        res >= 1440 -> "2K"
        res >= 1080 -> "Full HD"
        res >= 720 -> "HD"
        else -> "SD"
    }

    fun friendlyError(t: Throwable, platform: Platform): String {
        val raw = t.message.orEmpty()
        android.util.Log.w("Hawk", "Extractor error: $raw")
        val line = raw.lineSequence().lastOrNull { it.startsWith("ERROR:") }
            ?.removePrefix("ERROR:")?.replace(Regex("""^\s*\[[^]]+]\s*[\w-]*:?\s*"""), "")?.trim()
            ?: raw.lineSequence().lastOrNull { it.isNotBlank() }?.trim()
            ?: "Something went wrong"
        val lower = raw.lowercase()
        return when {
            "unable to resolve host" in lower || "getaddrinfo" in lower || "name resolution" in lower ||
                "network is unreachable" in lower -> "No internet connection"
            "no video found" in lower || "no video formats" in lower ->
                "No video was found at this link. It may have been removed, or it's only visible to " +
                    "signed-in accounts (Settings → Accounts)."
            "login" in lower || "log in" in lower || "cookies" in lower || "sign in" in lower ||
                "private" in lower || "empty media response" in lower ->
                "${platform.label} wants a signed-in account for this. Sign in under Settings → Accounts, then try again."
            "unsupported url" in lower -> "This link isn't something Hawk can download"
            "there is no video" in lower -> "No downloadable video or photo was found in this post"
            else -> line.take(240)
        }
    }

    // ---- Download -----------------------------------------------------------------------

    suspend fun download(
        item: DownloadItem,
        onProgress: (percent: Float, etaSec: Long, stage: String?) -> Unit,
    ): List<SavedFile> = withContext(Dispatchers.IO) {
        val dir = File(app.cacheDir, "dl/${item.id}").apply { deleteRecursively(); mkdirs() }
        try {
            when (val spec = item.spec) {
                is Spec.Direct -> direct(item, spec, dir, onProgress)
                else -> ytdlp(item, dir, onProgress)
            }
            coroutineContext.ensureActive()
            if (item.spec is Spec.Direct) {
                for (file in dir.listFiles().orEmpty()) {
                    val named = Mp4.nameByContent(file)
                    if (named.extension.lowercase() in setOf("mp4", "m4v", "mov") && Mp4.isFragmented(named)) {
                        onProgress(100f, 0, "Finishing video…")
                        Mp4.rewrite(named)
                    }
                    if (named.extension.lowercase() in setOf("mp4", "m4v", "mov")) Mp4.stampNow(named)
                    if (named.extension.lowercase() == "mp4" && Mp4.soundOnly(named)) {
                        error("Only the sound track of this video could be reached, so nothing was saved")
                    }
                }
            }
            val keep = when (item.kind) {
                MediaKind.IMAGE -> null
                MediaKind.AUDIO -> setOf("mp3", "m4a", "opus", "ogg", "aac", "flac", "wav", "webm")
                MediaKind.VIDEO -> setOf("mp4", "mkv", "webm", "mov", "m4v", "flv", "avi", "3gp")
            }
            val produced = dir.listFiles().orEmpty()
                .filter { it.isFile && it.length() > 0 && (keep == null || it.extension.lowercase() in keep) }
                .sortedBy { it.name }
            if (produced.isEmpty()) error("The download finished but produced no file")
            onProgress(100f, 0, "Saving…")
            produced.map { Storage.save(app, it) }
        } finally {
            dir.deleteRecursively()
        }
    }

    private suspend fun ytdlp(item: DownloadItem, dir: File, onProgress: (Float, Long, String?) -> Unit) {
        awaitReady()
        val request = baseRequest(item.url, item.platform).apply {
            addOption("-o", "${dir.absolutePath}/%(title).70B [%(id)s].%(ext)s")
            addOption("--no-mtime")
            addOption("--no-part")
            addOption("--retries", "5")
            addOption("--fragment-retries", "5")
            when (val spec = item.spec) {
                is Spec.Video -> {
                    addOption("-f", "bv*+ba/b")
                    // "res" outranks everything else, so codec preferences only break ties. On YouTube
                    // we lean towards H.264/AAC at equal resolution because every phone plays them.
                    val sort = buildList {
                        add(spec.maxHeight?.let { "res:$it" } ?: "res")
                        if (item.platform == Platform.YOUTUBE) addAll(listOf("fps", "vcodec:h264", "acodec:aac"))
                    }
                    addOption("-S", sort.joinToString(","))
                    addOption("--merge-output-format", "mp4")
                }
                is Spec.Audio -> {
                    addOption("-x")
                    addOption("--audio-format", spec.format)
                    if (spec.format == "m4a") {
                        addOption("-f", "ba[ext=m4a]/ba/b")
                    } else {
                        addOption("-f", "ba/b")
                        addOption("--audio-quality", "${spec.bitrateK ?: 192}K")
                    }
                    addOption("--embed-metadata")
                }
                is Spec.Direct -> Unit
            }
        }
        try {
            YoutubeDL.getInstance().execute(request, item.id) { percent, eta, line ->
                val stage = when {
                    line.startsWith("[Merger]") -> "Merging video and audio…"
                    line.startsWith("[ExtractAudio]") -> "Converting audio…"
                    line.startsWith("[download]") -> null
                    else -> "Preparing…"
                }
                onProgress(percent.coerceIn(0f, 100f), eta, stage)
            }
        } catch (e: YoutubeDL.CanceledException) {
            throw CancellationException("Canceled")
        } catch (e: Throwable) {
            coroutineContext.ensureActive()
            throw IllegalStateException(friendlyError(e, item.platform))
        }
    }

    fun cancel(id: String) {
        runCatching { YoutubeDL.getInstance().destroyProcessById(id) }
    }

    private suspend fun direct(
        item: DownloadItem, spec: Spec.Direct, dir: File, onProgress: (Float, Long, String?) -> Unit,
    ) {
        val base = item.title.replace(Regex("""[\\/:*?"<>|\n\r\t]"""), " ").trim().take(60).ifBlank { "media" }
        spec.urls.forEachIndexed { index, url ->
            coroutineContext.ensureActive()
            onProgress(index * 100f / spec.urls.size, 0, "File ${index + 1} of ${spec.urls.size}")
            val request = Request.Builder().url(url)
                .header("User-Agent", Http.UA).header("Referer", spec.referer).build()
            // One flaky file shouldn't sink a whole carousel.
            var attempt = 0
            while (true) {
                try {
                    directFile(request, item, spec, index, base, dir, onProgress)
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    if (++attempt >= 3) throw e
                    kotlinx.coroutines.delay(800L * attempt)
                }
            }
        }
    }

    private suspend fun directFile(
        request: Request, item: DownloadItem, spec: Spec.Direct, index: Int, base: String, dir: File,
        onProgress: (Float, Long, String?) -> Unit,
    ) {
        val url = request.url.toString()
        Http.client.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) error("Server refused file ${index + 1} (HTTP ${resp.code})")
            val body = resp.body ?: error("Empty response")
            val type = body.contentType()?.let { "${it.type}/${it.subtype}" }.orEmpty()
            val ext = when (type) {
                "image/jpeg" -> "jpg"
                "video/mp4" -> "mp4"
                else -> MimeTypeMap.getSingleton().getExtensionFromMimeType(type)
                    ?: url.substringBefore('?').substringAfterLast('.', "").takeIf { it.length in 2..4 }
                    ?: "jpg"
            }
            val suffix = if (spec.urls.size > 1) " (${index + 1})" else ""
            val total = body.contentLength()
            File(dir, "$base$suffix [${item.id.take(6)}].$ext").outputStream().use { out ->
                val input = body.byteStream()
                val buf = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    coroutineContext.ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    if (total > 0) {
                        onProgress((index + done.toFloat() / total) * 100f / spec.urls.size, 0, null)
                    }
                }
            }
        }
    }
}

/** Publishes finished files to the shared gallery: Movies/Hawk, Music/Hawk, Pictures/Hawk. */
object Storage {
    fun save(context: Context, file: File): SavedFile {
        val ext = file.extension.lowercase()
        val mime = when (ext) {
            "m4a" -> "audio/mp4"
            "opus", "ogg" -> "audio/ogg"
            "mkv" -> "video/x-matroska"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        }
        val volume = MediaStore.VOLUME_EXTERNAL_PRIMARY
        val (collection, folder) = when (mime.substringBefore('/')) {
            "video" -> MediaStore.Video.Media.getContentUri(volume) to Environment.DIRECTORY_MOVIES
            "audio" -> MediaStore.Audio.Media.getContentUri(volume) to Environment.DIRECTORY_MUSIC
            "image" -> MediaStore.Images.Media.getContentUri(volume) to Environment.DIRECTORY_PICTURES
            else -> MediaStore.Downloads.getContentUri(volume) to Environment.DIRECTORY_DOWNLOADS
        }
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/Hawk")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: error("Could not create the file in $folder/Hawk")
        try {
            resolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out, 256 * 1024) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Throwable) {
            resolver.delete(uri, null, null)
            throw e
        }
        return SavedFile(uri.toString(), mime, file.length())
    }

    fun delete(context: Context, files: List<SavedFile>) {
        for (f in files) runCatching { context.contentResolver.delete(Uri.parse(f.uri), null, null) }
    }
}

/**
 * Videos lifted from a web player are often "fragmented" MP4s, the streaming flavour. Players cope,
 * but the gallery can't read their length or make a thumbnail and so leaves them out.
 */
object Mp4 {
    private val known = setOf("jpg", "jpeg", "png", "webp", "heic", "gif", "mp4", "m4v", "mov", "webm")

    /** Some servers send no usable type; go by the first bytes instead. Returns the (possibly renamed) file. */
    fun nameByContent(file: File): File {
        if (file.extension.lowercase() in known) return file
        val head = ByteArray(12)
        val read = runCatching { file.inputStream().use { it.read(head) } }.getOrDefault(0)
        if (read < 12) return file
        val text = String(head, Charsets.ISO_8859_1)
        val ext = when {
            text.substring(4, 8) == "ftyp" -> "mp4"
            head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() -> "jpg"
            text.startsWith("\u0089PNG") -> "png"
            text.startsWith("RIFF") && text.endsWith("WEBP") -> "webp"
            else -> return file
        }
        val renamed = File(file.parentFile, file.nameWithoutExtension + "." + ext)
        return if (file.renameTo(renamed)) renamed else file
    }

    /** True when a "moof" box shows up among the file's top-level boxes. */
    fun isFragmented(file: File): Boolean = runCatching {
        java.io.RandomAccessFile(file, "r").use { raf ->
            var pos = 0L
            val length = raf.length()
            repeat(64) {
                if (pos + 8 > length) return@use false
                raf.seek(pos)
                var size = raf.readInt().toLong() and 0xFFFFFFFFL
                val type = ByteArray(4).also { raf.readFully(it) }.toString(Charsets.ISO_8859_1)
                if (type == "moof") return@use true
                if (size == 1L) size = raf.readLong()
                if (size < 8) return@use false
                pos += size
            }
            false
        }
    }.getOrDefault(false)

    /** Start and end of the contents of the first [type] box between [from] and [to]. */
    private fun box(raf: java.io.RandomAccessFile, from: Long, to: Long, type: String): Pair<Long, Long>? {
        var pos = from
        while (pos + 8 <= to) {
            raf.seek(pos)
            var size = raf.readInt().toLong() and 0xFFFFFFFFL
            val name = ByteArray(4).also { raf.readFully(it) }.toString(Charsets.ISO_8859_1)
            var header = 8L
            if (size == 1L) {
                size = raf.readLong()
                header = 16L
            } else if (size == 0L) {
                size = to - pos
            }
            if (size < header) return null
            if (name == type) return (pos + header) to minOf(pos + size, to)
            pos += size
        }
        return null
    }

    /**
     * Sets the video's "recorded on" date to now. Galleries sort by it, so an old story or post
     * would otherwise be filed years back, where nobody looks for something saved today.
     */
    fun stampNow(file: File) {
        runCatching {
            java.io.RandomAccessFile(file, "rw").use { raf ->
                val moov = box(raf, 0, raf.length(), "moov") ?: return
                val mvhd = box(raf, moov.first, moov.second, "mvhd") ?: return
                raf.seek(mvhd.first)
                val version = raf.readByte().toInt()
                raf.skipBytes(3)
                // MP4 counts seconds from 1904.
                val now = System.currentTimeMillis() / 1000 + 2_082_844_800L
                if (version == 1) {
                    raf.writeLong(now)
                    raf.writeLong(now)
                } else {
                    raf.writeInt(now.toInt())
                    raf.writeInt(now.toInt())
                }
            }
        }.onFailure { android.util.Log.w("Hawk", "Could not re-date ${file.name}", it) }
    }

    /** True for an MP4 that opens fine but holds no picture: one half of a split stream. */
    fun soundOnly(file: File): Boolean {
        val extractor = android.media.MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            val mimes = (0 until extractor.trackCount).map {
                extractor.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME).orEmpty()
            }
            mimes.any { it.startsWith("audio/") } && mimes.none { it.startsWith("video/") }
        } catch (e: Throwable) {
            false
        } finally {
            extractor.release()
        }
    }

    /** Copies the same pictures and sound, untouched, into an ordinary MP4. Leaves the file alone on failure. */
    fun rewrite(file: File): Boolean {
        val out = File(file.parentFile, file.nameWithoutExtension + ".fixed.tmp")
        val extractor = android.media.MediaExtractor()
        var muxer: android.media.MediaMuxer? = null
        return try {
            extractor.setDataSource(file.absolutePath)
            muxer = android.media.MediaMuxer(out.absolutePath, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val tracks = HashMap<Int, Int>()
            var bufferSize = 2 shl 20
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(android.media.MediaFormat.KEY_MIME).orEmpty()
                if (!mime.startsWith("video/") && !mime.startsWith("audio/")) continue
                extractor.selectTrack(i)
                tracks[i] = muxer.addTrack(format)
                if (format.containsKey(android.media.MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    bufferSize = maxOf(bufferSize, format.getInteger(android.media.MediaFormat.KEY_MAX_INPUT_SIZE))
                }
                if (format.containsKey(android.media.MediaFormat.KEY_ROTATION)) {
                    muxer.setOrientationHint(format.getInteger(android.media.MediaFormat.KEY_ROTATION))
                }
            }
            if (tracks.isEmpty()) return false
            muxer.start()
            val buffer = java.nio.ByteBuffer.allocate(bufferSize)
            val info = android.media.MediaCodec.BufferInfo()
            while (true) {
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                val key = extractor.sampleFlags and android.media.MediaExtractor.SAMPLE_FLAG_SYNC != 0
                info.set(0, size, extractor.sampleTime, if (key) android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                tracks[extractor.sampleTrackIndex]?.let { muxer.writeSampleData(it, buffer, info) }
                extractor.advance()
            }
            muxer.stop()
            muxer.release()
            muxer = null
            out.length() > 0 && file.delete() && out.renameTo(file)
        } catch (e: Throwable) {
            android.util.Log.w("Hawk", "Could not rewrite ${file.name}", e)
            false
        } finally {
            runCatching { muxer?.release() }
            extractor.release()
            out.delete()
        }
    }
}
