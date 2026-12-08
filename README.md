# Hawk

**Spot it. Save it.** Hawk is an Android app that saves videos, music and photos from a link, in the best quality available.

<p>
  <img src="docs/home.png" alt="Hawk home screen" width="260">
  &nbsp;&nbsp;
  <img src="docs/quality.png" alt="Choosing a quality in dark mode" width="260">
</p>

## What you can save

| From | What Hawk saves |
|---|---|
| **YouTube** | Videos in the quality you pick (up to 4K), or just the audio as MP3 or M4A |
| **Instagram** | Reels, videos, single photos and photo carousels. Stories need you to sign in |
| **Facebook** | Videos and reels. Stories need you to sign in |
| **TikTok** | Videos and photo posts |

Hawk also works with many other video sites; paste the link and see.

## How to use it

**From another app**

1. Tap **Share** on the video or post.
2. Choose **Hawk**.
3. Pick a quality and tap **Download**.

**With a link**

1. Copy the link.
2. Open Hawk and tap **Paste**.
3. Pick a quality and tap **Download**.

Downloads keep running in the background, with progress in your notifications. Finished files show up in the **Downloads** tab, where you can open, share or delete them.

## Where your files go

| Type | Folder on your phone |
|---|---|
| Videos | `Movies/Hawk` |
| Audio | `Music/Hawk` |
| Photos | `Pictures/Hawk` |

They also appear in your gallery and music apps.

## Skip the quality step

If you always want the same quality, set it once and Hawk will download straight away:

- Tick **Always use this quality** when you download, or
- Go to **Settings → Default quality** and choose one for each app.

Each app has its own setting, so Instagram can download at maximum quality while TikTok still asks. If a video doesn't come in the quality you chose, Hawk takes the closest one below it.

YouTube always asks, because its videos range from tiny to several gigabytes.

## Signing in

Most public posts download without an account. Sign in under **Settings → Accounts** for:

- Instagram stories and posts from private accounts you follow
- Facebook stories and videos shared only with friends
- TikTok posts that are private or age-restricted

You sign in on the site's own page inside Hawk. Hawk never sees your password; it only reuses the session on your phone.

## Good to know

- **Something stopped working?** Sites change often. Go to **Settings → Download engine** and tap **Update**. Hawk also updates this by itself once a day.
- **Facebook photo posts** are not supported.
- **Themes:** Hawk follows your phone's light or dark mode. You can change it, or match your wallpaper colours, in Settings.
- **Android 10 or newer** is required.
- Only download things you own or have permission to save.

## Install

Hawk is not on Google Play. To install it, build the app and copy the APK to your phone:

```
./gradlew :app:assembleDebug
```

The APKs are created in `app/build/outputs/apk/debug/`:

| File | Use it for |
|---|---|
| `app-arm64-v8a-debug.apk` | Most phones |
| `app-armeabi-v7a-debug.apk` | Older 32-bit phones |
| `app-universal-debug.apk` | Any device (largest file) |

Open the APK on your phone and allow installation from that source when Android asks. You can also open the project in Android Studio and press **Run**.

## For developers

Hawk is written in Kotlin with Jetpack Compose.

- Video and audio are handled by [yt-dlp](https://github.com/yt-dlp/yt-dlp) and ffmpeg, bundled through [youtubedl-android](https://github.com/yausername/youtubedl-android).
- Photo posts are resolved by a small extractor in `PhotoExtractor.kt`.
- The code lives in `app/src/main/java/com/sahas/hawk/`: `data/` holds the download engine and settings, `ui/` holds the screens.
