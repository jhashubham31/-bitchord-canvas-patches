# BitChord Canvas Share (Experimental)

Custom [Morphe](https://morphe.software/) patch source for **BitChord v1.10.1**.

[Open this repository](https://github.com/jhashubham31/-bitchord-canvas-patches)

## Feature

Patches the existing *song* Share action to offer:

- **Music card** — 1080 × 1920 PNG with album cover, song title and visual background.
- **Animated story** — six-second **silent** H.264 MP4, portrait orientation, animated artwork.
- **Song link** — opens the original BitChord/Android share chooser.

No separate app, Cloudflare Worker, Android Studio or streaming add-on is required on the user's device.

## Important limitations

- **Experimental: code and compiler verification are not the same as successful APK patching.**
- The patch fingerprint is based on the original BitChord source and is restricted to **v1.10.1**. It must be validated against the uploaded APK with Morphe before general release.
- Generates an animated album-art video, **not** an exported Spotify Canvas or song audio.
- The song title is retrieved from BitChord's original share chooser; a separate artist label is not available in that chooser. The artwork is fetched from the track's public YouTube thumbnail, when available.
- MP4 encoding is CPU-intensive and may fail on some devices; fallback remains the original link.
- A patched APK is re-signed and may require uninstalling the original app; back up app data first.
- Does not request, capture or alter user music credentials.

## Development

Changes are on [the feature branch](https://github.com/jhashubham31/-bitchord-canvas-patches/tree/feature/bit-chord-canvas-share), and **must not** be treated as a production release.

Build bundle using `./gradlew :patches:buildAndroid`. This produces `patches/build/libs/patches-*.mpp` when the build succeeds.

The template's release workflow automatically verifies compilation on feature branches. It should only release from `dev` or `main` after testing.

Source modules:
- `patches/src/main/kotlin/app/template/patches/bitchord/CanvasStorySharePatch.kt`
- `extensions/extension/src/main/java/app/template/extension/ShareInterceptor.java`
- `extensions/extension/src/main/java/app/template/extension/CanvasExporter.java`

## Testing checklist

1. Verify Gradle build succeeds.
2. Verify Morphe matches the intended song-share lambda in **BitChord-v1.10.1.apk**, without touching artist/album/playlist sharing.
3. Verify share menu opens without crash and preserves original link.
4. Verify PNG opens in Instagram Stories/WhatsApp Status.
5. Verify silent MP4 plays at intended resolution and duration on a real device.
6. Verify cancellation, unavailable artwork and unsupported encoder paths.

GPLv3-compatible template. This project is not affiliated with the BitChord or Morphe developers.
