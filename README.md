# OpenPlay

A free, open-source, ad-free Android video player built on Jetpack Media3 (ExoPlayer) and Jetpack Compose.

## Features (v0.9)
- Plays almost any video: Media3 with FFmpeg software decoders (AC3, E-AC3, DTS, TrueHD audio; HEVC, VP9, ... as backup)
- Decoder modes in Settings: HW (phone only), HW+ (default, software if needed), SW (FFmpeg first)
- Home: opens on Folders; tabs Folders, Videos, Stream, Private; search finds videos in every folder; highlighted "Continue watching"; thumbnails, sorting, list/grid
- Player: thin timeline with controls under it; swipe to seek (speed follows swipe intensity, live timestamp); double-tap left/right = -/+10 s, middle = play/pause; hold for 2x;
  3x3 icon options grid (long-press an icon for its name), round speed picker, subtitles/playlist in the top bar, Picture-in-Picture, background play, loop, HW/HW+/SW decoder
- Long-press menus for videos and folders (rename, details, share, move, copy, private, delete)
- Private folder with 5-digit PIN, its own search icon, sort, list/grid and multi-select; a + button opens a full-screen folder browser to pick videos (stored inside the app; deleted if the app is uninstalled)
- With "All files access" (Android 11+): videos move into the private folder silently and are restored to their exact original folder (Movies/Restored only if that folder is gone)
- 12 languages: English, Spanish, Arabic, Hindi, Bengali, Portuguese, Russian, Japanese, French, German, Indonesian, Chinese
- Light/dark/system theme and saved playback defaults

## Not supported
AVI, WMV and RMVB containers (ExoPlayer cannot read them).

## Build
Open in Android Studio (Koala or newer), or push to GitHub: the "Build APK" workflow produces release APKs
(arm64-v8a and armeabi-v7a) as the `OpenPlay-release-apk` artifact. Install the arm64-v8a file on modern phones.

`openplay.keystore` is a **test signing key committed on purpose** so builds update over each other.
Create your own private key before publishing to any store.

## License
GPL-3.0-or-later (required because the FFmpeg decoder library NextLib is GPL-3.0). See LICENSE.

## What's new in 0.10.0

- New look: floating navigation bar with search button, bigger rounded cards, spring animations, Recently added folder, watched bars and NEW tags on thumbnails.
- Library refreshes by itself (new files appear without reopening); pull down to refresh.
- Player: steadier swipe seek (distance based), pinch to zoom, edge-to-edge video, repeat and shuffle, sleep timer, touch lock, A-B repeat, mute, screenshot, video info, subtitle size, colour and delay, audio-only mode.
- Hide folders (Settings, Hidden folders), fingerprint unlock for Private.
- Experimental AVI reader (DivX, Xvid, H.264 with MP3 or AC3 sound).
