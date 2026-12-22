# Transcoder — Design

## Intent
An Android app that converts audio and video files between formats. The main job: turn `.ts` recordings into MP4 files that play anywhere (phones, TVs, iPhone, browsers). Beyond that it covers every common audio and video format FFmpeg can write. Simple UI in Apple's design style, with a separate accent color for audio and for video.

## Goals
- `.ts` → MP4 in seconds when possible (stream copy, no quality loss).
- Output MP4 that plays anywhere: H.264 video plus AAC audio. Any stream that doesn't fit is re-encoded automatically.
- Every common output format, for both video and audio (lists below).
- One screen, no jargon. Pick file(s) → pick format → Convert.
- Conversions keep running with the screen off or the app in the background.

## Extras (all wanted; each lives one level below the main screen)
- **Edit sheet** (an "Edit" button on each file row):
  - Trim, for audio and video: a thumbnail strip with two handles plus exact time fields. Cuts are exact by default, re-encoding when needed.
  - Crop, video only: aspect presets (Original, 16:9, 9:16, 1:1, Free) and a drag box over a preview frame.
  - Size, video only: Original, 1080p, 720p or 480p.
  - Subtitles: keep or remove each track; add an .srt/.ass file, then burn it in or keep it as a switchable track. *(My call: no editing of subtitle text.)*
- **Quality row** under the format list. The default is **Automatic** (smart copy). **Custom** offers video codec (H.264/H.265/VP9/AV1), a quality slider or target bitrate, audio codec, bitrate, sample rate, and mono or stereo.
- **Quality guard for Custom** (the user wants codec and bitrate pickers without losing quality):
  - Every codec list starts with **"Keep original (no change)"** whenever the container can hold the source codec.
  - The quality slider has three marked stops: **Lossless** (x264/x265 lossless, FFV1 in MKV, FLAC/ALAC/WAV; huge files), **Looks identical** (the default; x264 CRF 18, x265 CRF 20, VP9 CRF 24, AV1 CRF 28; lossy audio at 256k+), and **Smaller** (visible loss).
  - The bitrate picker shows the source bitrate. "Same as original" is the first choice, and values above the source are capped with the hint "Higher than the original adds size, not quality."
  - A live badge sits above Convert: **✓ No quality loss** (copy or lossless), **≈ No visible loss** (Looks identical), or **⚠ Some quality loss** (anything lower). Re-encoding lossy audio to another lossy codec shows ≈, with a hint.
- **Presets**: the user can save the current settings under a name. Built-ins: Plays anywhere, Small file, Podcast (MP3 mono), Lossless audio. Stored in DataStore.
- **Help for non-technical users**:
  - Every option shows a one-line plain-language subtitle, e.g. "H.265: about half the size; some older TVs won't play it."
  - An ⓘ next to every setting opens a small sheet with what it is in two sentences, "Pick this if…", and "Avoid if…".
  - Bad combinations get an inline warning with a one-tap fix, e.g. "AVI can't hold H.265. Switch to MKV?".
  - Custom shows a nudge: "Not sure? Automatic is the right choice for most files."
  - All help text lives in `strings.xml` and contains no jargon.
- Stage order: (1) core conversion, (2) Quality, Presets and help text, (3) Trim and Size, (4) Crop and Subtitles. Each stage ships a working APK.

## Non-goals
Cloud features; iOS; images and documents (scope confirmed as audio and video only).

## Anti-goals
- Silent quality loss: never re-encode when a copy works, unless an edit (trim, crop, resize, burn-in) or a Custom setting requires it.
- An MP4 that won't play on a TV or iPhone.
- Overwriting or deleting the source file.
- A settings-heavy "pro" UI on the main screen. Extras stay one level deeper.
- Settings a non-technical user can't understand.

## Approaches considered
- **A. Bundled FFmpeg (community fork of ffmpeg-kit)**: chosen. It's the only realistic path to "all formats". Uses `com.antonkarpenko:ffmpeg-kit-full-gpl:3.0.0` on Maven Central (last updated 2026-12-15). Cost: an APK of about 40–60 MB, and we rely on the fork staying maintained.
- B. Media3 Transformer: rejected. It can only write MP4.
- C. Compile FFmpeg ourselves with the NDK: rejected. Same result as A, much more upkeep.

## Formats
- **Video mode outputs:** MP4, MKV, MOV, WEBM, AVI, TS, FLV, 3GP, GIF.
- **Audio mode outputs:** MP3, M4A (AAC), FLAC, WAV, OGG (Vorbis), OPUS, M4A (ALAC), AIFF.
- Audio mode also accepts video files as input (extracts the audio track).
- Input: anything FFmpeg can read.

## Conversion rule ("smart copy")
1. Probe the input with FFprobe to get each stream's codec and the total duration.
2. For each stream: if the output format can hold that codec, copy it (`-c copy`). Otherwise re-encode it to the format's default codec:
   - MP4/MOV/3GP: H.264 (`libx264 -crf 23 -preset veryfast`, `yuv420p`) plus AAC 192k. MP4 counts H.264 as copyable. HEVC is also re-encoded to H.264, because "plays anywhere" is the point.
   - MKV: holds almost everything, so copy all streams.
   - WEBM: VP9 plus Opus.
   - AVI: MPEG-4 Part 2 plus MP3. FLV: H.264 plus AAC. TS: H.264 plus AAC.
   - GIF: palette two-pass, 12 fps, width 480.
   - Audio: each format's native codec. MP3 uses `-q:a 2`, AAC 192k, Opus 128k. Lossless formats stay lossless.
3. MP4/MOV get `-movflags +faststart`.
4. *(My call)* Streams: keep **all** audio tracks. Text subtitles become `mov_text` in MP4/MOV; bitmap subtitles (DVB) and data/teletext streams are dropped. When anything is dropped, the row says "Subtitles dropped. Choose MKV to keep them." Nothing is dropped silently.
5. *(My call)* "Plays anywhere" check: H.264 is copied only when it's 8-bit `yuv420p`; otherwise it's re-encoded. Interlaced video is copied, since modern players deinterlace. Multichannel AAC is copied.
   Superseded for MP4/MOV (decided later): ask per file, fast by default. Fast copies H.264/HEVC (MP4 also AV1/VP9; FFmpeg's MOV cannot hold them) at any pixel format; the "Make it play anywhere" switch restores the strict rule above. 3GP stays strict.
6. The compatibility table is one Kotlin map and gets unit tests.

## UI (Apple style)
Single screen, Jetpack Compose, light and dark.
- Large title "Transcoder" at the top. Below it, an iOS-style segmented control: **Video | Audio**.
- Accent color follows the mode: **Video = systemBlue `#0A84FF`**, **Audio = systemPink `#FF2D55`**. The whole screen re-tints with a short crossfade when you switch.
- A grouped, inset, rounded card holds the chosen file(s) (name, size, duration). Tapping it opens the system file picker. Multiple files are allowed and run one after another.
- A second grouped card holds the output format list: rows with a checkmark, plus a subtitle on MP4 ("Works on most devices") and MKV ("Keeps everything").
- A full-width rounded **Convert** button at the bottom in the accent color. It scales to 0.97 on press.
- While converting: a progress bar per file with percentage and time left, plus a Cancel button.
- When done: the row shows a checkmark with **Open** and **Share**.
- Errors: a plain one-line message in the row; the full FFmpeg log sits behind "Details".
- System font with sizes like iOS (34 sp large title, 17 sp body). Critically damped springs, no bounce. Respects reduced motion (crossfades only) and the user's font scale.

## Platform
- Kotlin, Jetpack Compose, Material3 as the base with custom iOS-style components. minSdk 29 (Android 10+), targetSdk 35, **arm64-v8a only** (user's choice). That keeps the APK small and avoids any storage permission.
- Files come in through the Storage Access Framework (no storage permission). FFmpeg reads them through `FFmpegKitConfig.getSafParameterForRead`.
- Output goes through MediaStore to `Movies/Transcoder` or `Music/Transcoder`, named `<original>.<ext>`, with ` (1)` added if that name exists. The source is never touched.
- A foreground service with a progress notification runs the queue. Progress = FFmpeg statistics time ÷ probed duration.
- License: GPL-3.0, because the bundled FFmpeg build is GPL.

## Build and delivery
- GitHub Actions builds a release APK (signed with a fixed release key committed to the repo (`app/transcoder.keystore`; owner's choice, personal use), so updates install over old builds) on every push, uploads it as a build artifact, and attaches it to a GitHub Release when a tag is pushed.
- Public repo: `Transcoder` on the user's GitHub.
- Implementation done by Sonnet subagents.

## Left to the builder
Package name (`com.transcoder.app`), internal file and module layout, exact FFmpeg argument strings within the rules above, and icon artwork (a simple glyph).
