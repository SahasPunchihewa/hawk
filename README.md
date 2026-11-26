# Hawk

An Android app that saves videos, audio and photos from a link — paste it in, or use **Share → Hawk** from another app.

| Source | What it saves |
|---|---|
| YouTube | Video in a chosen quality (up to 4K), or audio as M4A / MP3 |
| Instagram | Reels and videos; photos, carousels and stories with a signed-in account |
| Facebook | Videos and reels |
| TikTok | Videos and photo posts |

- Pick a quality each time, or set a default in Settings to download straight away
- Light and dark themes, with optional Material You colours
- Files go to `Movies/Hawk`, `Music/Hawk` and `Pictures/Hawk`

## Build

Open in Android Studio, or build from the command line. Minimum Android version is 10.

```
./gradlew :app:assembleDebug
```

APKs are written to `app/build/outputs/apk/debug/`, one per CPU architecture plus a universal one.

## How it works

Video and audio go through [yt-dlp](https://github.com/yt-dlp/yt-dlp) and ffmpeg, bundled via
[youtubedl-android](https://github.com/yausername/youtubedl-android). yt-dlp updates itself daily.
Photo posts are resolved by a small extractor in `PhotoExtractor.kt`.

Only download things you own or have permission to save.
